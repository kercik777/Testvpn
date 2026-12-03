package com.myappvpn.domain.validation

/**
 * Full route verification taxonomy (see [AppPathProbe.verifyRoute]).
 *
 * A route is only [FULLY_WORKING] when the apps' own path — DNS through the TUN resolver
 * (including an uncached-name check) plus real data transfer — passes on at least two
 * independent providers. A single successful TLS handshake, an HTTP status line, or one
 * working endpoint is never enough.
 */
enum class RouteVerdict {
    /** DNS (fresh) works and ≥2 independent endpoints transferred the required body bytes. */
    FULLY_WORKING,

    /** DNS through the app path fails, but DNS-independent HTTPS by fixed IP works. */
    DNS_DEGRADED,

    /**
     * Some real data flows, but the route is not fully proven: either exactly one independent
     * endpoint transferred the required bytes, or endpoints answer HTTP but their bodies stall.
     */
    PARTIALLY_WORKING,

    /** No independent endpoint could transfer data (and DNS-independent HTTPS failed too). */
    NO_INTERNET,

    /** The check could not run conclusively (e.g. SOCKS/UDP ASSOCIATE unavailable). */
    INCONCLUSIVE,

    /** Our own test harness failed; this says nothing about the server. Never a server verdict. */
    TEST_HARNESS_ERROR,
}

/** Outcome of one independent data endpoint check (all times in ms, -1 = not reached). */
data class EndpointOutcome(
    /** Safe provider label (no host/IP details beyond the well-known endpoint name). */
    val name: String,
    val dnsOk: Boolean = false,
    val connectMs: Int = -1,
    val tlsMs: Int = -1,
    val ttfbMs: Int = -1,
    val downloadMs: Int = -1,
    val httpStatus: Int? = null,
    val bytesDownloaded: Long = 0,
    val requiredBytes: Long = 0,
    /** Short whitelisted failure code ("timeout", "tls", "http_503", "stalled", …), null on success. */
    val error: String? = null,
) {
    /** The endpoint actually moved the required amount of real body data. */
    val dataOk: Boolean get() = bytesDownloaded >= requiredBytes && requiredBytes > 0

    /** TLS + an HTTP response arrived, but the body did not complete (freeze/stall/short body). */
    val headersOnly: Boolean get() = httpStatus != null && !dataOk

    /** Throughput of the body transfer, kbit/s; 0 when not measurable. */
    val throughputKbps: Int
        get() = if (downloadMs > 0 && bytesDownloaded > 0) {
            (bytesDownloaded * 8 / downloadMs).toInt()
        } else 0
}

/** Verdict + the legacy [AppPathResult] the existing health machinery consumes + a safe category. */
data class RouteDecision(
    val verdict: RouteVerdict,
    val legacy: AppPathResult,
    /** Short whitelisted category: "ok", "single_endpoint", "data_stalled", "dns_failed", … */
    val category: String,
)

/**
 * Pure verdict rules for the full route check (unit-tested, no I/O).
 *
 * Principles:
 *  - [RouteVerdict.NO_INTERNET] requires every independent endpoint to fail — one dead
 *    endpoint/CDN never condemns the route;
 *  - an HTTP error status (403/404/5xx) is an endpoint failure, not a route failure, as long
 *    as another endpoint transfers data;
 *  - headers without a completed body ("data_stalled") are [RouteVerdict.PARTIALLY_WORKING]
 *    at verdict level, but map to the legacy failure result: apps cannot load data that way,
 *    so failover must act, while diagnostics keep the precise cause;
 *  - exactly one fully transferring endpoint is [RouteVerdict.PARTIALLY_WORKING] (legacy
 *    PARTIAL): data flows, but the route is not proven redundant/full;
 *  - harness problems are never a server verdict.
 */
object RouteVerdictPolicy {

    /** Independent data endpoints that must transfer data for a FULLY_WORKING verdict. */
    const val REQUIRED_DATA_ENDPOINTS = 2

    fun decide(
        dnsFailed: Boolean,
        dnsUnsupported: Boolean,
        knownIpHttpsOk: Boolean,
        endpoints: List<EndpointOutcome>,
        harnessError: Boolean = false,
    ): RouteDecision {
        if (harnessError) {
            return RouteDecision(RouteVerdict.TEST_HARNESS_ERROR, AppPathResult.UNSUPPORTED, "harness_error")
        }
        if (dnsUnsupported) {
            return RouteDecision(RouteVerdict.INCONCLUSIVE, AppPathResult.UNSUPPORTED, "check_unavailable")
        }
        if (dnsFailed) {
            return if (knownIpHttpsOk) {
                RouteDecision(RouteVerdict.DNS_DEGRADED, AppPathResult.DNS_DEGRADED, "dns_failed_https_ok")
            } else {
                RouteDecision(RouteVerdict.NO_INTERNET, AppPathResult.DNS_FAIL, "dns_failed")
            }
        }
        val passed = endpoints.count { it.dataOk }
        return when {
            passed >= REQUIRED_DATA_ENDPOINTS ->
                RouteDecision(RouteVerdict.FULLY_WORKING, AppPathResult.OK, "ok")
            passed == 1 ->
                RouteDecision(RouteVerdict.PARTIALLY_WORKING, AppPathResult.PARTIAL, "single_endpoint")
            endpoints.any { it.headersOnly } ->
                RouteDecision(RouteVerdict.PARTIALLY_WORKING, AppPathResult.TCP_FAIL, "data_stalled")
            knownIpHttpsOk ->
                // DNS resolved, but no resolved-name endpoint transferred data while a
                // fixed-IP HTTPS check through the same exit works: the exit is alive, the
                // resolved-address path is not proven — partial, never full.
                RouteDecision(RouteVerdict.PARTIALLY_WORKING, AppPathResult.PARTIAL, "fixed_ip_only")
            else ->
                RouteDecision(
                    RouteVerdict.NO_INTERNET, AppPathResult.TCP_FAIL,
                    endpoints.firstOrNull { it.error != null }?.error ?: "all_endpoints_failed",
                )
        }
    }
}
