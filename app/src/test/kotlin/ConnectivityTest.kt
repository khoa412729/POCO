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
}
