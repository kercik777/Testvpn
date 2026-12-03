package com.myappvpn.service

import com.myappvpn.domain.validation.MicroTestResult

/**
 * Quality ranking of fully verified servers (pure, unit-tested).
 *
 * "Fastest ping wins" is how the app used to pick servers that could not carry real
 * traffic. Ranking therefore starts from evidence, not latency:
 *  1. fully data-verified servers (≥64 KB transferred) always outrank the rest;
 *  2. among them, an effective cost mixes the generate_204 latency with the time to
 *     first data byte (a server can answer 204 fast and still crawl on real bodies);
 *  3. throughput breaks near-ties in favour of the faster pipe.
 */
object ServerQualityPolicy {

    /** Effective one-number cost of a verified result (lower = better); MAX_VALUE when unusable. */
    fun costMs(result: MicroTestResult): Long {
        if (!result.success) return Long.MAX_VALUE
        val firstData = if (result.firstDataMs >= 0) result.firstDataMs else result.latencyMs
        return result.latencyMs.toLong() + firstData / 2L
    }

    /** Comparator: fully working first, then lower effective cost, then higher throughput. */
    val comparator: Comparator<MicroTestResult> =
        compareBy<MicroTestResult> { !it.dataVerified }
            .thenBy { costMs(it) }
            .thenByDescending { it.throughputKbps }
            .thenBy { it.serverId }

    /** The best fully-working result, or null when nothing is proven to carry data. */
    fun best(results: Collection<MicroTestResult>): MicroTestResult? =
        results.filter { it.dataVerified }.minWithOrNull(comparator)

    /** Server ids ordered best-first (fully working first) for display / reserve ranking. */
    fun rankIds(results: Collection<MicroTestResult>): List<String> =
        results.sortedWith(comparator).map { it.serverId }
}
