package com.myappvpn.service

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure scheduling/work rules for one planned background scan.
 *
 * A planned scan owns a queue and drains it: chunks are processed back-to-back with the dynamic
 * [ProbeConcurrencyPolicy] limit, and no artificial delay is inserted while items remain. The
 * user's 5 / 10 / 20 / 30 minute setting is the interval between planned scan *starts*, so a
 * long scan shortens (or eliminates) the following idle wait instead of adding a full interval
 * after completion.
 */
object BackgroundScanPolicy {

    /** Builds one scan queue in caller ranking order: distinct, not active, not excluded/scanned. */
    fun <T> queue(
        candidates: List<T>,
        serverId: (T) -> String,
        activeServerId: String?,
        excludedIds: Set<String> = emptySet(),
        alreadyScannedIds: Set<String> = emptySet(),
        limit: Int,
    ): List<T> {
        if (limit <= 0) return emptyList()
        val seen = HashSet<String>()
        return candidates.asSequence()
            .filter { candidate ->
                val id = serverId(candidate).trim()
                id.isNotEmpty() && id != activeServerId && id !in excludedIds &&
                    id !in alreadyScannedIds && seen.add(id)
            }
            .take(limit)
            .toList()
    }

    /** Dynamic worker count for this device and the user's Auto parallelism preference. */
    fun parallelism(configuredParallelism: Int, memoryClassMb: Int): Int =
        AutoSelectSettingsPolicy.effectiveParallelism(configuredParallelism, memoryClassMb)

    /**
     * A foreground Auto search (connect alternative / failover, published as
     * [AppPathHealth.SEARCHING]) owns the probe budget: the planned background scan pauses
     * instead of competing for throwaway Xray processes, the radio, or the same candidates.
     * Other health states (including EXHAUSTED backing off) do not stop the scan.
     */
    fun yieldsToForegroundSearch(health: AppPathHealth?): Boolean = health is AppPathHealth.SEARCHING

    /** Milliseconds until the next planned scan may start; zero when its start is already due. */
    fun remainingDelayMs(scanStartedAtMs: Long, nowMs: Long, intervalMinutes: Int): Long {
        val intervalMs = AutoSelectSettingsPolicy.scanMinutes(intervalMinutes) * 60_000L
        if (scanStartedAtMs <= 0L) return intervalMs
        return (scanStartedAtMs + intervalMs - nowMs).coerceAtLeast(0L)
    }

    /**
     * Processes the whole queue in input order, at most [parallelism] handlers at once. A new
     * chunk starts immediately after the previous one; there is intentionally no pacing delay
     * between candidates while the queue is non-empty.
     */
    suspend fun <T, R> process(
        items: List<T>,
        parallelism: Int,
        handler: suspend (T) -> R,
    ): List<R> {
        if (items.isEmpty()) return emptyList()
        val workers = parallelism.coerceAtLeast(1)
        return coroutineScope {
            items.chunked(workers).flatMap { chunk ->
                chunk.map { item -> async { handler(item) } }.awaitAll()
            }
        }
    }

    /** Single-flight gate: only one planned scan may be in its probing phase at a time. */
    class ScanGate {
        private val running = AtomicBoolean(false)

        val isRunning: Boolean get() = running.get()

        fun tryStart(): Boolean = running.compareAndSet(false, true)

        fun finish() {
            running.set(false)
        }
    }
}
