package com.mobilemcp.pro.service

import org.junit.Assert.*
import org.junit.Test

class ConnectivityTest {
    private val cold = ConnectivityPolicy(true, true, true, false, true, false)

    @Test fun restoresPairedColdStartOnce() {
        assertTrue(cold.restore)
        assertFalse(cold.copy(pending = false).restore)
        assertFalse(cold.copy(wireless = true).restore)
        assertFalse(cold.copy(wireless = null).restore)
        assertFalse(cold.copy(wifi = false).restore)
    }

    @Test fun explicitOptOutWins() {
        for (policy in listOf(cold.copy(enabled = false), cold.copy(pairedReconnect = false))) {
            assertFalse(policy.restore)
            assertFalse(policy.warmShell)
        }
    }

    @Test fun recoverRequestedAndVerifiedConnectionsAfterDiscoveryTimeout() {
        val stale = cold.copy(wireless = true, pending = false)
        assertTrue(stale.shouldRefresh("requested", false))
        assertTrue(stale.shouldRefresh("verified", false))
        assertFalse(stale.shouldRefresh("verified", true))
        for (phase in listOf("none", "off", "rearming", "refresh_requested", "denied"))
            assertFalse(stale.shouldRefresh(phase, false))
        for (policy in listOf(cold, stale.copy(wireless = null), stale.copy(wifi = false),
                stale.copy(enabled = false), stale.copy(pairedReconnect = false), stale.copy(shell = true)))
            assertFalse(policy.shouldRefresh("requested", false))
        assertFalse(stale.shouldRefresh("requested", true))
    }

    // Boot 42: Wi-Fi arrives late, Android turns the first write back off.
    @Test fun revertedColdStartWriteIsRetriedUntilAndroidKeepsIt() {
        val first = cold.restoreDecision("verified", 0, explicit = false, due = true, canWrite = true)
        assertEquals(RestoreDecision(request = true, phase = "requested"), first)
        // Episode stays open after the write: still pending, still off.
        val reverted = cold.restoreDecision("requested", 0, false, true, true)
        assertEquals("system_reverted", reverted.phase)
        assertEquals(1, reverted.attempts)
        assertEquals(10_000L, reverted.retryDelayMs)
        assertFalse(reverted.request || reverted.close)
        // Not before the delay.
        assertEquals(RestoreDecision(attempts = 1), cold.restoreDecision("system_reverted", 1, false, false, true))
        val retry = cold.restoreDecision("system_reverted", 1, false, true, true)
        assertTrue(retry.request)
        assertEquals("requested", retry.phase)
        // Android keeps it: close the episode, phase waits for the ADB connection to record verified.
        assertEquals(RestoreDecision(close = true), cold.copy(wireless = true).restoreDecision("requested", 1, false, true, true))
    }

    // Boot 42 log: Android turned it on and back off within 123 ms.
    @Test fun oneOnReadingDoesNotCloseTheEpisode() {
        val on = cold.copy(wireless = true)
        val glimpse = on.restoreDecision("requested", 1, false, true, true, confirmed = false)
        assertEquals(RestoreDecision(attempts = 1), glimpse)
        // Back off at the next tick: still a revert inside the open episode, not owner intent.
        val reverted = cold.restoreDecision("requested", glimpse.attempts, false, true, true)
        assertEquals("system_reverted", reverted.phase)
        assertEquals(2, reverted.attempts)
        assertEquals(RestoreDecision(close = true), on.restoreDecision("requested", 1, false, true, true, confirmed = true))
    }

    @Test fun waitsForAnAddressedWifiNetwork() {
        // Joining: transport without an address. Hotspot without Internet but with an address is ready.
        val joining = cold.copy(wifiReady = false)
        assertTrue(joining.wifi)
        assertFalse(joining.restore)
        assertTrue(cold.copy(wifiReady = true).restore)
        assertFalse(cold.copy(wifi = false, wifiReady = false).restore)
    }

