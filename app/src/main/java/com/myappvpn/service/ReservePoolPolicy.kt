package com.myappvpn.service

/** Conservative target for successful, cached server probes (not concurrent VPN tunnels). */
object ReservePoolPolicy {
    const val MAX_RESERVES = 5
    const val MAX_CANDIDATES_PER_SCAN = 12

    /** Preserve the caller's ranking while bounding work and battery/data use per scan. */
    fun <T> candidatesForScan(candidates: List<T>): List<T> = candidates.take(MAX_CANDIDATES_PER_SCAN)

    /**
     * Adapt the small cache target to subscription size, app memory class and the physical link's
     * reported downstream bandwidth. Unknown bandwidth gets a middle budget rather than zero.
     */
    fun targetCount(candidateCount: Int, memoryClassMb: Int, downstreamKbps: Int): Int {
        if (candidateCount <= 0) return 0
        val sizeCap = ((candidateCount + 3) / 4).coerceAtMost(MAX_RESERVES)
        val memoryCap = when {
            memoryClassMb < 128 -> 2
            memoryClassMb < 192 -> 3
            else -> MAX_RESERVES
        }
        val linkCap = when {
            downstreamKbps <= 0 -> 3
            downstreamKbps < 1_000 -> 2
            downstreamKbps < 5_000 -> 3
            else -> MAX_RESERVES
        }
        return minOf(candidateCount, sizeCap, memoryCap, linkCap, MAX_RESERVES).coerceAtLeast(1)
    }
}
