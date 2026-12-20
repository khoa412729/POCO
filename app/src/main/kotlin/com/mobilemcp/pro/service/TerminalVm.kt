package com.mobilemcp.pro.service

/** The Terminal task that holds MainActivity, the window that owns the VM. */
internal data class TerminalTask(val id: Int, val display: Int)

/**
 * Terminal's windows in the current activity history. [task] is set only when exactly one task
 * holds MainActivity. [unclear] means Terminal has windows but no single such task, such as a
 * settings window alone or two MainActivity tasks: then no window is shown as the session.
 */
internal data class TerminalWindows(val task: TerminalTask?, val unclear: Boolean)

/**
 * What Android shows about the Terminal VM. Android 16 Terminal starts its VM for every new
 * MainActivity without checking for one that is still running or stopping (AOSP android16-release
 * VmLauncherService.onStartCommand), and Runner.create then fails. No single source is enough:
 * the service record can outlive its VM, and a stopping VM can outlive the service.
 */
internal data class TerminalVmEvidence(
    /** VmLauncherService is started and owned by a live Terminal process. */
    val service: Boolean,
    /** A crosvm process runs a VM. */
    val vmProcess: Boolean,
    /** An avf_tap interface is up. */
    val guestLink: Boolean,
    val task: TerminalTask? = null,
    /** Terminal windows exist, but not one clear session task. */
    val unclearTask: Boolean = false,
) {
    val vm: Boolean get() = vmProcess || guestLink
    /** Any Terminal window is in the history, so a new start replaces it. */
    val windows: Boolean get() = task != null || unclearTask
}

/** [retryAt] is the elapsed-realtime when a deferred launch becomes allowed, or 0. */
internal data class TerminalStartDecision(val state: String, val launch: Boolean, val retryAt: Long = 0L)

/** What a request to see Terminal does. */
internal sealed interface TerminalOpen {
    data class Start(val replace: Boolean) : TerminalOpen
    data class Show(val task: TerminalTask) : TerminalOpen
    data class Keep(val reason: String) : TerminalOpen
}

internal object TerminalVm {
    // Terminal waits 30 s for the guest's ttyd service, then stops the VM within a few seconds.
    const val LAUNCH_GRACE_MS = 45_000L
    // A started service that shows no VM for this long is a record left behind, not a VM starting.
    const val STALE_SERVICE_MS = 45_000L
    private val RETRY_MS = longArrayOf(45_000L, 120_000L, 300_000L, 600_000L)

    /** Earliest relaunch after [launches] launches that never reached a ready guest. */
    fun retryDelay(launches: Int): Long =
        if (launches <= 0) 0L else RETRY_MS[minOf(launches, RETRY_MS.size) - 1]

    /**
     * Start Terminal only with evidence that no VM is left. [launchAt] is POCO's last launch
     * (0 for none), [serviceWithoutVmSince] when the service was first seen without a VM.
     */
    fun decide(e: TerminalVmEvidence?, now: Long, launchAt: Long, launches: Int,
               serviceWithoutVmSince: Long?): TerminalStartDecision {
        if (e == null) return TerminalStartDecision("vm_state_unknown", false)
        if (e.vm) return TerminalStartDecision(if (e.service) "vm_running" else "vm_stopping", false)
        val sinceLaunch = if (launchAt > 0L) now - launchAt else Long.MAX_VALUE
        if (sinceLaunch < LAUNCH_GRACE_MS ||
            (e.service && now - (serviceWithoutVmSince ?: now) < STALE_SERVICE_MS))
            return TerminalStartDecision("vm_starting", false)
        val state = if (e.service) "stale_service_record" else "vm_stopped"
        val delay = retryDelay(launches)
        if (sinceLaunch < delay) return TerminalStartDecision(state, false, launchAt + delay)
        return TerminalStartDecision(state, true)
    }

    /** The listing [hasVmProcess] reads. */
    val VM_PROCESS_LISTING = listOf("/system/bin/ps", "-A", "-o", "NAME,ARGS")

    /**
     * [VM_PROCESS_LISTING] shows a crosvm process running a VM (`crosvm run`). Android 16 names
     * that process after the VM (`crosvm_debian`). The virtiofs helpers run `crosvm device fs`
     * under the plain name, and the one Terminal spawns for its own files can outlive the VM.
     * Terminal deletes its socket and spawns a new helper at the next start, so a helper alone
     * is no VM.
     */
    fun hasVmProcess(ps: String): Boolean = ps.lineSequence().any { line ->
        val fields = line.trim().split(Regex("""\s+"""))
        val name = fields.first()
        (name == "crosvm" || name.startsWith("crosvm_")) &&
            fields.drop(2).firstOrNull { it == "run" || it == "device" } == "run"
    }

