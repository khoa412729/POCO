package com.mobilemcp.pro.service

import org.junit.Assert.*
import org.junit.Test

class TerminalVmTest {
    private val none = TerminalVmEvidence(service = false, vmProcess = false, guestLink = false)
    private val running = TerminalVmEvidence(service = true, vmProcess = true, guestLink = true)
    private fun decide(e: TerminalVmEvidence?, now: Long = 600_000L, launchAt: Long = 0L, launches: Int = 0,
                       since: Long? = null) = TerminalVm.decide(e, now, launchAt, launches, since)

    @Test fun duplicateRequestsWhileTerminalStartsSendNoSecondStart() {
        val launchAt = 100_000L
        // Terminal has not shown its service yet, then shows it before crosvm runs.
        assertEquals(TerminalStartDecision("vm_starting", false), decide(none, launchAt + 2_000, launchAt, 1))
        val starting = none.copy(service = true)
        assertEquals(TerminalStartDecision("vm_starting", false), decide(starting, launchAt + 10_000, launchAt, 1, launchAt + 1_000))
        assertFalse(decide(running, launchAt + 20_000, launchAt, 1).launch)
    }

    @Test fun slowSshIsNotEvidenceThatTheVmStopped() {
        assertEquals(TerminalStartDecision("vm_running", false), decide(running))
        assertEquals("vm_running", decide(running.copy(vmProcess = false)).state)
        assertEquals("vm_running", decide(running.copy(guestLink = false)).state)
    }

    @Test fun lostServiceWithALiveVmIsStopping() {
        assertEquals(TerminalStartDecision("vm_stopping", false), decide(none.copy(vmProcess = true)))
        assertEquals(TerminalStartDecision("vm_stopping", false), decide(none.copy(guestLink = true)))
    }

    @Test fun staleServiceRecordWithoutAVmAllowsAStartOnlyAfterItsGrace() {
        val record = none.copy(service = true)
        assertEquals("vm_starting", decide(record, since = 600_000L - 10_000).state)
        assertEquals(TerminalStartDecision("stale_service_record", true), decide(record, since = 600_000L - 50_000))
    }

    @Test fun stoppedVmAllowsAStartAndUnknownStateDoesNot() {
        assertEquals(TerminalStartDecision("vm_stopped", true), decide(none))
        assertEquals(TerminalStartDecision("vm_state_unknown", false), decide(null))
    }

    @Test fun launchesThatNeverReachAReadyGuestBackOff() {
        val launchAt = 100_000L
        assertTrue(decide(none, launchAt + 46_000, launchAt, 1).launch)
        assertEquals(TerminalStartDecision("vm_stopped", false, launchAt + 120_000), decide(none, launchAt + 60_000, launchAt, 2))
        assertTrue(decide(none, launchAt + 121_000, launchAt, 2).launch)
        assertEquals(600_000L, TerminalVm.retryDelay(9))
        assertEquals(0L, TerminalVm.retryDelay(0))
    }

    @Test fun launchUsesTheLauncherIntentAndReplacesOnlyAStaleTask() {
        val main = listOf("-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER",
            "-n","com.android.virtualization.terminal/.MainActivity")
        assertEquals(listOf("--activity-exclude-from-recents")+main, VmStartup.launchArgs(replace = false))
        assertEquals(listOf("--activity-exclude-from-recents","--activity-clear-task")+main, VmStartup.launchArgs(replace = true))
    }

    // `ps -A -o NAME,ARGS` on POCO, 20 December 2026. The VM is named after its config; the
    // virtiofs helpers keep the plain name. Args are shortened.
    private val psVm = """
NAME                        ARGS
virtmgr                     virtmgr --rpc-server-fd 283 --ready-fd 262
crosvm                      crosvm device fs --socket=/data/user/0/com.android.virtualization.terminal/files/internal.virtiofs --tag=internal --shared-dir=/data/user/0/com.android.virtualization.terminal/files
crosvm                      crosvm device fs --socket=/data/misc/virtualizationservice/2065/android --tag=android --shared-dir=/storage/emulated/0/Download --cfg ugid_map='1000 100 10275 10275 7 /' --disable-sandbox --skip-pivot-root=true
crosvm_debian               crosvm_debian --extended-status --log-level info,disk=warn run --name crosvm_debian --disable-sandbox --cid 2065 --no-balloon --vhost-user-fs /data/misc/virtualizationservice/2065/android,tag=android
"""

