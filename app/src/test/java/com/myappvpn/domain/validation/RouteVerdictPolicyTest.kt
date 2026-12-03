package com.myappvpn.domain.validation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteVerdictPolicyTest {

    private fun ok(name: String, bytes: Long = 65_536) = EndpointOutcome(
        name = name, dnsOk = true, connectMs = 40, tlsMs = 60, ttfbMs = 30,
        downloadMs = 200, httpStatus = 200, bytesDownloaded = bytes, requiredBytes = 65_536,
    )

    private fun failed(name: String, error: String) = EndpointOutcome(
        name = name, dnsOk = true, requiredBytes = 65_536, error = error,
    )

    private fun stalled(name: String, bytes: Long = 12_000) = EndpointOutcome(
        name = name, dnsOk = true, connectMs = 40, tlsMs = 60, ttfbMs = 25,
        downloadMs = 5_000, httpStatus = 200, bytesDownloaded = bytes,
        requiredBytes = 65_536, error = "stalled",
    )

    private fun decide(
        endpoints: List<EndpointOutcome>,
        dnsFailed: Boolean = false,
        dnsUnsupported: Boolean = false,
        knownIpHttpsOk: Boolean = false,
        harnessError: Boolean = false,
    ) = RouteVerdictPolicy.decide(dnsFailed, dnsUnsupported, knownIpHttpsOk, endpoints, harnessError)

    @Test
    fun twoIndependentEndpointsTransferringData_isFullyWorking() {
        val d = decide(listOf(ok("cloudflare"), ok("cachefly"), failed("ovh", "timeout")))
        assertEquals(RouteVerdict.FULLY_WORKING, d.verdict)
        assertEquals(AppPathResult.OK, d.legacy)
    }

    @Test
    fun headersWithoutBody_isPartialStall_neverFullyWorking() {
        // Scenario A/G: endpoints answer (TLS + HTTP 200) but bodies freeze after a few KB —
        // the classic "Telegram works, sites don't load" route.
        val d = decide(listOf(stalled("cloudflare"), stalled("cachefly"), stalled("ovh")))
        assertEquals(RouteVerdict.PARTIALLY_WORKING, d.verdict)
        assertEquals("data_stalled", d.category)
        // Legacy result is a failure so failover acts; the verdict keeps the precise cause.
        assertEquals(AppPathResult.TCP_FAIL, d.legacy)
    }

    @Test
    fun oneEndpointDown_otherWorks_isPartial_notNoInternet() {
        val d = decide(listOf(failed("cloudflare", "timeout"), ok("cachefly")))
        assertEquals(RouteVerdict.PARTIALLY_WORKING, d.verdict)
        assertEquals(AppPathResult.PARTIAL, d.legacy)
    }

    @Test
    fun oneSuccessfulDomainDoesNotProveFullRoute_whenOthersFail() {
        // Scenario S: exactly one full transfer, everything else dead → NOT fully working.
        val d = decide(listOf(ok("cloudflare"), failed("cachefly", "tls"), failed("ovh", "connect_failed")))
        assertFalse(d.verdict == RouteVerdict.FULLY_WORKING)
        assertEquals(RouteVerdict.PARTIALLY_WORKING, d.verdict)
    }

    @Test
    fun httpErrorStatusOnOneEndpoint_doesNotKillRoute() {
        // 503 from one provider is an endpoint failure, not "no internet" (req: 4xx/5xx).
        val d = decide(
            listOf(
                EndpointOutcome(name = "cloudflare", dnsOk = true, httpStatus = 503, requiredBytes = 65_536, error = "http_503"),
                ok("cachefly"), ok("ovh"),
            ),
        )
        assertEquals(RouteVerdict.FULLY_WORKING, d.verdict)
    }

    @Test
    fun allEndpointsFail_isNoInternet() {
        val d = decide(listOf(failed("cloudflare", "timeout"), failed("cachefly", "tls"), failed("ovh", "connect_failed")))
        assertEquals(RouteVerdict.NO_INTERNET, d.verdict)
        assertEquals(AppPathResult.TCP_FAIL, d.legacy)
    }

    @Test
    fun dnsDead_butFixedIpHttpsWorks_isDnsDegraded_notFullyWorking() {
        val d = decide(emptyList(), dnsFailed = true, knownIpHttpsOk = true)
        assertEquals(RouteVerdict.DNS_DEGRADED, d.verdict)
        assertEquals(AppPathResult.DNS_DEGRADED, d.legacy)
    }

    @Test
    fun dnsDead_andFixedIpFails_isNoInternet_dnsCategory() {
        val d = decide(emptyList(), dnsFailed = true, knownIpHttpsOk = false)
        assertEquals(RouteVerdict.NO_INTERNET, d.verdict)
        assertEquals(AppPathResult.DNS_FAIL, d.legacy)
        assertEquals("dns_failed", d.category)
    }

    @Test
    fun resolvedEndpointsFail_butFixedIpWorks_isPartial_notFull() {
        val d = decide(
            listOf(failed("cloudflare", "connect_failed"), failed("cachefly", "connect_failed")),
            knownIpHttpsOk = true,
        )
        assertEquals(RouteVerdict.PARTIALLY_WORKING, d.verdict)
        assertEquals(AppPathResult.PARTIAL, d.legacy)
        assertEquals("fixed_ip_only", d.category)
    }

    @Test
    fun harnessError_isNeverAServerVerdict() {
        val d = decide(emptyList(), harnessError = true)
        assertEquals(RouteVerdict.TEST_HARNESS_ERROR, d.verdict)
        assertEquals(AppPathResult.UNSUPPORTED, d.legacy)
    }

    @Test
    fun checkUnavailable_isInconclusive() {
        val d = decide(emptyList(), dnsUnsupported = true)
        assertEquals(RouteVerdict.INCONCLUSIVE, d.verdict)
        assertEquals(AppPathResult.UNSUPPORTED, d.legacy)
    }

    @Test
    fun endpointOutcome_dataOkRequiresRealBytes() {
        assertTrue(ok("a").dataOk)
        assertFalse(ok("a", bytes = 65_535).dataOk)
        assertTrue(stalled("a").headersOnly)
        assertFalse(ok("a").headersOnly)
        assertEquals(2_621, ok("a").throughputKbps)   // 65536*8/200ms ≈ 2621 kbit/s
    }
}