    /**
     * Inspect current task history only; last-focused and removed records are stale. A task is
     * Terminal's session only if it holds MainActivity: another Terminal window, such as its
     * settings, can sit in a different task on another display.
     */
    fun windows(activities: String, pkg: String): TerminalWindows {
        var display: Int? = null
        val sessions = mutableSetOf<TerminalTask>()
        var any = false
        for (line in activities.lineSequence()) {
            val header = Regex("""^Display #(\d+)\b""").find(line)
            if (header != null) {
                display = header.groupValues[1].toInt()
                continue
            }
            val current = display ?: continue
            if (!Regex("""^\s*\* Hist\s+#\d+:""").containsMatchIn(line) || !line.contains(" $pkg/")) continue
            any = true
            val record = line.substringAfter(" $pkg/")
            val activity = record.substringBefore(' ')
            val id = Regex("""\bt(\d+)\b""").find(record)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (activity == ".MainActivity" || activity == "$pkg.MainActivity") sessions += TerminalTask(id, current)
        }
        val task = sessions.singleOrNull()
        return TerminalWindows(task, any && task == null)
    }

    /**
     * What a request to see Terminal may do. It keeps POCO's launch grace, so a second request
     * cannot replace a window that is still starting, and skips only the backoff. A window with a
     * live VM is never moved between displays: Android 16 Terminal does not handle a density change
     * (its configChanges lack density), and a recreated window shuts its VM down.
     */
    fun open(e: TerminalVmEvidence?, now: Long, launchAt: Long,
             serviceWithoutVmSince: Long?): Pair<TerminalStartDecision, TerminalOpen> {
        val d = decide(e, now, launchAt, 0, serviceWithoutVmSince)
        val task = e?.task
        val action = when {
            e == null -> TerminalOpen.Keep(d.state)
            d.launch -> TerminalOpen.Start(replace = e.windows)
            e.unclearTask -> TerminalOpen.Keep("terminal_task_unclear")
            task == null -> TerminalOpen.Keep(d.state)
            task.display == 0 -> TerminalOpen.Show(task)
            else -> TerminalOpen.Keep("terminal_on_background_display")
        }
        return d to action
    }

    /**
     * The task of [pkg] resumed on top of [display], or null. AOSP prints `topResumedActivity=` in each
     * display's section. POCO's Android 16 build prints only that section's "Resumed activities in task
     * display areas" list, top first, as `Resumed: ActivityRecord{…}`. Its global `ResumedActivity:` line
     * follows the last display's header and says nothing about that display, so it is never read.
     */
    fun resumedTask(activities: String, pkg: String, display: Int): Int? {
        var current: Int? = null
        for (line in activities.lineSequence()) {
            val header = Regex("""^Display #(\d+)\b""").find(line)
            if (header != null) {
                current = header.groupValues[1].toInt()
                continue
            }
            if (current != display) continue
            if (!line.contains("topResumedActivity=") && !Regex("""^\s*Resumed: ActivityRecord\{""").containsMatchIn(line)) continue
            if (!line.contains(" $pkg/")) return null
            return Regex("""\bt(\d+)\b""").find(line.substringAfter(" $pkg/"))?.groupValues?.get(1)?.toIntOrNull()
        }
        return null
    }

    val FAILURES = setOf("terminal_service_timeout", "terminal_start_failed", "vm_error", "runner_create_conflict")

    /**
     * Terminal lifecycle events in `logcat -v epoch` output, oldest first, with wall-clock times.
     * Strings are AOSP android16-release TerminalApp's (tag VmTerminalApp). A stop follows every
     * failure, so keep failures apart from the last event.
     */
    fun events(log: String): List<Pair<String, Long>> {
        val lines = log.lines()
        val result = mutableListOf<Pair<String, Long>>()
        for ((i, line) in lines.withIndex()) {
            val kind = when {
                // No ttyd service within Terminal's boot timeout (30 s on devices).
                line.contains("VmTerminalApp: Failed to start VM") ->
                    if (lines.subList(i + 1, minOf(lines.size, i + 13)).takeWhile { it.contains(" VmTerminalApp: ") }
                            .any { it.contains("TimeoutException") }) "terminal_service_timeout"
                    else "terminal_start_failed"
                line.contains("VmTerminalApp: Error from VM.") -> "vm_error"
                // A second start while the previous VM was not stopped.
                line.contains("RuntimeException: cannot create runner") -> "runner_create_conflict"
                line.contains("VmTerminalApp: VM stopped. Reason:") -> "vm_stopped"
                line.contains("VmTerminalApp: Service found:") -> "terminal_service_found"
                else -> null
            } ?: continue
            val time = Regex("""^\s*(\d+)\.(\d{3})\b""").find(line) ?: continue
            result += kind to time.groupValues[1].toLong() * 1000 + time.groupValues[2].toLong()
        }
        return result
    }