    @Test fun vmProcessIsCrosvmRunningAVm() {
        assertEquals(listOf("NAME","ARGS"), TerminalVm.VM_PROCESS_LISTING.last().split(","))
        assertTrue(TerminalVm.hasVmProcess(psVm))
        // An older build without a VM name.
        assertTrue(TerminalVm.hasVmProcess("NAME ARGS\ncrosvm /apex/com.android.virt/bin/crosvm --log-level info run --cid 2063\n"))
        assertFalse(TerminalVm.hasVmProcess("NAME ARGS\nvirtmgr virtmgr --rpc-server-fd 3\nzygote64 zygote64 --run\n"))
        assertFalse(TerminalVm.hasVmProcess("NAME ARGS\ncrosvm_helper crosvm_helper --tag=run\n"))
    }

    @Test fun leftoverVirtiofsHelperIsNoVm() {
        // At 16:00:16 Terminal stopped its VM, but the helper it had spawned for its own files
        // stayed. Counting it held POCO at vm_stopping until Terminal was force-stopped, although
        // Terminal deletes that socket and spawns a new helper at the next start.
        val leftover = psVm.lineSequence().filterNot { it.startsWith("crosvm_debian") }.joinToString("\n")
        assertFalse(TerminalVm.hasVmProcess(leftover))
        assertFalse(TerminalVm.hasVmProcess(leftover.lineSequence().take(3).joinToString("\n")))
    }

    @Test fun terminalTaskComesFromCurrentHistoryOnly() {
        val pkg = "com.android.virtualization.terminal"
        val raw = """
ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
Display #0 (activities from top to bottom):
    * Hist  #0: ActivityRecord{abc u0 com.openai.chatgpt/.MainActivity t12}
Display #81 (activities from top to bottom):
    mLastFocusedRootTask=Task{bbbb #453 type=standard A=com.android.virtualization.terminal}
    * Hist  #1: ActivityRecord{def u0 com.android.virtualization.terminal/.ErrorActivity t518}
    * Hist  #0: ActivityRecord{aaaa u0 com.android.virtualization.terminal/.MainActivity t518}
        """.trimIndent()
        assertEquals(TerminalWindows(TerminalTask(518, 81), false), TerminalVm.windows(raw, pkg))
        assertEquals(TerminalWindows(null, false),
            TerminalVm.windows(raw.lines().filterNot { "Hist" in it && pkg in it }.joinToString("\n"), pkg))
    }

    @Test fun theSessionIsTheTaskThatHoldsMainActivity() {
        val pkg = "com.android.virtualization.terminal"
        // Terminal's settings in its own task on the main display, the session on POCO's display.
        val raw = """
Display #0 (activities from top to bottom):
    * Hist  #0: ActivityRecord{s1 u0 com.android.virtualization.terminal/.SettingsActivity t700}
Display #81 (activities from top to bottom):
    * Hist  #0: ActivityRecord{m1 u0 com.android.virtualization.terminal/.MainActivity t600}
        """.trimIndent()
        val split = TerminalVm.windows(raw, pkg)
        assertEquals(TerminalWindows(TerminalTask(600, 81), false), split)
        assertEquals(TerminalOpen.Keep("terminal_on_background_display"),
            TerminalVm.open(running.copy(task = split.task, unclearTask = split.unclear), 600_000L, 0L, null).second)
        assertEquals(TerminalWindows(TerminalTask(600, 81), false),
            TerminalVm.windows(raw.replace("terminal/.MainActivity", "terminal/com.android.virtualization.terminal.MainActivity"), pkg))
        // Settings alone, or two sessions: no window is shown as the session.
        val settingsOnly = TerminalVm.windows(raw.lines().filterNot { "MainActivity" in it }.joinToString("\n"), pkg)
        val two = TerminalVm.windows(raw.replace(".SettingsActivity t700", ".MainActivity t700"), pkg)
        for (w in listOf(settingsOnly, two)) {
            assertEquals(TerminalWindows(null, true), w)
            assertEquals(TerminalOpen.Keep("terminal_task_unclear"),
                TerminalVm.open(running.copy(unclearTask = w.unclear), 600_000L, 0L, null).second)
            // With no VM left a new start replaces them.
            assertEquals(TerminalOpen.Start(replace = true), TerminalVm.open(none.copy(unclearTask = w.unclear), 600_000L, 0L, null).second)
        }
    }

