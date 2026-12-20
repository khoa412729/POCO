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

    @Test fun vmProcessIsTheExactName() {
        assertTrue(TerminalVm.hasVmProcess("NAME\nvirtmgr\ncrosvm\n"))
        assertFalse(TerminalVm.hasVmProcess("NAME\nvirtmgr\ncrosvm_helper\n"))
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
        assertEquals(TerminalTask(518, 81), TerminalVm.task(raw, pkg))
        assertNull(TerminalVm.task(raw.lines().filterNot { "Hist" in it && pkg in it }.joinToString("\n"), pkg))
    }

    @Test fun terminalEventsSeparateTheBootTimeoutFromVmAndRunnerErrors() {
        val timeout = """
1766225220.100  4100  4100 I VmTerminalApp: onVmStart()
1766225250.120  4100  4180 E VmTerminalApp: Failed to start VM
1766225250.120  4100  4180 E VmTerminalApp: java.util.concurrent.CompletionException: java.util.concurrent.TimeoutException
1766225250.121  4100  4180 E VmTerminalApp: 	at java.util.concurrent.CompletableFuture.encodeThrowable(CompletableFuture.java:332)
        """.trimIndent()
        assertEquals("terminal_service_timeout" to 1766225250120L, TerminalVm.lastEvent(timeout))
        val other = timeout.replace("CompletionException: java.util.concurrent.TimeoutException", "IndexOutOfBoundsException")
        assertEquals("terminal_start_failed", TerminalVm.lastEvent(other)?.first)
        assertEquals("vm_error", TerminalVm.lastEvent(
            "1766225251.000  4100  4190 E VmTerminalApp: Error from VM. code: 1 (crash)")?.first)
        val crash = timeout + "\n1766225262.500  4300  4320 E AndroidRuntime: java.lang.RuntimeException: cannot create runner"
        assertEquals("runner_create_conflict" to 1766225262500L, TerminalVm.lastEvent(crash))
        assertEquals("terminal_service_found", TerminalVm.lastEvent(
            "1766225300.250  4400  4400 I VmTerminalApp: Service found: name: ttyd")?.first)
        assertNull(TerminalVm.lastEvent("1766225300.250  4400  4400 I OtherApp: Failed to start VM"))
    }
}