    @Test fun explicitRestoreWritesOnAJoiningNetwork() {
        val joining = cold.copy(wifiReady = false, pending = false)
        assertEquals(RestoreDecision(request = true, phase = "requested"), joining.restoreDecision("off", 0, true, false, true))
        assertEquals(RestoreDecision(), joining.copy(pending = true).restoreDecision("off", 0, false, true, true))
    }

    @Test fun revertedWritesAreBounded() {
        val delays = mutableListOf<Long>()
        var attempts = 0
        while (true) {
            val d = cold.restoreDecision("requested", attempts, false, true, true)
            assertEquals("system_reverted", d.phase)
            assertFalse(d.request)
            if (d.close) break
            delays += d.retryDelayMs
            attempts = d.attempts
        }
        assertEquals(listOf(10_000L, 30_000L, 60_000L), delays)
        assertEquals(ConnectivityPolicy.MAX_RESTORE_WRITES - 1, attempts)
        // After giving up (episode closed) nothing more is written and the phase is not owner intent.
        assertEquals(RestoreDecision(), cold.copy(pending = false).restoreDecision("system_reverted", 0, false, true, true))
        // Giving up ends this episode only: the next Wi-Fi return still opens one.
        assertFalse(ConnectivityPolicy.tracksWireless("system_reverted"))
        for (phase in listOf("off", "verified", "requested", "none")) assertTrue(ConnectivityPolicy.tracksWireless(phase))
    }

    @Test fun offAfterTheEpisodeClosedIsOwnerIntent() {
        val live = cold.copy(pending = false)
        for (phase in listOf("requested", "refresh_requested", "verified"))
            assertEquals(RestoreDecision(phase = "off"), live.restoreDecision(phase, 0, false, true, true))
        assertEquals(RestoreDecision(), live.restoreDecision("off", 0, false, true, true))
    }

    @Test fun explicitAndRearmingKeepTheirPaths() {
        val live = cold.copy(pending = false)
        assertEquals(RestoreDecision(request = true, phase = "requested"), live.restoreDecision("off", 0, true, false, true))
        assertEquals(RestoreDecision(request = true, phase = "requested"), cold.restoreDecision("requested", 2, true, false, true).copy(attempts = 0))
        assertEquals(RestoreDecision(request = true, phase = "refresh_requested"), cold.restoreDecision("rearming", 0, false, true, true))
        assertEquals(RestoreDecision(phase = "refresh_requested", close = true),
            cold.copy(wireless = true).restoreDecision("rearming", 0, false, true, true))
        assertEquals(RestoreDecision(phase = "requested"), live.copy(wireless = true).restoreDecision("verified", 0, true, true, true))
        // A denied write without the permission is not retried by the background tick.
        assertEquals(RestoreDecision(), cold.restoreDecision("denied", 0, false, true, false))
        assertTrue(cold.restoreDecision("denied", 0, false, true, true).request)
        assertEquals(RestoreDecision(), cold.copy(wireless = null).restoreDecision("requested", 0, false, true, true))
    }

    @Test fun existingBinderDoesNotNeedAnotherActivation() {
        assertTrue(cold.warmShell)
        assertFalse(cold.copy(shell = true).warmShell)
    }

    // One reading every five seconds, as the recovery worker takes them on Wi-Fi network 7.
    private val live = WirelessMemory(on = true, network = 7)

    // 25 December: Android turned the setting off with the Wi-Fi drop, a moment before the drop itself was readable.
    @Test fun offJustBeforeWifiDropsIsNotTheOwners() {
        val glimpse = live.read(on = false, networks = setOf(7L), current = 7, now = 100_000)
        assertFalse(glimpse.settled || glimpse.changed)
        assertTrue("a drop after it opens a recovery episode", glimpse.memory.on)
        assertTrue(glimpse.memory.read(false, setOf(7L), 7, 105_000).memory.on)
    }

    // The phone sleeps between two readings: Wi-Fi went and came back, and only the network's number tells.
    @Test fun offOnAnotherNetworkIsNotTheOwners() {
        val back = live.read(on = false, networks = setOf(8L), current = 8, now = 1_600_000)
        assertTrue(back.changed)
        assertFalse(back.settled)
        assertTrue(back.memory.on)
        // A second Wi-Fi network beside the known one changes nothing.
        assertFalse(live.read(false, setOf(7L, 8L), 8, 1_600_000).changed)
    }