    private val timeout = """
1766225220.100  4100  4100 I VmTerminalApp: onVmStart()
1766225250.120  4100  4180 E VmTerminalApp: Failed to start VM
1766225250.120  4100  4180 E VmTerminalApp: java.util.concurrent.CompletionException: java.util.concurrent.TimeoutException
1766225250.121  4100  4180 E VmTerminalApp: 	at java.util.concurrent.CompletableFuture.encodeThrowable(CompletableFuture.java:332)
    """.trimIndent()
    private val stopped = "1766225253.400  4100  4100 D VmTerminalApp: VM stopped. Reason: 1"
    private fun failure(events: List<Pair<String, Long>>) = events.lastOrNull { it.first in TerminalVm.FAILURES }

    @Test fun terminalEventsSeparateTheBootTimeoutFromVmAndRunnerErrors() {
        assertEquals(listOf("terminal_service_timeout" to 1766225250120L), TerminalVm.events(timeout))
        val other = timeout.replace("CompletionException: java.util.concurrent.TimeoutException", "IndexOutOfBoundsException")
        assertEquals("terminal_start_failed", TerminalVm.events(other).single().first)
        assertEquals("vm_error", TerminalVm.events(
            "1766225251.000  4100  4190 E VmTerminalApp: Error from VM. code: 1 (crash)").single().first)
        val crash = "1766225262.500  4300  4320 E AndroidRuntime: java.lang.RuntimeException: cannot create runner"
        assertEquals(listOf("runner_create_conflict" to 1766225262500L), TerminalVm.events(crash))
        assertTrue(TerminalVm.events("1766225300.250  4400  4400 I OtherApp: Failed to start VM").isEmpty())
    }

    @Test fun aLaterStopKeepsTheFailureThatCausedIt() {
        val afterTimeout = TerminalVm.events(timeout + "\n" + stopped)
        assertEquals("vm_stopped", afterTimeout.last().first)
        assertEquals("terminal_service_timeout" to 1766225250120L, failure(afterTimeout))
        val afterError = TerminalVm.events("1766225251.000  4100  4190 E VmTerminalApp: Error from VM. code: 1 (crash)\n" + stopped)
        assertEquals("vm_stopped", afterError.last().first)
        assertEquals("vm_error", failure(afterError)?.first)
    }

    @Test fun aFailureIsChargedOnlyToItsOwnLaunch() {
        val next = timeout + "\n" + stopped + "\n1766225300.250  4400  4400 I VmTerminalApp: Service found: name: ttyd"
        val events = TerminalVm.events(next)
        // The failed launch, then the next launch that reached the guest's terminal service.
        assertEquals("terminal_service_timeout", TerminalVm.launchOutcome(TerminalVm.events(timeout + "\n" + stopped), 1766225219000L))
        assertEquals("terminal_service_found", TerminalVm.launchOutcome(events, 1766225270000L))
        assertEquals("terminal_service_timeout", failure(events)?.first)
        assertNull(TerminalVm.launchOutcome(events, 1766225400000L))
        assertNull(TerminalVm.launchOutcome(events, 0L))
        // A failure after the launch's window belongs to a later start, not to this one.
        assertNull(TerminalVm.launchOutcome(events, 1766225200000L))
    }

