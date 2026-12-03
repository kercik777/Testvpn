package com.myappvpn.domain.validation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MicroTestResultTest {
    @Test fun `harness failures are not server verdicts`() {
        listOf("no_free_port", "parse_failed", "not_started", "xray_crashed", "start_failed: io")
            .forEach { reason ->
                assertFalse(reason, MicroTestResult("s", false, errorReason = reason).isServerVerdict)
            }
        assertFalse(MicroTestResult("s", false, errorReason = null).isServerVerdict)
        assertFalse(MicroTestResult("s", false, errorReason = " ").isServerVerdict)
        assertFalse(MicroTestResult("s", false, errorReason = "probe_io_error").isServerVerdict)
        assertFalse(
            MicroTestResult("s", false, errorReason = "java.net.ConnectException: host:443").isServerVerdict,
        )
    }

    @Test fun `safe failure codes never include exception details`() {
        assertEquals(
            "probe_failed",
            MicroTestResult("s", false, errorReason = "java.net.ConnectException: secret-host:443").safeFailureCode,
        )
        assertEquals(
            "download_stalled_at_18kb",
            MicroTestResult("s", false, errorReason = "download_stalled_at_18KB").safeFailureCode,
        )
        assertEquals(
            "download_http_error",
            MicroTestResult("s", false, errorReason = "download_http_403").safeFailureCode,
        )
    }

    @Test fun `dataVerified requires the real body transfer, not just a 204`() {
        // Manual Ping Test and Auto share this evidence bar (scenarios A/B).
        assertTrue(MicroTestResult("s", true, 80, downloadedBytes = 65_536).dataVerified)
        assertFalse(MicroTestResult("s", true, 80).dataVerified)                      // 204 only
        assertFalse(MicroTestResult("s", true, 80, downloadedBytes = 65_535).dataVerified)
        assertFalse(MicroTestResult("s", false, 80, downloadedBytes = 65_536).dataVerified)
    }

    @Test fun `candidate path failures and successes are server verdicts`() {
        listOf(
            "timeout", "dns_failed", "connect_failed", "tls_failed", "http_503",
            "download_stalled_at_18KB", "download_failed",
        )
            .forEach { reason ->
                assertTrue(reason, MicroTestResult("s", false, errorReason = reason).isServerVerdict)
            }
        assertFalse(MicroTestResult("s", false, errorReason = "download_http_403").isServerVerdict)
        assertFalse(MicroTestResult("s", false, errorReason = "probe_endpoint_http_503").isServerVerdict)
        assertEquals(
            "probe_endpoint_http_error",
            MicroTestResult("s", false, errorReason = "probe_endpoint_http_503").safeFailureCode,
        )
        assertTrue(MicroTestResult("s", true, latencyMs = 80).isServerVerdict)
    }
}
