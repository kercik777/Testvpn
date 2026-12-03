package com.myappvpn.domain.usecase

import com.myappvpn.data.model.ServerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The testable pool-selection core used by ConnectVpnUseCase: the active Xray window is bounded,
 * but the ranked Auto candidate universe is not.
 */
class AutoPoolPlannerTest {

    private fun server(i: Int) = ServerProfile(
        id = "s$i",
        name = "s$i",
        flag = "",
        country = "Germany",
        address = "10.0.$i.1",
        port = 443,
        vlessUri = "vless://s$i",
        subRank = i,
    )

    @Test fun `active window is bounded while every candidate remains ranked`() {
        val candidates = (0 until 120).map(::server)
        val plan = AutoPoolPlanner.plan(candidates, seed = 7L)
        assertEquals(AutoPoolPlanner.ACTIVE_POOL_LIMIT, plan.activePool.size)
        assertEquals(120, plan.rankedCandidates.size)
        assertEquals(candidates.map { it.id }, plan.rankedCandidates.map { it.id })
    }

    @Test fun `verified candidate beyond the first fifty can be promoted`() {
        val candidates = (0 until 120).map(::server)
        val plan = AutoPoolPlanner.plan(candidates, seed = 7L)
        val activeIds = (0 until AutoPoolPlanner.ACTIVE_POOL_LIMIT).map { "s$it" }.toSet()
        val candidate = AutoPoolPlanner.promotionCandidate(
            rankedCandidates = plan.rankedCandidates,
            activePoolIds = activeIds,
            readyCandidateIds = listOf("s99"),
            activeServerId = "s0",
        )
        assertEquals("s99", candidate?.id)
        assertTrue(AutoPoolPlanner.isOutsideActivePool("s99", activeIds))
        assertFalse(AutoPoolPlanner.isOutsideActivePool("s3", activeIds))
    }

    @Test fun `promotion skips active excluded and unknown candidates in ready order`() {
        val candidates = (0 until 80).map(::server)
        val plan = AutoPoolPlanner.plan(candidates)
        val candidate = AutoPoolPlanner.promotionCandidate(
            rankedCandidates = plan.rankedCandidates,
            activePoolIds = (0 until 50).map { "s$it" }.toSet(),
            readyCandidateIds = listOf("missing", "s60", "s61", "s62"),
            activeServerId = "s60",
            excludedIds = setOf("s61"),
        )
        assertEquals("s62", candidate?.id)
    }

    @Test fun `promotion returns null when no ready candidate is usable`() {
        val candidates = (0 until 10).map(::server)
        val plan = AutoPoolPlanner.plan(candidates)
        assertNull(
            AutoPoolPlanner.promotionCandidate(
                rankedCandidates = plan.rankedCandidates,
                activePoolIds = plan.activePool.map { it.id }.toSet(),
                readyCandidateIds = listOf("s1"),
                activeServerId = "s1",
            ),
        )
        assertNull(
            AutoPoolPlanner.promotionCandidate(
                rankedCandidates = plan.rankedCandidates,
                activePoolIds = emptySet(),
                readyCandidateIds = emptyList(),
                activeServerId = null,
            ),
        )
    }

    @Test fun `ledger successes can pull a deep candidate into the ranked front`() {
        val candidates = (0 until 100).map(::server)
        val plan = AutoPoolPlanner.plan(
            candidates = candidates,
            recentSuccesses = listOf("s99"),
            recentProbeSuccesses = listOf("s98"),
        )
        assertEquals(listOf("s99", "s98"), plan.rankedCandidates.take(2).map { it.id })
        assertEquals("s99", plan.activePool.first().id)
    }
}
