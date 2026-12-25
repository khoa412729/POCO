package com.mobilemcp.pro.service

/**
 * Restore per boot or Wi-Fi return until Android is observed to keep Wireless debugging on.
 * A manual off on a live network, after the episode closed, stays off: see [WirelessMemory].
 */
internal data class ConnectivityPolicy(
    val enabled: Boolean, val pairedReconnect: Boolean, val wifi: Boolean,
    val wireless: Boolean?, val pending: Boolean, val shell: Boolean,
    // Wi-Fi joined and addressed. Transport alone can precede the AP association Android checks.
    val wifiReady: Boolean = wifi
) {
    val restore get() = enabled && pairedReconnect && wifi && wifiReady && wireless == false && pending
    // One corrective cycle per recovery episode, including a previously verified connection.
    fun shouldRefresh(phase: String, native: Boolean) =
        phase in setOf("requested", "verified") && enabled && pairedReconnect && wifi && wireless == true &&
            !shell && !native

    val warmShell get() = enabled && pairedReconnect && !shell

    /**
     * One recovery tick, after the opt-in, Wi-Fi and readable-setting checks.
     * Android can turn the setting back off right after POCO writes it (Wi-Fi still
     * settling at boot). While the episode is open that is a system revert, not the
     * owner's choice: wait and write again, a bounded number of times. [confirmed] means
     * the setting also read on at the previous tick: Android can flip it back within
     * milliseconds, so one reading does not close the episode.
     */
    fun restoreDecision(previous: String, attempts: Int, explicit: Boolean, due: Boolean,
                        canWrite: Boolean, confirmed: Boolean = true): RestoreDecision {
        val rearming = previous == "rearming"
        val on = wireless ?: return RestoreDecision()
        if (on) return RestoreDecision(
            phase = if (rearming) "refresh_requested" else if (explicit) "requested" else null,
            close = pending && confirmed, attempts = if (pending && !confirmed) attempts else 0)
        if (!restore && !explicit)
            return RestoreDecision(phase = if (previous in OWNED) "off" else null, attempts = attempts)
        if (!explicit && previous in WRITTEN) {
            val reverted = attempts + 1
            return if (reverted >= MAX_RESTORE_WRITES) RestoreDecision(phase = REVERTED, close = true)
            else RestoreDecision(phase = REVERTED, attempts = reverted,
                retryDelayMs = RETRY_DELAYS_MS[reverted - 1])
        }
        if (!explicit && previous == REVERTED && !due) return RestoreDecision(attempts = attempts)
        // Android still owns pairing and Wi-Fi trust. Never approve a network or alter keys.
        if (!explicit && previous == "denied" && !canWrite) return RestoreDecision(attempts = attempts)
        return RestoreDecision(request = true, phase = if (rearming) "refresh_requested" else "requested",
            attempts = attempts)
    }

    companion object {
        const val REVERTED = "system_reverted"
        const val MAX_RESTORE_WRITES = 4
        val RETRY_DELAYS_MS = longArrayOf(10_000, 30_000, 60_000)
        private val WRITTEN = setOf("requested", "refresh_requested")
        private val OWNED = setOf("requested", "refresh_requested", "verified")
        // After giving up, Android's off is not the owner's: keep was_wireless so a later Wi-Fi return retries.
        fun tracksWireless(phase: String) = phase != REVERTED
    }
}

/** [close] ends the recovery episode; [attempts] counts writes Android reverted in it. */
internal data class RestoreDecision(
    val request: Boolean = false, val phase: String? = null, val attempts: Int = 0,
    val close: Boolean = false, val retryDelayMs: Long = 0
)

/**
 * What POCO remembers of Wireless debugging while no recovery episode is open. Android turns the
 * setting off with every Wi-Fi drop, at times a moment before the drop itself can be read, and the
 * phone may sleep through a drop and the return. So an off is the owner's only once it has lasted
 * [SETTLE_MS] on the network ([network], Android's own number for it) where the setting was on.
 * Android also turns it off when the phone moves to another access point of the same network, which
 * keeps its number. Android's record of who wrote the setting tells that apart from the owner.
 */
internal data class WirelessMemory(val on: Boolean = false, val network: Long = 0, val offSince: Long = 0) {
    /** [changed]: Wi-Fi went and came back unseen or Android wrote the off, so it is Android's. [settled]: it is the owner's. */
    data class Reading(val memory: WirelessMemory, val changed: Boolean = false, val settled: Boolean = false)

    fun read(on: Boolean, networks: Set<Long>, current: Long, now: Long, byAndroid: () -> Boolean = { false }): Reading {
        if (on) return Reading(WirelessMemory(true, if (network in networks) network else current))
        if (this.on && network != 0L && network !in networks) return Reading(copy(offSince = 0), changed = true)
        val since = if (offSince == 0L) now else offSince
        val settled = now - since >= SETTLE_MS
        if (settled && this.on && byAndroid()) return Reading(copy(offSince = 0), changed = true)
        return Reading(copy(on = this.on && !settled, offSince = since), settled = settled)
    }

    /** After an episode, given up ones included: only another Wi-Fi network or return opens the next. */
    fun closed(on: Boolean, network: Long) = WirelessMemory(on || this.on, network)

    companion object {
        const val SETTLE_MS = 15_000L
        /** From a line of `dumpsys settings`. Android leaves the name of whoever turned it off; its own is `android`. */
        fun offByAndroid(line: String) = Regex("""\bname:adb_wifi_enabled pkg:android value:0\b""").containsMatchIn(line)
    }
}