    /** Elapsed realtime with its wall clock, and Terminal's log as POCO reads it. */
    private class Device {
        var now = 1_000_000L
        private val wallAtZero = 1_766_224_000_000L
        val wall get() = wallAtZero + now
        private val log = StringBuilder()
        fun log(level: Char, text: String) {
            log.append(String.format(java.util.Locale.ROOT, "%d.%03d  4100  4180 %c VmTerminalApp: %s\n", wall / 1000, wall % 1000, level, text))
        }
        fun timeout() {
            log('E', "Failed to start VM")
            log('E', "java.util.concurrent.CompletionException: java.util.concurrent.TimeoutException")
        }
        fun events() = TerminalVm.events(log.toString())
    }

    /** What VmStartup.observe does when SSH answers. */
    private fun sshAnswered(d: Device, t: TerminalLaunches) {
        if (t.watching()) t.noted(d.events(), d.now)
        t.ready(d.now)
    }

    @Test fun sshBeforeTheTerminalServiceDoesNotResetTheBackoff() {
        val d = Device()
        val t = TerminalLaunches()
        val afterEach = mutableListOf<TerminalStartDecision>()
        repeat(3) { i ->
            val decision = t.decide(none, d.now)
            if (!decision.launch) d.now = decision.retryAt
            assertTrue(t.decide(none, d.now).launch)
            val launchAt = d.now
            t.launched(launchAt, d.wall)
            // sshd listens at 3.67 s, before Android finds the guest's terminal service.
            d.now = launchAt + 3_670
            sshAnswered(d, t)
            assertEquals(i + 1, t.launches)
            assertEquals("watching", t.outcome)
            d.now = launchAt + 30_000
            d.timeout()
            d.now = launchAt + 31_000
            d.log('D', "VM stopped. Reason: 1")
            // The old VM must be gone before any new start.
            assertFalse(t.decide(none.copy(vmProcess = true), d.now).launch)
            d.now = launchAt + 50_000
            t.noted(d.events(), d.now)
            assertEquals("terminal_service_timeout", t.outcome)
            assertEquals("terminal_service_timeout", t.lastFailure?.first)
            afterEach += t.decide(none, d.now).let { it.copy(retryAt = if (it.retryAt > 0) it.retryAt - launchAt else 0) }
        }
        assertEquals(listOf(TerminalStartDecision("vm_stopped", true),
            TerminalStartDecision("vm_stopped", false, 120_000L),
            TerminalStartDecision("vm_stopped", false, 300_000L)), afterEach)
    }

    @Test fun aBriefGuestKeepsItsLaunchCountedWithoutTerminalsLog() {
        val t = TerminalLaunches()
        val launchAt = 1_000_000L
        t.launched(launchAt, 1_766_225_000_000L)
        t.noted(null, launchAt + 4_000)
        t.ready(launchAt + 4_000)
        assertEquals(1, t.launches)
        assertEquals("watching", t.outcome)
        // SSH is gone after the window and the log could not be read.
        t.noted(null, launchAt + 50_000)
        assertFalse(t.watching())
        assertEquals("not_observed", t.outcome)
        assertTrue(t.decide(none, launchAt + 50_000).launch)
        t.launched(launchAt + 50_000, 1_766_225_050_000L)
        t.noted(null, launchAt + 54_000)
        t.ready(launchAt + 54_000)
        assertEquals(TerminalStartDecision("vm_stopped", false, launchAt + 50_000 + 120_000), t.decide(none, launchAt + 100_000))
    }

