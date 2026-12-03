package com.myappvpn.domain.usecase

import com.myappvpn.data.model.ServerProfile
import com.myappvpn.data.repository.BalancerPoolPolicy

/**
 * Pure pool planning extracted from [ConnectVpnUseCase].
 *
 * [Plan.activePool] is only the bounded window initially loaded into Xray. It is not the Auto
 * candidate universe: [Plan.rankedCandidates] keeps every eligible server in Auto order, so a
 * verified server ranked beyond the active window can later be promoted (for example by adding
 * its outbound to the running balancer) without first loading all servers into Xray.
 */
object AutoPoolPlanner {
    /** Maximum number of outbounds initially materialised in the running Xray balancer. */
    const val ACTIVE_POOL_LIMIT = 50

    data class Plan(
        val activePool: List<ServerProfile>,
        val rankedCandidates: List<ServerProfile>,
    )

    fun plan(
        candidates: List<ServerProfile>,
        recentSuccesses: List<String> = emptyList(),
        recentProbeSuccesses: List<String> = emptyList(),
        coolingDown: Set<String> = emptySet(),
        failedBefore: Set<String> = emptySet(),
        tried: Set<String> = emptySet(),
        seed: Long = 0L,
        activePoolLimit: Int = ACTIVE_POOL_LIMIT,
    ): Plan {
        val distinct = candidates.distinctBy { it.id }
        val ranked = BalancerPoolPolicy.order(
            candidates = distinct,
            recentSuccesses = recentSuccesses,
            failedBefore = failedBefore,
            recentProbeSuccesses = recentProbeSuccesses,
        )
        val active = BalancerPoolPolicy.select(
            BalancerPoolPolicy.Inputs(
                candidates = distinct,
                recentSuccesses = recentSuccesses,
                recentProbeSuccesses = recentProbeSuccesses,
                coolingDown = coolingDown,
                failedBefore = failedBefore,
                tried = tried,
                seed = seed,
            ),
            activePoolLimit,
        )
        return Plan(activePool = active, rankedCandidates = ranked)
    }

    /**
     * First ready candidate in ready-list order. Membership in [activePoolIds] is deliberately
     * not required: an outside-window candidate is exactly what dynamic promotion is for.
     */
    fun promotionCandidate(
        rankedCandidates: List<ServerProfile>,
        activePoolIds: Set<String>,
        readyCandidateIds: List<String>,
        activeServerId: String?,
        excludedIds: Set<String> = emptySet(),
    ): ServerProfile? {
        val byId = rankedCandidates.associateBy { it.id }
        return readyCandidateIds.asSequence()
            .distinct()
            .mapNotNull { byId[it] }
            .firstOrNull { candidate ->
                candidate.id != activeServerId && candidate.id !in excludedIds
            }
    }

    fun isOutsideActivePool(serverId: String, activePoolIds: Set<String>): Boolean =
        serverId !in activePoolIds
}
