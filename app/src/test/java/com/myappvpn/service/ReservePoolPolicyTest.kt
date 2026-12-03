package com.myappvpn.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ReservePoolPolicyTest {

    @Test fun `candidate scan queue preserves ranking without a hidden fixed cap`() {
        val candidates = (0 until 100).toList()
        assertEquals(candidates, ReservePoolPolicy.candidatesForScan(candidates))
        assertEquals(listOf(3, 1, 2), ReservePoolPolicy.candidatesForScan(listOf(3, 1, 3, 2, 1)))
    }

    @Test fun `configured reserve sizes three five and eight are honoured`() {
        assertEquals(3, ReservePoolPolicy.targetCount(40, 3))
        assertEquals(5, ReservePoolPolicy.targetCount(40, 5))
        assertEquals(8, ReservePoolPolicy.targetCount(40, 8))
        assertEquals(ReservePoolPolicy.MAX_RESERVES, ReservePoolPolicy.targetCount(40, 8))
    }

    @Test fun `reserve target is bounded only by availability and invalid setting falls back safely`() {
        assertEquals(0, ReservePoolPolicy.targetCount(0, 8))
        assertEquals(1, ReservePoolPolicy.targetCount(1, 8))
        assertEquals(2, ReservePoolPolicy.targetCount(2, 5))
        assertEquals(3, ReservePoolPolicy.targetCount(40, 4)) // unsupported -> default 3
    }

    @Test fun `ready reserves use configured size three`() {
        val ready = ready(configured = 3)
        assertEquals(listOf("app-1", "phys-1", "phys-2"), ready.map { it.serverId })
    }

    @Test fun `ready reserves use configured size five`() {
        val ready = ready(configured = 5)
        assertEquals(listOf("app-1", "phys-1", "phys-2", "phys-3", "phys-4"), ready.map { it.serverId })
    }

    @Test fun `ready reserves use configured size eight`() {
        val ready = ready(configured = 8)
        assertEquals(8, ready.size)
        assertEquals("phys-7", ready.last().serverId)
    }

    @Test fun `active unconfirmed cooling and unknown servers are not ready reserves`() {
        val ready = ReservePoolPolicy.readyReserves(
            candidateIds = listOf("active", "ready", "unconfirmed", "cooling"),
            physicalVerifiedIds = listOf("active", "ready", "cooling", "not-in-subscription"),
            appPathConfirmedIds = emptyList(),
            activeServerId = "active",
            configuredReserveSize = 8,
            excludedIds = setOf("cooling"),
        )
        assertEquals(listOf("ready"), ready.map { it.serverId })
        assertFalse(ready.any { it.serverId == "unconfirmed" })
    }

    @Test fun `duplicates are counted once and app path classification wins over physical probe`() {
        val ready = ReservePoolPolicy.readyReserves(
            candidateIds = listOf("same", "same", "other"),
            physicalVerifiedIds = listOf("same", "same", "other"),
            appPathConfirmedIds = listOf("same"),
            activeServerId = null,
            configuredReserveSize = 8,
        )
        assertEquals(
            listOf(
                ReserveCandidate("same", ReserveVerification.APP_PATH),
                ReserveCandidate("other", ReserveVerification.PHYSICAL_PROBE),
            ),
            ready,
        )
    }

    @Test fun `physical and app path reserves remain distinguishable`() {
        val ready = ReservePoolPolicy.readyReserves(
            candidateIds = listOf("through-vpn", "physical-only"),
            physicalVerifiedIds = listOf("physical-only", "through-vpn"),
            appPathConfirmedIds = listOf("through-vpn"),
            activeServerId = null,
            configuredReserveSize = 5,
        )
        assertEquals(ReserveVerification.APP_PATH, ready.first { it.serverId == "through-vpn" }.verification)
        assertEquals(ReserveVerification.PHYSICAL_PROBE, ready.first { it.serverId == "physical-only" }.verification)
    }

    private fun ready(configured: Int) = ReservePoolPolicy.readyReserves(
        candidateIds = listOf("active", "app-1") + (1..10).map { "phys-$it" } + listOf("unconfirmed"),
        physicalVerifiedIds = (1..10).map { "phys-$it" },
        appPathConfirmedIds = listOf("app-1"),
        activeServerId = "active",
        configuredReserveSize = configured,
    )
}