    @Test fun onlySshAfterTheWindowConfirmsALaunch() {
        val d = Device()
        val t = TerminalLaunches()
        val launchAt = d.now
        t.launched(launchAt, d.wall)
        d.now = launchAt + 3_000
        sshAnswered(d, t)
        d.now = launchAt + 5_100
        d.log('I', "Service found: name: ttyd, type: _http._tcp")
        d.now = launchAt + 13_000
        sshAnswered(d, t)
        assertEquals(1, t.launches)
        assertEquals("terminal_service_found", t.outcome)
        assertEquals(5_100L, t.serviceFoundAfterMs)
        d.now = launchAt + 46_000
        sshAnswered(d, t)
        assertEquals(0, t.launches)
        assertFalse(t.watching())
        assertEquals("terminal_service_found", t.outcome)
    }

    @Test fun eachLaunchReportsOnlyItsOwnServiceTime() {
        val d = Device()
        val t = TerminalLaunches()
        var launchAt = d.now
        t.launched(launchAt, d.wall)
        d.now = launchAt + 5_100
        d.log('I', "Service found: name: ttyd, type: _http._tcp")
        d.now = launchAt + 6_000
        sshAnswered(d, t)
        d.now = launchAt + 46_000
        sshAnswered(d, t)
        assertEquals(5_100L, t.serviceFoundAfterMs)
        // Much later the VM stops and POCO starts it again. SSH answers before the service.
        d.now = launchAt + 600_000
        d.log('D', "VM stopped. Reason: 1")
        launchAt = d.now + 10_000
        d.now = launchAt
        assertTrue(t.decide(none, d.now).launch)
        t.launched(launchAt, d.wall)
        assertNull(t.serviceFoundAfterMs)
        assertEquals("watching", t.outcome)
        d.now = launchAt + 3_000
        sshAnswered(d, t)
        assertNull(t.serviceFoundAfterMs)
        d.now = launchAt + 15_400
        d.log('I', "Service found: name: ttyd, type: _http._tcp")
        d.now = launchAt + 23_000
        sshAnswered(d, t)
        assertEquals(15_400L, t.serviceFoundAfterMs)
        assertEquals("terminal_service_found", t.outcome)
        assertEquals("terminal_service_found", t.lastEvent?.first)
    }

    @Test fun manualOpenKeepsTheLaunchGraceWithOrWithoutATask() {
        val launchAt = 100_000L
        val task = TerminalTask(518, 81)
        for (e in listOf(none, none.copy(task = task), none.copy(task = TerminalTask(518, 0)))) {
            // A background launch, then the owner presses twice before the service shows.
            val (d, action) = TerminalVm.open(e, launchAt + 2_000, launchAt, null)
            assertFalse(d.launch)
            assertFalse(action is TerminalOpen.Start)
        }
        // Past the grace the backoff does not apply to the owner's request.
        assertEquals(TerminalOpen.Start(replace = false), TerminalVm.open(none, launchAt + 46_000, launchAt, null).second)
        assertEquals(TerminalOpen.Start(replace = true), TerminalVm.open(none.copy(task = task), launchAt + 46_000, launchAt, null).second)
    }

    @Test fun aLiveWindowIsShownOnlyWhereItIsAndNeverMovedBetweenDisplays() {
        assertEquals(TerminalOpen.Show(TerminalTask(518, 0)), TerminalVm.open(running.copy(task = TerminalTask(518, 0)), 600_000L, 0L, null).second)
        assertEquals(TerminalOpen.Keep("terminal_on_background_display"),
            TerminalVm.open(running.copy(task = TerminalTask(518, 81)), 600_000L, 0L, null).second)
        assertEquals(TerminalOpen.Keep("vm_stopping"), TerminalVm.open(none.copy(vmProcess = true), 600_000L, 0L, null).second)
        assertEquals(TerminalOpen.Keep("vm_state_unknown"), TerminalVm.open(null, 600_000L, 0L, null).second)
    }