    @Test fun offThatLastsOnTheSameNetworkIsTheOwners() {
        var memory = live
        for (now in 100_000L until 100_000L + WirelessMemory.SETTLE_MS step 5_000) {
            val r = memory.read(false, setOf(7L), 7, now)
            assertFalse(r.settled || r.changed)
            assertTrue(r.memory.on)
            memory = r.memory
        }
        val r = memory.read(false, setOf(7L), 7, 100_000L + WirelessMemory.SETTLE_MS)
        assertTrue(r.settled)
        assertFalse(r.memory.on)
        // It stays off, on this network and on the next.
        assertFalse(r.memory.read(false, setOf(8L), 8, 900_000).changed)
        assertFalse(r.memory.read(false, setOf(8L), 8, 990_000).memory.on)
    }

    /** Moving between access points of one network: Android turns it off, and the network keeps its number. */
    @Test fun offThatAndroidWroteIsNotTheOwners() {
        val late = 100_000L + WirelessMemory.SETTLE_MS
        val early = live.read(false, setOf(7L), 7, 100_000) { error("not asked before the off has lasted") }
        val r = early.memory.read(false, setOf(7L), 7, late) { true }
        assertTrue(r.changed); assertFalse(r.settled); assertTrue(r.memory.on)
        // Unreadable, or written by anyone else, it is the owner's as before.
        val own = early.memory.read(false, setOf(7L), 7, late) { false }
        assertTrue(own.settled); assertFalse(own.changed); assertFalse(own.memory.on)
        // Already known to be off: nothing to put back.
        assertFalse(own.memory.read(false, setOf(7L), 7, late + 60_000) { true }.changed)
    }
    @Test fun whoTurnedItOffIsReadFromAndroidsOwnRecord() {
        fun line(pkg: String, value: Int) = "_id:21294 name:adb_wifi_enabled pkg:$pkg value:$value default:1 defaultSystemSet:true"
        assertTrue(WirelessMemory.offByAndroid(line("android", 0)))
        for (other in listOf(line("com.android.settings", 0), line("com.mobilemcp.pro", 0), line("android", 1), line("android.x", 0), "", "adb_wifi_enabled"))
            assertFalse(other, WirelessMemory.offByAndroid(other))
        // After giving up on Android's own reverts it is not asked, so POCO does not write for ever.
        val prepare = SourceScan.block("Connectivity.kt", "@Synchronized fun prepare(")
        assertTrue("ConnectivityPolicy.tracksWireless(phase(c)) && offByAndroid(c)" in prepare)
        assertTrue("EmbeddedShell.status()[\"connected\"].asBoolean" in SourceScan.block("Connectivity.kt", "private fun offByAndroid("))
    }
    @Test fun onIsRememberedWithItsNetwork() {
        val on = WirelessMemory().read(on = true, networks = setOf(9L), current = 9, now = 5_000)
        assertEquals(WirelessMemory(on = true, network = 9), on.memory)
        assertFalse(on.settled || on.changed)
        // An off that did not last leaves no trace.
        val off = on.memory.read(false, setOf(9L), 9, 10_000).memory
        assertEquals(on.memory, off.read(true, setOf(9L), 9, 15_000).memory)
        assertFalse(on.memory.read(false, setOf(9L), 9, 900_000).settled)
        // The first readings after an update, before any network was remembered, are not a change.
        assertFalse(WirelessMemory(on = true).read(false, setOf(9L), 9, 5_000).changed)
    }

    @Test fun givingUpOnANetworkWaitsForTheNextOne() {
        val back = live.read(false, setOf(8L), 8, 5_000)
        assertTrue(back.changed)
        val closed = back.memory.closed(on = false, network = 8)
        assertTrue(closed.on)
        assertFalse(closed.read(false, setOf(8L), 8, 10_000).changed)
        assertTrue(closed.read(false, setOf(9L), 9, 15_000).changed)
        assertEquals(WirelessMemory(on = true, network = 8), WirelessMemory().closed(on = true, network = 8))
    }
}
