package com.myappvpn.service

import com.myappvpn.domain.validation.MicroTestResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeOutcomePolicyTest {
    private fun fail(id: String, reason: String) = MicroTestResult(id, false, errorReason = reason)

    @Test fun `harness failures defer search without blaming servers`() {
        val results = listOf(fail("a", "no_free_port"), fail("b", "start_failed: io"))
        assertFalse(ProbeOutcomePolicy.requiresPhysicalCheck(results, winnerFound = false))
        val decision = ProbeOutcomePolicy.evaluate(results, winnerFound = false, physicalInternetAvailable = false)
        assertTrue(decision.deferred)
        assertTrue(decision.conclusiveFailures.isEmpty())
    }

    @Test fun `physical outage defers server failures without recording them`() {
        val results = listOf(fail("a", "timeout"), fail("b", "http_503"))
        assertTrue(ProbeOutcomePolicy.requiresPhysicalCheck(results, winnerFound = false))
        val decision = ProbeOutcomePolicy.evaluate(results, winnerFound = false, physicalInternetAvailable = false)
        assertTrue(decision.deferred)
        assertTrue(decision.conclusiveFailures.isEmpty())
    }

    @Test fun `online physical path makes candidate failures conclusive`() {
        val results = listOf(fail("a", "timeout"), fail("b", "http_503"))
        val decision = ProbeOutcomePolicy.evaluate(results, winnerFound = false, physicalInternetAvailable = true)
        assertFalse(decision.deferred)
        assertEquals(listOf("a", "b"), decision.conclusiveFailures.map { it.serverId })
    }

    @Test fun `a successful winner proves path and keeps harness failures out`() {
        val results = listOf(
            MicroTestResult("good", true, latencyMs = 80),
            fail("server-fail", "timeout"),
            fail("harness-fail", "xray_crashed"),
        )
        assertFalse(ProbeOutcomePolicy.requiresPhysicalCheck(results, winnerFound = true))
        val decision = ProbeOutcomePolicy.evaluate(results, winnerFound = true, physicalInternetAvailable = false)
        assertFalse(decision.deferred)
        assertEquals(listOf("server-fail"), decision.conclusiveFailures.map { it.serverId })
    }
}
