package com.myappvpn.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveSwitchPolicyTest {

    private val minute = 60_000L

    @Test fun `first quality switch still waits for the minimum session age`() {
        // Shortened from 15 min to 3 min: the candidate has just proven itself in fresh
        // paired full probes, so the wait only guards the brand-new session's settling.
        assertFalse(allowed(now = 1_000L + 2 * minute, sessionStarted = 1_000L))
        assertTrue(allowed(now = 1_000L + 3 * minute, sessionStarted = 1_000L))
    }

    @Test fun `ordinary cooldown blocks rapid repeated switches`() {
        assertFalse(
            allowed(
                now = 84 * minute,
                sessionStarted = 0L,
                lastSwitch = 80 * minute,
                lastFrom = "a",
                lastTo = "b",
                candidate = "c",
                current = "b",
            ),
        )
        assertTrue(
            allowed(
                now = 86 * minute,
                sessionStarted = 0L,
                lastSwitch = 80 * minute,
                lastFrom = "a",
                lastTo = "b",
                candidate = "c",
                current = "b",
            ),
        )
    }

    @Test fun `immediate reversal needs the long hysteresis window`() {
        // A -> B happened; switching B -> A after only the ordinary cooldown is a reversal.
        assertFalse(
            allowed(
                now = 80 * minute,
                sessionStarted = 0L,
                lastSwitch = 60 * minute,
                lastFrom = "a",
                lastTo = "b",
                candidate = "a",
                current = "b",
            ),
        )
        assertTrue(
            allowed(
                now = 91 * minute,
                sessionStarted = 0L,
                lastSwitch = 60 * minute,
                lastFrom = "a",
                lastTo = "b",
                candidate = "a",
                current = "b",
            ),
        )
    }

    @Test fun `same or blank server never passes the gate`() {
        assertFalse(allowed(now = 100 * minute, sessionStarted = 0L, candidate = "active", current = "active"))
        assertFalse(allowed(now = 100 * minute, sessionStarted = 0L, candidate = "", current = "active"))
    }

    private fun allowed(
        now: Long,
        sessionStarted: Long,
        lastSwitch: Long = 0L,
        lastFrom: String? = null,
        lastTo: String? = null,
        candidate: String = "candidate",
        current: String = "active",
    ) = ProactiveSwitchPolicy.allowed(
        nowMs = now,
        sessionStartedAtMs = sessionStarted,
        lastSwitchAtMs = lastSwitch,
        lastFromServerId = lastFrom,
        lastToServerId = lastTo,
        candidateServerId = candidate,
        currentServerId = current,
    )
}