    @Test fun shownMeansResumedOnTopOfTheMainDisplay() {
        val pkg = "com.android.virtualization.terminal"
        val raw = """
Display #0 (activities from top to bottom):
    topResumedActivity=ActivityRecord{abc u0 com.android.virtualization.terminal/.MainActivity t518}
    * Hist  #0: ActivityRecord{abc u0 com.android.virtualization.terminal/.MainActivity t518}
Display #81 (activities from top to bottom):
    topResumedActivity=ActivityRecord{def u0 com.android.virtualization.terminal/.MainActivity t600}
        """.trimIndent()
        assertEquals(518, TerminalVm.resumedTask(raw, pkg, 0))
        assertEquals(600, TerminalVm.resumedTask(raw, pkg, 81))
        // Terminal only in the history of the main display is not shown.
        assertNull(TerminalVm.resumedTask(raw.replaceFirst("ActivityRecord{abc u0 com.android.virtualization.terminal/.MainActivity t518}",
            "ActivityRecord{abc u0 com.openai.chatgpt/.MainActivity t12}"), pkg, 0))
    }

    @Test fun shownReadsTheResumedListWhenTheDeviceOmitsTopResumedActivity() {
        val pkg = "com.android.virtualization.terminal"
        // POCO's Android 16 build, 20 December 2026: no topResumedActivity= line, and the global
        // ResumedActivity: line follows the header of POCO's own display.
        val raw = """
ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
Display #0 (activities from top to bottom):
  * Task{87a2adf #768 type=standard A=10275:com.android.virtualization.terminal U=0 visible=true visibleRequested=false mode=fullscreen translucent=false sz=1}
    mLastPausedActivity: ActivityRecord{13089593 u0 com.android.virtualization.terminal/.MainActivity t768}
    * Hist  #0: ActivityRecord{13089593 u0 com.android.virtualization.terminal/.MainActivity t768}

  Resumed activities in task display areas (from top to bottom):
    Resumed: ActivityRecord{13089593 u0 com.android.virtualization.terminal/.MainActivity t768}

Display #14 (activities from top to bottom):

  ResumedActivity: ActivityRecord{13089593 u0 com.android.virtualization.terminal/.MainActivity t768}

ActivityTaskSupervisor state:
  topDisplayFocusedRootTask=Task{87a2adf #768 type=standard A=10275:com.android.virtualization.terminal}
        """.trimIndent()
        assertEquals(768, TerminalVm.resumedTask(raw, pkg, 0))
        assertNull(TerminalVm.resumedTask(raw, pkg, 14))
        val other = raw.replace("    Resumed: ActivityRecord{13089593 u0 com.android.virtualization.terminal/.MainActivity t768}",
            "    Resumed: ActivityRecord{55 u0 com.github.android/.main.MainActivity t763}")
        assertNull(TerminalVm.resumedTask(other, pkg, 0))
    }

    @Test fun failuresFromBeforeThisProcessAreNotReportedAsItsOwn() {
        // An old conflict at 10:08 is still in logcat when POCO restarts at 11:32 after an update.
        val log = "1797761280.361  7620  7620 E AndroidRuntime: java.lang.RuntimeException: cannot create runner\n" +
            "1797761281.000  7620  7621 D VmTerminalApp: VM stopped. Reason: 1"
        val t = TerminalLaunches(sinceWall = 1797766320000L)
        t.noted(TerminalVm.events(log), 1_000_000L)
        assertNull(t.lastFailure)
        assertNull(t.lastEvent)
        // Events from this process's time are reported.
        val later = log + "\n1797768445.557  7621 23557 I VmTerminalApp: Service found: name: ttyd" +
            "\n1797768500.000  7621  7621 E VmTerminalApp: Error from VM. code: 1 (crash)"
        t.noted(TerminalVm.events(later), 1_100_000L)
        assertEquals("vm_error" to 1797768500000L, t.lastFailure)
        assertEquals("vm_error", t.lastEvent?.first)
    }

    @Test fun ownerReadsWhyTheSessionWasKept() {
        assertTrue(VmStartup.openMessage("terminal_on_background_display").contains("giữ nguyên phiên"))
        assertTrue(VmStartup.openMessage("terminal_on_background_display").contains("Chạm biểu tượng Terminal của Android cũng làm Debian tắt"))
        assertTrue(VmStartup.openMessage("IllegalStateException").contains("IllegalStateException"))
    }
}