    /**
     * How the launch at [launchAt] (wall clock) ended: the newest failure or found service within
     * its window, so a failure from an earlier or later launch is never charged to this one.
     */
    fun launchOutcome(events: List<Pair<String, Long>>, launchAt: Long): String? =
        if (launchAt <= 0L) null
        else events.lastOrNull { it.second in launchAt until launchAt + LAUNCH_GRACE_MS &&
            (it.first in FAILURES || it.first == "terminal_service_found") }?.first

    /** How long the launch at [launchAt] (wall clock) took to reach the guest's terminal service. */
    fun serviceFoundAfter(events: List<Pair<String, Long>>, launchAt: Long): Long? =
        if (launchAt <= 0L) null
        else events.firstOrNull { it.first == "terminal_service_found" && it.second in launchAt until launchAt + LAUNCH_GRACE_MS }
            ?.let { it.second - launchAt }
}

/**
 * POCO's Terminal launches and what came of each. SSH answering does not make a launch good:
 * sshd listens seconds before Android finds the guest's terminal service, and Terminal still
 * stops the VM when that search times out after 30 s. A launch counts as good only when SSH
 * answers once its whole window has passed, so a guest that was up only briefly keeps the
 * backoff growing, with or without Terminal's log. Times are elapsed realtime unless named wall.
 * [sinceWall] is when this POCO process started reading Terminal's log: logcat still holds events
 * from before it, such as a failure before an update, and those are not reported as this run's.
 */
internal class TerminalLaunches(private val sinceWall: Long = 0L) {
    @Volatile var launchAt = 0L; private set
    /** Launches not yet confirmed by SSH after their window, for backoff. */
    @Volatile var launches = 0; private set
    @Volatile var lastEvent: Pair<String, Long>? = null; private set
    @Volatile var lastFailure: Pair<String, Long>? = null; private set
    @Volatile var serviceFoundAfterMs: Long? = null; private set
    @Volatile private var launchWallAt = 0L
    @Volatile private var serviceWithoutVmSince: Long? = null
    @Volatile private var result: String? = null
    @Volatile private var settled = true

    /**
     * How POCO's last launch ended: a failure or `terminal_service_found` from Terminal's log,
     * `watching` within its window, or `not_observed` when the window passed without either.
     */
    val outcome: String? get() = when {
        launchWallAt == 0L -> null
        result != null -> result
        settled -> "not_observed"
        else -> "watching"
    }

    /** The last launch's window is open, so Terminal's log is still read for it. */
    fun watching(): Boolean = !settled

    fun launched(now: Long, wall: Long) {
        launchAt = now
        launchWallAt = wall
        launches++
        result = null
        serviceFoundAfterMs = null
        settled = false
    }

    /** Terminal's events read at [now], or null when its log could not be read. */
    fun noted(events: List<Pair<String, Long>>?, now: Long) {
        if (events != null) {
            val current = events.filter { it.second >= sinceWall }
            current.lastOrNull()?.let { lastEvent = it }
            current.lastOrNull { it.first in TerminalVm.FAILURES }?.let { lastFailure = it }
            if (!settled) {
                TerminalVm.launchOutcome(events, launchWallAt)?.let { result = it }
                TerminalVm.serviceFoundAfter(events, launchWallAt)?.let { serviceFoundAfterMs = it }
            }
        }
        // Read once more after the window so events near its end are kept.
        if (now - launchAt >= TerminalVm.LAUNCH_GRACE_MS) settled = true
    }

    /** SSH answered at [now]. */
    fun ready(now: Long) {
        serviceWithoutVmSince = null
        if (now - launchAt >= TerminalVm.LAUNCH_GRACE_MS) launches = 0
    }

    fun decide(e: TerminalVmEvidence?, now: Long): TerminalStartDecision =
        TerminalVm.decide(e, now, launchAt, launches, track(e, now))

    fun open(e: TerminalVmEvidence?, now: Long): Pair<TerminalStartDecision, TerminalOpen> =
        TerminalVm.open(e, now, launchAt, track(e, now))

    fun closed() {
        launchAt = 0L
        launches = 0
        serviceWithoutVmSince = null
    }

    /** When the service was first seen without a VM, for the stale-record rule. */
    private fun track(e: TerminalVmEvidence?, now: Long): Long? {
        serviceWithoutVmSince = if (e != null && e.service && !e.vm) serviceWithoutVmSince ?: now else null
        return serviceWithoutVmSince
    }
}
