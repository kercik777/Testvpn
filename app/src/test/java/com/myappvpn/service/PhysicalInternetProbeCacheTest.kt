package com.myappvpn.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhysicalInternetProbeCacheTest {

    private val online = PhysicalInternetReport(PhysicalInternetState.FULL, "wifi", 2, 2)
    private val limited = PhysicalInternetReport(PhysicalInternetState.LIMITED, "wifi", 1, 2)
    private val offline = PhysicalInternetReport(PhysicalInternetState.OFFLINE, "wifi", 0, 2)

    private fun cache() = PhysicalInternetProbeCache(
        positiveTtlMs = 1_000L,
        negativeTtlMs = 200L,
        clockMs = { 0L },
    )

    @Test fun `repeated checks inside the TTL reuse one verdict`() {
        val cache = cache()
        cache.put("wifi-a", online, nowMs = 10_000L)
        assertEquals(online, cache.get("wifi-a", nowMs = 10_000L))
        assertEquals(online, cache.get("wifi-a", nowMs = 10_999L))
    }

    @Test fun `positive verdict expires at the TTL`() {
        val cache = cache()
        cache.put("wifi-a", online, nowMs = 10_000L)
        assertNull(cache.get("wifi-a", nowMs = 11_000L))
        assertNull(cache.get("wifi-a", nowMs = 12_000L))
    }

    @Test fun `limited connectivity counts as a positive cached verdict`() {
        val cache = cache()
        cache.put("wifi-a", limited, nowMs = 0L)
        assertEquals(limited, cache.get("wifi-a", nowMs = 999L))
        assertNull(cache.get("wifi-a", nowMs = 1_000L))
    }

    @Test fun `a different network or capability state never reuses the verdict`() {
        val cache = cache()
        cache.put("wifi-a|validated", online, nowMs = 0L)
        assertNull(cache.get("cell-b|validated", nowMs = 10L))
        assertNull(cache.get("wifi-a|not-validated", nowMs = 10L))
        assertEquals(online, cache.get("wifi-a|validated", nowMs = 10L))
    }

    @Test fun `offline expires quickly and recovery replaces it`() {
        val cache = cache()
        cache.put("wifi-a", offline, nowMs = 0L)
        assertEquals(offline, cache.get("wifi-a", nowMs = 199L))
        assertNull(cache.get("wifi-a", nowMs = 200L))   // re-check: the network may be back

        cache.put("wifi-a", online, nowMs = 200L)
        assertEquals(online, cache.get("wifi-a", nowMs = 250L))
    }

    @Test fun `invalidate drops a stale positive at once`() {
        val cache = cache()
        cache.put("wifi-a", online, nowMs = 0L)
        cache.invalidate()
        assertNull(cache.get("wifi-a", nowMs = 1L))
    }

    @Test fun `a clock step backwards cannot resurrect an entry`() {
        val cache = cache()
        cache.put("wifi-a", online, nowMs = 5_000L)
        assertNull(cache.get("wifi-a", nowMs = 4_000L))
    }
}
