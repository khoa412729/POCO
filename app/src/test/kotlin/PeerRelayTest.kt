package com.mobilemcp.pro.service

import org.junit.Assert.*
import org.junit.Test

class PeerRelayTest {
    private fun step(enabled: Boolean = true, script: Boolean = true, own: Boolean = false,
                     free: Boolean = true, now: Long = 10_000L, notBefore: Long = 0L) =
        peerRelayStep(enabled, script, own, free, now, notBefore)

    @Test fun startsOnlyWhenEnabledThePresentFileAndAFreePort() {
        assertEquals("start", step())
        assertEquals("disabled", step(enabled = false))
        assertEquals("missing", step(script = false))
        // A relay started by hand already listens: leave it alone.
        assertEquals("external", step(free = false))
    }

    @Test fun ownRelayIsKeptAndDisablingStopsIt() {
        assertEquals("running", step(own = true, free = false))
        assertEquals("disabled", step(enabled = false, own = true))
    }

    @Test fun aRelayThatKeepsExitingWaitsLongerUpToAMinute() {
        assertEquals("backoff", step(now = 10_000L, notBefore = 11_000L))
        assertEquals("start", step(now = 11_000L, notBefore = 11_000L))
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L),
            (0..7).map(::peerRelayBackoffMs))
    }
}
