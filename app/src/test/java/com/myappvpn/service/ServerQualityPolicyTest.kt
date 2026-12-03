package com.myappvpn.service

import com.myappvpn.domain.validation.MicroTestResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerQualityPolicyTest {

    private fun verified(id: String, latency: Int, firstData: Int, throughput: Int = 2_000) =
        MicroTestResult(id, true, latency, firstDataMs = firstData, downloadedBytes = 65_536, throughputKbps = throughput)

    @Test
    fun dataVerifiedBeatsLowerLatencyUnverified() {
        // A 20 ms server that never transferred data must not outrank a proven one.
        val pingOnly = MicroTestResult("fast-ping", true, 20)
        val proven = verified("proven", 180, 120)
        assertEquals("proven", ServerQualityPolicy.best(listOf(pingOnly, proven))?.serverId)
        assertEquals(listOf("proven", "fast-ping"), ServerQualityPolicy.rankIds(listOf(pingOnly, proven)))
    }

    @Test
    fun bestIsNullWhenNothingTransferredData() {
        assertNull(ServerQualityPolicy.best(listOf(MicroTestResult("a", true, 30))))
        assertNull(ServerQualityPolicy.best(listOf(MicroTestResult("a", false, errorReason = "timeout"))))
    }

    @Test
    fun firstDataMatters_notJustPing() {
        // Same 204 latency, but one server crawls before the first body byte.
        val snappy = verified("snappy", 100, 40)
        val crawly = verified("crawly", 100, 900)
        assertEquals("snappy", ServerQualityPolicy.best(listOf(crawly, snappy))?.serverId)
    }

    @Test
    fun throughputBreaksNearTies() {
        val a = verified("a", 100, 100, throughput = 500)
        val b = verified("b", 100, 100, throughput = 5_000)
        assertEquals("b", ServerQualityPolicy.best(listOf(a, b))?.serverId)
    }
}
