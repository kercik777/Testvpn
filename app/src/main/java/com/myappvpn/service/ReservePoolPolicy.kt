package com.myappvpn.service

/** How a reserve earned its readiness on the current network. */
enum class ReserveVerification {
    /** A real XrayMicroTest passed over the physical network; pinning still needs app-path confirmation. */
    PHYSICAL_PROBE,

    /** The server carried the live VPN and the applications' DNS/TLS path passed through it. */
    APP_PATH,
}

data class ReserveCandidate(
    val serverId: String,
    val verification: ReserveVerification,
)

/**
 * The ready-reserve set used by Auto. It is deliberately computed only from the per-network
 * ledger inputs supplied by the caller:
 *
 *  - [ReserveVerification.PHYSICAL_PROBE]: fresh successful XrayMicroTest probes;
 *  - [ReserveVerification.APP_PATH]: routes confirmed through the running VPN.
 *
 * A global profile stamp, a TCP/handshake hint, a latency value, the active server, a cooling
 * server or a duplicate ID never makes a server "ready" by itself. The configured user setting
 * (3 / 5 / 8) is the target; memory and link estimates pace probing elsewhere and do not silently
 * shrink the reserve the user asked for.
 */
object ReservePoolPolicy {
    /** Highest reserve size exposed by the settings UI; not a hidden cap below the setting. */
    const val MAX_RESERVES = 8

    /** App-path confirmations remain reserve evidence for this long on the same network. */
    const val APP_PATH_RESERVE_WINDOW_MS = 24 * 60 * 60_000L

    /** Preserve ranking and remove duplicate work; the caller's user scan limit is the only cap. */
    fun <T> candidatesForScan(candidates: List<T>): List<T> = candidates.distinct()

    /** Number of ready reserves to aim for: the user's 3 / 5 / 8 setting, bounded by availability. */
    fun targetCount(candidateCount: Int, configuredReserveSize: Int): Int {
        if (candidateCount <= 0) return 0
        return minOf(candidateCount, AutoSelectSettingsPolicy.reserveSize(configuredReserveSize))
    }

    /**
     * Ready reserves, app-path confirmations first (in the caller's ranking), then fresh physical
     * probes. [candidateIds] is the complete eligible universe (not just the active Xray window);
     * IDs absent from both verified lists are unconfirmed and are not returned.
     */
    fun readyReserves(
        candidateIds: Collection<String>,
        physicalVerifiedIds: List<String>,
        appPathConfirmedIds: List<String>,
        activeServerId: String?,
        configuredReserveSize: Int,
        excludedIds: Set<String> = emptySet(),
    ): List<ReserveCandidate> {
        val candidates = candidateIds.mapTo(HashSet()) { it.trim() }.also { it.remove("") }
        if (candidates.isEmpty()) return emptyList()

        val ready = ArrayList<ReserveCandidate>()
        val seen = HashSet<String>()
        fun add(id: String, verification: ReserveVerification) {
            val serverId = id.trim()
            if (serverId.isEmpty() || serverId == activeServerId || serverId in excludedIds) return
            if (serverId !in candidates || !seen.add(serverId)) return
            ready += ReserveCandidate(serverId, verification)
        }

        // If an ID is in both ledgers, APP_PATH is the stronger and only classification.
        appPathConfirmedIds.forEach { add(it, ReserveVerification.APP_PATH) }
        physicalVerifiedIds.forEach { add(it, ReserveVerification.PHYSICAL_PROBE) }

        return ready.take(targetCount(candidates.size, configuredReserveSize))
    }

    fun readyCount(
        candidateIds: Collection<String>,
        physicalVerifiedIds: List<String>,
        appPathConfirmedIds: List<String>,
        activeServerId: String?,
        configuredReserveSize: Int,
        excludedIds: Set<String> = emptySet(),
    ): Int = readyReserves(
        candidateIds,
        physicalVerifiedIds,
        appPathConfirmedIds,
        activeServerId,
        configuredReserveSize,
        excludedIds,
    ).size
}
