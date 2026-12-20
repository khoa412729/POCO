package com.mobilemcp.pro.service

/** Terminal's newest task in the current activity history. */
internal data class TerminalTask(val id: Int, val display: Int)

/**
 * What Android shows about the Terminal VM. Android 16 Terminal starts its VM for every new
 * MainActivity without checking for one that is still running or stopping (AOSP android16-release
 * VmLauncherService.onStartCommand), and Runner.create then fails. No single source is enough:
 * the service record can outlive its VM, and a stopping VM can outlive the service.
 */
internal data class TerminalVmEvidence(
    /** VmLauncherService is started and owned by a live Terminal process. */
    val service: Boolean,
    /** A crosvm process exists. */
    val vmProcess: Boolean,
    /** An avf_tap interface is up. */
    val guestLink: Boolean,
    val task: TerminalTask? = null,
) {
    val vm: Boolean get() = vmProcess || guestLink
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

    /** `ps -A -o NAME` lists a crosvm process. */
    fun hasVmProcess(ps: String): Boolean = ps.lineSequence().any { it.trim() == "crosvm" }

    /** Inspect current task history only; last-focused and removed records are stale. */
    fun task(activities: String, pkg: String): TerminalTask? {
        var display: Int? = null
        for (line in activities.lineSequence()) {
            val header = Regex("""^Display #(\d+)\b""").find(line)
            if (header != null) {
                display = header.groupValues[1].toInt()
                continue
            }
            val current = display ?: continue
            if (!Regex("""^\s*\* Hist\s+#\d+:""").containsMatchIn(line) || !line.contains(" $pkg/")) continue
            val id = Regex("""\bt(\d+)\b""").find(line.substringAfter(" $pkg/"))?.groupValues?.get(1)?.toIntOrNull()
            if (id != null) return TerminalTask(id, current)
        }
        return null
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
            d.launch -> TerminalOpen.Start(replace = task != null)
            task == null -> TerminalOpen.Keep(d.state)
            task.display == 0 -> TerminalOpen.Show(task)
            else -> TerminalOpen.Keep("terminal_on_background_display")
        }
        return d to action
    }

    /** The task of [pkg] resumed on top of [display], or null. */
    fun resumedTask(activities: String, pkg: String, display: Int): Int? {
        var current: Int? = null
        for (line in activities.lineSequence()) {
            val header = Regex("""^Display #(\d+)\b""").find(line)
            if (header != null) {
                current = header.groupValues[1].toInt()
                continue
            }
            if (current != display || !line.contains("topResumedActivity=")) continue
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
     * How the launch at [launchAt] (wall clock) ended: the newest failure or found service after
     * it, so a failure from an earlier launch is never charged to a later session.
     */
    fun launchOutcome(events: List<Pair<String, Long>>, launchAt: Long): String? =
        if (launchAt <= 0L) null
        else events.lastOrNull { it.second >= launchAt && (it.first in FAILURES || it.first == "terminal_service_found") }?.first
}
