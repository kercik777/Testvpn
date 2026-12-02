package com.myappvpn.data.repository

import com.myappvpn.data.db.ServerHealthDao
import com.myappvpn.data.db.ServerHealthRow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerHealthLedgerTest {

    private val min = 60_000L

    @Test fun `cooldown schedule - 10 min doubling, 2 h cap`() {
        val c = ServerHealthLedger.Cooldown
        assertEquals(0L, c.durationMs(0))
        assertEquals(10 * min, c.durationMs(1))
        assertEquals(20 * min, c.durationMs(2))
        assertEquals(40 * min, c.durationMs(3))
        assertEquals(80 * min, c.durationMs(4))
        assertEquals(120 * min, c.durationMs(5))
        assertEquals(120 * min, c.durationMs(500))
    }

    /** In-memory DAO: exercises the real read-modify-write logic of ServerHealthDao. */
    private class FakeDao : ServerHealthDao() {
        val rows = LinkedHashMap<Pair<String, String>, ServerHealthRow>()
        override suspend fun get(netKey: String, serverId: String) = rows[netKey to serverId]
        override suspend fun forNetwork(netKey: String) = rows.values.filter { it.netKey == netKey }
        override suspend fun recentSuccesses(netKey: String, since: Long) =
            rows.values.filter { it.netKey == netKey && it.lastSuccessAt > since && it.lastSuccessAt >= it.lastFailAt }
                .sortedByDescending { it.lastSuccessAt }.map { it.serverId }
        override suspend fun upsert(row: ServerHealthRow) { rows[row.netKey to row.serverId] = row }
        override suspend fun pruneOlderThan(before: Long) {
            rows.values.removeAll {
                it.lastFailAt < before && it.lastSuccessAt < before && it.lastProbeAt < before
            }
        }
    }

    private val wifi = NetworkKey("wifi:abc")
    private val cell = NetworkKey("cell:25099")

    @Test fun `failures are per network, escalate, and success resets`() = runTest {
        val ledger = RoomServerHealthLedger(FakeDao())
        val t0 = 1_000_000_000L
        ledger.recordFailure(cell, "a", t0)
        assertTrue(ledger.isCoolingDown(cell, "a", t0 + 9 * min))
        assertFalse(ledger.isCoolingDown(cell, "a", t0 + 11 * min))
        assertFalse(ledger.isCoolingDown(wifi, "a", t0 + 1))            // other network unaffected

        ledger.recordFailure(cell, "a", t0 + 11 * min)                 // 2nd → 20 min
        assertTrue(ledger.isCoolingDown(cell, "a", t0 + 30 * min))
        assertFalse(ledger.isCoolingDown(cell, "a", t0 + 32 * min))

        ledger.recordSuccess(cell, "a", t0 + 32 * min)
        assertFalse(ledger.isCoolingDown(cell, "a", t0 + 33 * min))
        ledger.recordFailure(cell, "a", t0 + 40 * min)                 // streak restarted → 10 min
        assertTrue(ledger.isCoolingDown(cell, "a", t0 + 49 * min))
        assertFalse(ledger.isCoolingDown(cell, "a", t0 + 51 * min))
    }

    @Test fun `snapshot and recent successes`() = runTest {
        val ledger = RoomServerHealthLedger(FakeDao())
        val now = System.currentTimeMillis()
        ledger.recordSuccess(wifi, "old", now - 2 * min)
        ledger.recordSuccess(wifi, "new", now - 1 * min)
        ledger.recordSuccess(wifi, "broke", now - 3 * min)
        ledger.recordFailure(wifi, "broke", now - 1)
        assertEquals(listOf("new", "old"), ledger.recentSuccesses(wifi, 60 * min))
        val snap = ledger.snapshot(wifi, now)
        assertEquals(setOf("broke"), snap.coolingDown)
        assertEquals(setOf("broke"), snap.failedBefore)
        assertTrue(ledger.recentSuccesses(cell, 60 * min).isEmpty())
    }

    @Test fun `micro-probe metrics are network scoped, smoothed, and a later failure withdraws reserve`() = runTest {
        val dao = FakeDao()
        val ledger = RoomServerHealthLedger(dao)
        val t0 = 10_000_000L

        ledger.recordProbe(wifi, "reserve", succeeded = true, latencyMs = 100, firstDataMs = 30, atMs = t0)
        ledger.recordProbe(wifi, "reserve", succeeded = true, latencyMs = 160, firstDataMs = 60, atMs = t0 + 1)
        assertEquals(listOf("reserve"), ledger.recentProbeSuccesses(wifi, withinMs = min, nowMs = t0 + 2))
        val beforeFailure = dao.get(wifi.value, "reserve")!!
        assertEquals(115, beforeFailure.meanProbeLatencyMs)
        assertEquals(15, beforeFailure.jitterMs)
        assertEquals(2, beforeFailure.probeSuccessCount)
        assertEquals(60, beforeFailure.firstDataMs)
        assertTrue(ledger.recentProbeSuccesses(cell, withinMs = min, nowMs = t0 + 2).isEmpty())

        ledger.recordProbe(wifi, "reserve", succeeded = false, latencyMs = -1, atMs = t0 + 3)
        assertTrue(ledger.recentProbeSuccesses(wifi, withinMs = min, nowMs = t0 + 4).isEmpty())
        assertTrue(ledger.isCoolingDown(wifi, "reserve", t0 + 4))
        assertEquals(1, dao.get(wifi.value, "reserve")!!.probeFailureCount)
        assertEquals(250, dao.get(wifi.value, "reserve")!!.probeFailureRatePermille)
        ledger.recordProbe(wifi, "reserve", succeeded = true, latencyMs = 120, firstDataMs = 40, atMs = t0 + 5)
        assertEquals(0, dao.get(wifi.value, "reserve")!!.consecutiveFailures)
        assertEquals(187, dao.get(wifi.value, "reserve")!!.probeFailureRatePermille)
    }

    @Test fun `late persisted failure cannot undo a newer successful event`() = runTest {
        val dao = FakeDao()
        val ledger = RoomServerHealthLedger(dao)
        val now = 24_000_000L

        ledger.recordSuccess(wifi, "app-success", atMs = now + 2)
        ledger.recordFailure(wifi, "app-success", atMs = now + 1)
        assertEquals(0, dao.get(wifi.value, "app-success")!!.consecutiveFailures)
        assertEquals(now + 2, dao.get(wifi.value, "app-success")!!.lastSuccessAt)

        ledger.recordProbe(wifi, "probe-success", succeeded = true, latencyMs = 80, atMs = now + 4)
        ledger.recordFailure(wifi, "probe-success", atMs = now + 3)
        assertEquals(0, dao.get(wifi.value, "probe-success")!!.consecutiveFailures)
        assertTrue(ledger.recentProbeSuccesses(wifi, withinMs = min, nowMs = now + 5).contains("probe-success"))

        ledger.recordSuccess(wifi, "app-success-after-probe", atMs = now + 7)
        ledger.recordProbe(wifi, "app-success-after-probe", succeeded = false, latencyMs = -1, atMs = now + 6)
        assertEquals(0, dao.get(wifi.value, "app-success-after-probe")!!.consecutiveFailures)
        assertFalse(ledger.isCoolingDown(wifi, "app-success-after-probe", now + 8))
        assertEquals(now + 7, dao.get(wifi.value, "app-success-after-probe")!!.lastSuccessAt)
    }

    @Test fun `newer app-path failure invalidates a cached probe success until a newer probe passes`() = runTest {
        val dao = FakeDao()
        val ledger = RoomServerHealthLedger(dao)
        val now = 25_000_000L

        ledger.recordProbe(wifi, "server", succeeded = true, latencyMs = 70, atMs = now)
        assertEquals(listOf("server"), ledger.recentProbeSuccesses(wifi, withinMs = min, nowMs = now + 1))

        ledger.recordFailure(wifi, "server", atMs = now + 2)
        assertTrue(ledger.recentProbeSuccesses(wifi, withinMs = min, nowMs = now + 3).isEmpty())
        assertTrue(ledger.snapshot(wifi, now + 3).coolingDown.contains("server"))

        ledger.recordProbe(wifi, "server", succeeded = true, latencyMs = 75, atMs = now + 4)
        assertEquals(listOf("server"), ledger.recentProbeSuccesses(wifi, withinMs = min, nowMs = now + 5))
    }

    @Test fun `out of order probe completion cannot replace newer verdict or skew metrics`() = runTest {
        val dao = FakeDao()
        val ledger = RoomServerHealthLedger(dao)
        val now = 30_000_000L

        ledger.recordProbe(wifi, "server", succeeded = false, latencyMs = -1, atMs = now + 2)
        ledger.recordProbe(wifi, "server", succeeded = true, latencyMs = 50, atMs = now + 1)
        ledger.recordProbe(wifi, "server", succeeded = true, latencyMs = 50, atMs = now + 2)

        val row = dao.get(wifi.value, "server")!!
        assertFalse(row.lastProbeSucceeded)
        assertEquals(now + 2, row.lastProbeAt)
        assertEquals(0, row.probeSuccessCount)
        assertEquals(1, row.probeFailureCount)
        assertEquals(1_000, row.probeFailureRatePermille)
        assertTrue(ledger.recentProbeSuccesses(wifi, withinMs = min, nowMs = now + 3).isEmpty())
    }

    @Test fun `probe cache ranking penalizes jitter and smoothed failure rate`() = runTest {
        val dao = FakeDao()
        val ledger = RoomServerHealthLedger(dao)
        val now = 35_000_000L

        ledger.recordProbe(wifi, "jittery", true, latencyMs = 100, atMs = now)
        ledger.recordProbe(wifi, "jittery", true, latencyMs = 300, atMs = now + 1)
        ledger.recordProbe(wifi, "steady", true, latencyMs = 160, atMs = now)
        ledger.recordProbe(wifi, "steady", true, latencyMs = 160, atMs = now + 1)
        ledger.recordProbe(wifi, "fast-flaky", true, latencyMs = 100, atMs = now)
        ledger.recordProbe(wifi, "fast-flaky", false, latencyMs = -1, atMs = now + 1)
        ledger.recordProbe(wifi, "fast-flaky", true, latencyMs = 100, atMs = now + 2)
        ledger.recordProbe(wifi, "steady-slower", true, latencyMs = 150, atMs = now)

        assertEquals(
            listOf("steady-slower", "steady", "fast-flaky", "jittery"),
            ledger.recentProbeSuccesses(wifi, withinMs = min, nowMs = now + 3),
        )
        assertEquals(187, dao.get(wifi.value, "fast-flaky")!!.probeFailureRatePermille)
        assertEquals(50, dao.get(wifi.value, "jittery")!!.jitterMs)
    }

    @Test fun `recent probe cache ranks by latency and jitter before recency`() = runTest {
        val dao = FakeDao()
        val ledger = RoomServerHealthLedger(dao)
        val now = 20_000_000L
        ledger.recordProbe(wifi, "slow-new", true, latencyMs = 300, atMs = now)
        ledger.recordProbe(wifi, "fast-old", true, latencyMs = 80, atMs = now - min)
        assertEquals(
            listOf("fast-old", "slow-new"),
            ledger.recentProbeSuccesses(wifi, withinMs = 2 * min, nowMs = now),
        )
    }

    @Test fun `old rows are pruned`() = runTest {
        val dao = FakeDao()
        val ledger = RoomServerHealthLedger(dao)
        val now = 100L * 24 * 60 * min
        dao.upsert(ServerHealthRow(wifi.value, "ancient", 1, lastFailAt = now - 40L * 24 * 60 * min))
        dao.upsert(ServerHealthRow(wifi.value, "recent-probe", lastProbeAt = now - 1L * 24 * 60 * min))
        ledger.recordFailure(cell, "x", now)
        assertEquals(setOf("x", "recent-probe"), dao.rows.values.map { it.serverId }.toSet())
    }

    @Test fun `network keys never carry raw identifiers`() {
        assertEquals(NetworkKey("cell:25099"), NetworkKey.cell("25099"))
        assertNull(NetworkKey.cell(""))
        assertNull(NetworkKey.cell(null))
        val a = NetworkKey.lan("wifi", listOf("gw=192.168.1.1", "dns=192.168.1.1"))!!
        val b = NetworkKey.lan("wifi", listOf("dns=192.168.1.1", "gw=192.168.1.1"))!!
        assertEquals(a, b)
        assertFalse(a.value.contains("192"))
        assertTrue(a.value.matches(Regex("wifi:[0-9a-f]{12}")))
        assertNull(NetworkKey.lan("wifi", listOf(" ")))
    }
}
