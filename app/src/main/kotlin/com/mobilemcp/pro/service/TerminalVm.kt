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
     * The newest Terminal lifecycle event in `logcat -v epoch` output and its wall-clock time.
     * Strings are AOSP android16-release TerminalApp's (tag VmTerminalApp).
     */
    fun lastEvent(log: String): Pair<String, Long>? {
        val lines = log.lines()
        var newest: Pair<String, Long>? = null
        for ((i, line) in lines.withIndex()) {
            val kind = when {
                // A ttyd service not found within Terminal's boot timeout (30 s on devices).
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
            newest = kind to time.groupValues[1].toLong() * 1000 + time.groupValues[2].toLong()
        }
        return newest
    }
}
