package com.myappvpn.service

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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
     * Wall-clock budget of one scan cycle for the user's scan interval. A cycle that cannot
     * finish the whole list ends as a bounded stage instead: progress (scanned ids) is kept
     * and the next cycle continues with the remaining candidates — the interval means
     * "start a scan this often", not "the full list must fit or nothing counts".
     */
    fun cycleBudgetMs(intervalMinutes: Int): Long =
        (AutoSelectSettingsPolicy.scanMinutes(intervalMinutes) * 60_000L / 2)
            .coerceIn(60_000L, 10 * 60_000L)

    /**
     * Processes the queue with a bounded ROLLING worker pool: exactly [parallelism] workers,
     * each pulling the next item the moment it frees up. (The previous chunked
     * `chunked(workers).awaitAll()` made fast workers idle-wait for the slowest test of
     * their chunk — with ~7 s probes and 1000 servers that barrier alone stretched a full
     * scan towards 45 minutes.) [shouldContinue] is checked before every item so a pause
     * (foreground search / network change / cycle budget) stops new work at once; results
     * of already-running handlers are kept. Cancellation closes down all workers.
     */
    suspend fun <T, R> process(
        items: List<T>,
        parallelism: Int,
        shouldContinue: () -> Boolean = { true },
        handler: suspend (T) -> R,
    ): List<R> {
        if (items.isEmpty()) return emptyList()
        val workers = parallelism.coerceIn(1, items.size)
        val results = java.util.Collections.synchronizedList(ArrayList<R>())
        val index = java.util.concurrent.atomic.AtomicInteger(0)
        coroutineScope {
            repeat(workers) {
                launch {
                    while (shouldContinue()) {
                        val i = index.getAndIncrement()
                        if (i >= items.size) break
                        results += handler(items[i])
                    }
                }
            }
        }
        return results.toList()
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
