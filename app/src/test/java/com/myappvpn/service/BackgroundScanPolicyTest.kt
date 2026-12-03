package com.myappvpn.service

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class BackgroundScanPolicyTest {

    @Test fun `queue drains beyond the first candidate and skips active excluded scanned and duplicates`() {
        val queue = BackgroundScanPolicy.queue(
            candidates = (0 until 20).map { "s$it" } + listOf("s3", "s4"),
            serverId = { it },
            activeServerId = "s0",
            excludedIds = setOf("s1"),
            alreadyScannedIds = setOf("s2"),
            limit = 100,
        )
        assertEquals((3 until 20).map { "s$it" }, queue)
    }

    @Test fun `queue respects the user scan limit as the only queue bound`() {
        val queue = BackgroundScanPolicy.queue(
            candidates = (0 until 20).map { "s$it" },
            serverId = { it },
            activeServerId = null,
            limit = 7,
        )
        assertEquals((0 until 7).map { "s$it" }, queue)
    }

    @Test fun `process checks every queued candidate with bounded parallelism and no inter-candidate pause`() = runTest {
        val running = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val started = AtomicInteger(0)
        val results = BackgroundScanPolicy.process((0 until 20).toList(), parallelism = 4) { item ->
            started.incrementAndGet()
            val nowRunning = running.incrementAndGet()
            peak.updateAndGet { maxOf(it, nowRunning) }
            try {
                delay(1_000L)
                item * 10
            } finally {
                running.decrementAndGet()
            }
        }
        assertEquals((0 until 20).map { it * 10 }, results.sorted())
        assertEquals(20, started.get())
        assertEquals(4, peak.get())
        // Five back-to-back waves of four: any artificial 1s pause between candidates would
        // push virtual time far beyond this.
        assertEquals(5_000L, currentTime)
    }

    @Test fun `rolling pool - a slow worker never blocks the next candidate`() = runTest {
        // Scenario I: with the old chunked barrier, item 2 could not start until the slow
        // item 0 finished its whole chunk. Rolling workers pull it as soon as item 1 frees.
        val events = java.util.Collections.synchronizedList(ArrayList<String>())
        val results = BackgroundScanPolicy.process(listOf(0, 1, 2), parallelism = 2) { item ->
            events += "start$item"
            delay(if (item == 0) 3_000L else 100L)
            events += "finish$item"
            item
        }
        assertEquals(setOf(0, 1, 2), results.toSet())
        assertTrue(events.toString(), events.indexOf("start2") < events.indexOf("finish0"))
        assertEquals(3_000L, currentTime)   // total is the slowest item, not the sum of chunks
    }

    @Test fun `shouldContinue false stops pulling new work and keeps finished results`() = runTest {
        val gate = java.util.concurrent.atomic.AtomicBoolean(true)
        val started = AtomicInteger(0)
        val results = BackgroundScanPolicy.process(
            (0 until 10).toList(), parallelism = 1,
            shouldContinue = { gate.get() },
        ) { item ->
            started.incrementAndGet()
            if (item == 2) gate.set(false)
            item
        }
        assertEquals(listOf(0, 1, 2), results.sorted())
        assertEquals(3, started.get())
    }

    @Test fun `cycle budget is a bounded stage of the scan interval`() {
        assertEquals(150_000L, BackgroundScanPolicy.cycleBudgetMs(5))
        assertEquals(300_000L, BackgroundScanPolicy.cycleBudgetMs(10))
        assertEquals(600_000L, BackgroundScanPolicy.cycleBudgetMs(30))   // capped at 10 min
        assertTrue(BackgroundScanPolicy.cycleBudgetMs(20) in 60_000L..600_000L)
    }

    @Test fun `process of an empty queue does no work`() = runTest {
        var calls = 0
        val results = BackgroundScanPolicy.process(emptyList<Int>(), parallelism = 4) { item ->
            calls++
            item
        }
        assertTrue(results.isEmpty())
        assertEquals(0, calls)
        assertEquals(0L, currentTime)
    }

    @Test fun `scan interval is measured from the planned scan start`() {
        assertEquals(3 * 60_000L, BackgroundScanPolicy.remainingDelayMs(1_000_000L, 1_000_000L + 2 * 60_000L, 5))
        assertEquals(0L, BackgroundScanPolicy.remainingDelayMs(1_000_000L, 1_000_000L + 6 * 60_000L, 5))
        assertEquals(5 * 60_000L, BackgroundScanPolicy.remainingDelayMs(0L, 2 * 60_000L, 5))
        assertEquals(10 * 60_000L, BackgroundScanPolicy.remainingDelayMs(0L, 0L, 11)) // invalid -> default 10
        assertEquals(20 * 60_000L, BackgroundScanPolicy.remainingDelayMs(-1L, 123L, 20))
    }

    @Test fun `parallelism follows the existing dynamic probe concurrency policy`() {
        assertEquals(2, BackgroundScanPolicy.parallelism(configuredParallelism = 4, memoryClassMb = 96))
        assertEquals(3, BackgroundScanPolicy.parallelism(configuredParallelism = 3, memoryClassMb = 256))
        assertEquals(4, BackgroundScanPolicy.parallelism(configuredParallelism = 99, memoryClassMb = 256))
        assertEquals(1, BackgroundScanPolicy.parallelism(configuredParallelism = 0, memoryClassMb = 256))
    }

    @Test fun `planned scan yields only to a foreground Auto search`() {
        assertTrue(BackgroundScanPolicy.yieldsToForegroundSearch(AppPathHealth.SEARCHING(2, 50)))
        assertFalse(BackgroundScanPolicy.yieldsToForegroundSearch(AppPathHealth.EXHAUSTED(123L)))
        assertFalse(BackgroundScanPolicy.yieldsToForegroundSearch(AppPathHealth.OK))
        assertFalse(BackgroundScanPolicy.yieldsToForegroundSearch(AppPathHealth.NO_INTERNET))
        assertFalse(BackgroundScanPolicy.yieldsToForegroundSearch(null))
    }

    @Test fun `scan gate allows only one probing phase at a time`() {
        val gate = BackgroundScanPolicy.ScanGate()
        assertTrue(gate.tryStart())
        assertTrue(gate.isRunning)
        assertFalse(gate.tryStart())
        gate.finish()
        assertFalse(gate.isRunning)
        assertTrue(gate.tryStart())
        gate.finish()
    }
}
