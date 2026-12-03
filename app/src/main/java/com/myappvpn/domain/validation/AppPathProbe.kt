package com.myappvpn.domain.validation

import java.io.BufferedReader
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.random.Random

/**
 * "App-path" health check: tests the path the phone's APPS use, not the one our own probes use.
 *
 * Apps resolve names through the TUN's resolver 172.19.0.2:53 → tun2socks → SOCKS5 UDP ASSOCIATE
 * → Xray's port-53 hijack → dns-out → the configured (DoH) resolver through the exit, and then
 * connect to the returned IP. Our older probes (HttpURLConnection over SOCKS with a DOMAIN) let the
 * exit resolve the name and never touch that DNS path — so "connected" could be shown while every
 * app was failing on DNS.
 *
 * This probe does what tun2socks does for an app:
 *  1. a DNS A query to 172.19.0.2:53 over SOCKS5 UDP ASSOCIATE on the session's SOCKS inbound;
 *  2. SOCKS5 CONNECTs to returned IPv4:443 addresses across multiple independent domains, TLS
 *     handshakes (SNI = each domain), then bounded HTTP GETs with parsed status lines. Xray's SOCKS
 *     inbound answers CONNECT before dialing, so an HTTP response—not local tunnel state—is the route verdict.
 *
 * DNS cache vs. this check: Xray's DNS runs with `serveStale` + `serveExpiredTTL` = 24 h
 * (DnsConfigInjector), so a fixed name like www.google.com keeps being answered from Xray's cache
 * long after the DoH resolver died — the check alone would never see a dead resolver. So stage 1
 * also sends a query for a name nobody asked before ([freshName]: a random label under
 * [FRESH_ZONES]) and requires an answer to it. Such a name can't be in any cache, so only the live
 * upstream can answer it. NXDOMAIN counts (it comes from the zone's authoritative servers through
 * the resolver); when its upstream fails, Xray's dns outbound sends NO response at all (rcode 0 +
 * no IPs → dropped), which we see as a timeout. The zones are big, always-up domains without a
 * wildcard, outside the "Russian sites direct" lists (DNS isn't routed by those rules anyway).
 * Only the random label is sent — nothing about the user. The fixed name still provides the IP
 * for stage 2 (a cached answer is fine there: stage 2 tests the outbound, not the resolver).
 *
 * Blocking I/O — call on Dispatchers.IO. Android-free (unit-tested); [tlsFactory] is injectable.
 * Wire helpers ([DnsWire], [Socks5], [ProbeErrors]) are shared with the developer report.
 */
class AppPathProbe(
    private val socksPort: Int,
    private val user: String,
    private val pass: String,
    private val socksHost: String = "127.0.0.1",
    private val dnsServer: String = TUN_DNS,
    private val tlsFactory: SSLSocketFactory? = null,
    /** Test hook: replaces the fixed-IP HTTPS fallback (deadlineMs → (ip, host) on success). */
    private val knownIpFallback: ((Long) -> Pair<String, String>?)? = null,
) {
    companion object {
        /** The placeholder resolver the TUN hands to apps (MyVpnService.buildTun addDnsServer). */
        const val TUN_DNS = "172.19.0.2"
        /** Both are stable, small, and reachable from RU and non-RU exits. */
        val DEFAULT_DOMAINS = listOf("ya.ru", "www.google.com")
        /** "Russian sites direct" on: neither name may match the RU → direct routing rules. */
        val NON_RU_DOMAINS = listOf("www.google.com", "www.cloudflare.com")
        /**
         * Parents of the uncached [freshName] queries (alternated per retransmit). Both answer
         * NXDOMAIN for unknown labels (no wildcard; checked 2026-11) and are not in RU lists.
         */
        val FRESH_ZONES = listOf("google.com", "microsoft.com")
        const val DEFAULT_DNS_BUDGET_MS = 4_000
        const val DEFAULT_TCP_BUDGET_MS = 3_500
        /** Body bytes each data endpoint must actually transfer (past the ~16-20 KB DPI freeze). */
        const val MIN_DATA_BYTES = 65_536L
        /** Overall budget of the data-transfer stage of [verifyRoute]. */
        const val DEFAULT_DATA_BUDGET_MS = 10_000
        /** Per-endpoint cap inside the data stage. */
        const val PER_ENDPOINT_BUDGET_MS = 6_000
        /** Extra budget for the fixed-IP HTTPS fallback after the resolved addresses failed. */
        const val KNOWN_IP_FALLBACK_BUDGET_MS = 2_000L
        private const val CONTROL_TIMEOUT_MS = 1_500
        private const val DNS_RETRANSMIT_MS = 1_200
        private const val LABEL_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"

        /** "c-<12 random [a-z0-9]>.<zone>": never queried before, so never in a DNS cache. */
        fun freshName(zone: String = FRESH_ZONES.first(), random: Random = Random.Default): String =
            "c-" + (1..12).map { LABEL_CHARS[random.nextInt(LABEL_CHARS.length)] }.joinToString("") + "." + zone

        /** Independent data endpoints of the transfer stage (see [verifyRoute]). */
        private val DATA_ENDPOINTS = listOf(
            DataEndpoint("cloudflare", "speed.cloudflare.com", "/__down?bytes=131072"),
            DataEndpoint("cachefly", "cachefly.cachefly.net", "/100kb.test"),
            DataEndpoint("ovh", "proof.ovh.net", "/files/1Mb.dat"),
        )
    }

    /**
     * Full route check (legacy entry point; see [verifyRoute]). OK now means FULLY_WORKING:
     * fresh app-path DNS plus real ≥[MIN_DATA_BYTES] body transfers on at least
     * [RouteVerdictPolicy.REQUIRED_DATA_ENDPOINTS] independent providers — never a lone TLS
     * handshake or HTTP status line.
     */
    fun run(
        domains: List<String> = DEFAULT_DOMAINS,
        dnsBudgetMs: Int = DEFAULT_DNS_BUDGET_MS,
        tcpBudgetMs: Int = DEFAULT_TCP_BUDGET_MS,
        freshCheck: Boolean = true,
    ): AppPathReport = verifyRoute(domains, dnsBudgetMs, tcpBudgetMs, freshCheck = freshCheck)

    /**
     * Full route verification. Stages:
     *  1. DNS through the apps' path (172.19.0.2:53 via UDP ASSOCIATE), including the
     *     uncached-name check when [freshCheck] — a cached answer alone never proves DNS works;
     *  2. real data transfer: independent providers (Cloudflare / CacheFly / OVH), each resolved
     *     through the same app-path DNS, SOCKS CONNECT to the resolved IP, TLS with the real
     *     SNI, then a body download of at least [MIN_DATA_BYTES]. Per-stage timings (connect /
     *     TLS / TTFB / download), bytes and throughput are recorded per endpoint;
     *  3. the pure [RouteVerdictPolicy] turns stage outcomes into a [RouteVerdict]: one dead
     *     endpoint never yields NO_INTERNET, headers-without-body is a data stall, and
     *     DNS-dead-but-fixed-IP-HTTPS-alive stays DNS_DEGRADED (never a full OK).
     *
     * Never throws (except for thread interruption surfacing as an IOException → UNSUPPORTED).
     */
    fun verifyRoute(
        domains: List<String> = DEFAULT_DOMAINS,
        dnsBudgetMs: Int = DEFAULT_DNS_BUDGET_MS,
        tcpBudgetMs: Int = DEFAULT_TCP_BUDGET_MS,
        dataBudgetMs: Int = DEFAULT_DATA_BUDGET_MS,
        freshCheck: Boolean = true,
    ): AppPathReport {
        val t0 = System.currentTimeMillis()
        try {
            val dns = resolve(domains, dnsBudgetMs, freshCheck)
            val dnsMs = (System.currentTimeMillis() - t0).toInt()
            when (dns) {
                is DnsStage.Unsupported -> return AppPathReport(
                    AppPathResult.UNSUPPORTED, dns.why, dnsMs, 0, null,
                    verdict = RouteVerdict.INCONCLUSIVE, failureCategory = "check_unavailable",
                )
                is DnsStage.Failed -> {
                    // DNS failure alone does not prove that the outbound has no internet. Try a
                    // tiny allowlisted set of fixed-IP HTTPS hosts with correct TLS SNI/Host;
                    // success reports a DNS-specific degraded state, never a full healthy path.
                    val tcpStart = System.currentTimeMillis()
                    val directHttp = knownIpHttp(tcpStart + tcpBudgetMs)
                    val tcpMs = (System.currentTimeMillis() - tcpStart).toInt()
                    val decision = RouteVerdictPolicy.decide(
                        dnsFailed = true, dnsUnsupported = false,
                        knownIpHttpsOk = directHttp != null, endpoints = emptyList(),
                    )
                    return AppPathReport(
                        decision.legacy,
                        if (directHttp != null) {
                            "DNS failed (${dns.why}); HTTP works via ${directHttp.second}"
                        } else dns.why,
                        dnsMs, tcpMs, directHttp?.first,
                        verdict = decision.verdict, failureCategory = decision.category,
                    )
                }
                is DnsStage.Resolved -> Unit
            }
            val ok = dns as DnsStage.Resolved
            val t1 = System.currentTimeMillis()
            val dataDeadline = t1 + dataBudgetMs
            val outcomes = ArrayList<CheckedEndpoint>(DATA_ENDPOINTS.size)
            var lastIp: String? = ok.ips.firstOrNull()
            for (endpoint in DATA_ENDPOINTS) {
                if (System.currentTimeMillis() >= dataDeadline) break
                if (outcomes.count { it.outcome.dataOk } >= RouteVerdictPolicy.REQUIRED_DATA_ENDPOINTS) break
                val outcome = checkDataEndpoint(endpoint, dataDeadline)
                outcomes += outcome
                if (outcome.ip != null) lastIp = outcome.ip
            }
            // Every resolved-name data endpoint failed: a fixed-IP HTTPS success still proves
            // the exit itself carries traffic (one exit-blocked resolved address, e.g.
            // 77.88.8.8, must not be called "no internet") — but it is only ever PARTIAL.
            var knownIp: Pair<String, String>? = null
            if (outcomes.none { it.outcome.dataOk }) {
                val fallbackDeadline = System.currentTimeMillis() +
                    minOf(tcpBudgetMs.toLong(), KNOWN_IP_FALLBACK_BUDGET_MS)
                knownIp = knownIpHttp(fallbackDeadline)
            }
            val decision = RouteVerdictPolicy.decide(
                dnsFailed = false, dnsUnsupported = false,
                knownIpHttpsOk = knownIp != null, endpoints = outcomes.map { it.outcome },
            )
            val passed = outcomes.filter { it.outcome.dataOk }
            val detail = buildString {
                append(outcomes.joinToString("; ") { it.summary })
                if (knownIp != null) {
                    append("; independent HTTPS works via ${knownIp.second} (${knownIp.first})")
                }
                if (isEmpty()) append("${ok.domain} → $lastIp: no endpoint checked")
            }
            return AppPathReport(
                decision.legacy, detail, dnsMs, (System.currentTimeMillis() - t1).toInt(),
                passed.firstOrNull()?.ip ?: knownIp?.first ?: lastIp,
                verdict = decision.verdict,
                connectMs = passed.firstOrNull()?.outcome?.connectMs ?: -1,
                tlsMs = passed.firstOrNull()?.outcome?.tlsMs ?: -1,
                ttfbMs = passed.minOfOrNull { it.outcome.ttfbMs }?.takeIf { passed.isNotEmpty() } ?: -1,
                bytesDownloaded = passed.sumOf { it.outcome.bytesDownloaded },
                throughputKbps = passed.maxOfOrNull { it.outcome.throughputKbps } ?: 0,
                endpointsPassed = passed.size,
                endpointsTried = outcomes.size,
                failureCategory = decision.category,
            )
        } catch (e: Exception) {
            // Our own harness blew up (interruption surfaces as IOException from the DNS stage in
            // older paths): inconclusive, never a verdict about the server.
            return AppPathReport(
                AppPathResult.UNSUPPORTED, "harness: ${ProbeErrors.reason(e)}",
                (System.currentTimeMillis() - t0).toInt(), 0, null,
                verdict = RouteVerdict.TEST_HARNESS_ERROR, failureCategory = "harness_error",
            )
        }
    }

    private data class CheckedEndpoint(val outcome: EndpointOutcome, val ip: String?) {
        val summary: String
            get() = if (outcome.dataOk) {
                "${outcome.name}: ok ${outcome.bytesDownloaded}B ${outcome.downloadMs}ms"
            } else {
                "${outcome.name}: ${outcome.error ?: "failed"}"
            }
    }

    /** Resolves one data endpoint through the app-path DNS and transfers its body. */
    private fun checkDataEndpoint(endpoint: DataEndpoint, deadlineMs: Long): CheckedEndpoint {
        val left = (deadlineMs - System.currentTimeMillis()).toInt()
        if (left < 300) return CheckedEndpoint(EndpointOutcome(endpoint.name, requiredBytes = MIN_DATA_BYTES, error = "timeout"), null)
        val dnsBudget = minOf(left, 1_500)
        val resolved = when (val st = resolve(listOf(endpoint.host), dnsBudget, freshCheck = false)) {
            is DnsStage.Resolved -> st.ips.firstOrNull()
            is DnsStage.Failed -> return CheckedEndpoint(
                EndpointOutcome(endpoint.name, requiredBytes = MIN_DATA_BYTES, error = "dns_failed"), null)
            is DnsStage.Unsupported -> return CheckedEndpoint(
                EndpointOutcome(endpoint.name, requiredBytes = MIN_DATA_BYTES, error = "check_unavailable"), null)
        } ?: return CheckedEndpoint(EndpointOutcome(endpoint.name, requiredBytes = MIN_DATA_BYTES, error = "dns_failed"), null)
        val fetchLeft = (deadlineMs - System.currentTimeMillis()).toInt().coerceAtLeast(1)
        return fetchData(resolved, endpoint, minOf(fetchLeft, PER_ENDPOINT_BUDGET_MS))
    }

    /**
     * SOCKS CONNECT to [ip]:443 + TLS (SNI [DataEndpoint.host]) + GET + body transfer of at
     * least [MIN_DATA_BYTES]. Measures connect / TLS / TTFB / download separately. An HTTP
     * error status fails this endpoint only — never the whole route by itself.
     */
    private fun fetchData(ip: String, endpoint: DataEndpoint, budgetMs: Int): CheckedEndpoint {
        fun outcome(
            connectMs: Int = -1, tlsMs: Int = -1, ttfbMs: Int = -1, downloadMs: Int = -1,
            status: Int? = null, bytes: Long = 0, error: String? = null,
        ) = CheckedEndpoint(
            EndpointOutcome(
                name = endpoint.name, dnsOk = true, connectMs = connectMs, tlsMs = tlsMs,
                ttfbMs = ttfbMs, downloadMs = downloadMs, httpStatus = status,
                bytesDownloaded = bytes, requiredBytes = MIN_DATA_BYTES, error = error,
            ), ip)
        val raw = Socket()
        try {
            val deadline = System.currentTimeMillis() + budgetMs
            fun leftMs(): Int = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
            val connectStart = System.currentTimeMillis()
            raw.connect(InetSocketAddress(socksHost, socksPort), minOf(CONTROL_TIMEOUT_MS, budgetMs))
            raw.soTimeout = leftMs()
            val inp = DataInputStream(raw.getInputStream())
            val out = raw.getOutputStream()
            Socks5.greet(inp, out, user, pass)
            out.write(Socks5.connectRequest(InetAddress.getByName(ip).address, 443))
            out.flush()
            val rep = Socks5.readReply(inp)
            if (rep.rep != 0) return outcome(error = "connect_failed")
            val connectMs = (System.currentTimeMillis() - connectStart).toInt()
            val factory = tlsFactory ?: (SSLSocketFactory.getDefault() as SSLSocketFactory)
            val tlsStart = System.currentTimeMillis()
            val tls = factory.createSocket(raw, endpoint.host, 443, true) as SSLSocket
            tls.soTimeout = leftMs()
            tls.use { socket ->
                socket.startHandshake()
                val tlsMs = (System.currentTimeMillis() - tlsStart).toInt()
                val requestStart = System.currentTimeMillis()
                val writer = OutputStreamWriter(socket.outputStream, StandardCharsets.US_ASCII)
                writer.write("GET ${endpoint.path} HTTP/1.1\r\nHost: ${endpoint.host}\r\n" +
                    "User-Agent: Mozilla/5.0\r\nAccept: */*\r\nConnection: close\r\n\r\n")
                writer.flush()
                val input = socket.inputStream
                // Headers: status line + fields, bounded, read byte-wise (headers are small).
                val headerBytes = readHeaders(input, deadline)
                    ?: return outcome(connectMs, tlsMs, error = "timeout")
                val statusLine = headerBytes.substringBefore("\r\n")
                val status = AppPathHttpPolicy.parseStatus(statusLine)
                    ?: return outcome(connectMs, tlsMs, error = "http_invalid_status")
                if (status !in 200..299) return outcome(connectMs, tlsMs, status = status, error = "http_$status")
                // Body: real bytes until MIN_DATA_BYTES, EOF, or the deadline. A read
                // timeout mid-body is a stall with partial bytes, not a fresh failure.
                var total = 0L
                var ttfbMs = -1
                val buf = ByteArray(8192)
                try {
                    while (total < MIN_DATA_BYTES) {
                        if (System.currentTimeMillis() >= deadline) break
                        socket.soTimeout = leftMs()
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n > 0) {
                            if (ttfbMs < 0) ttfbMs = (System.currentTimeMillis() - requestStart).toInt()
                            total += n
                        }
                    }
                } catch (_: Exception) { /* stalled mid-body: keep the partial byte count */ }
                val downloadMs = (System.currentTimeMillis() - requestStart).toInt()
                return if (total >= MIN_DATA_BYTES) {
                    outcome(connectMs, tlsMs, ttfbMs, downloadMs, status, total)
                } else {
                    outcome(connectMs, tlsMs, ttfbMs, downloadMs, status, total,
                        error = if (total > 0) "stalled" else "no_body")
                }
            }
            @Suppress("UNREACHABLE_CODE") return outcome(error = "no_body")
        } catch (e: Exception) {
            return outcome(error = ProbeErrors.reason(e))
        } finally {
            runCatching { raw.close() }
        }
    }

    /** Reads until the end of the HTTP headers; null on timeout/EOF first. Bounded at 16 KB. */
    private fun readHeaders(input: java.io.InputStream, deadlineMs: Long): String? {
        val out = java.io.ByteArrayOutputStream(1024)
        var matched = 0   // progress through "\r\n\r\n"
        val terminator = byteArrayOf(13, 10, 13, 10)
        while (out.size() < 16_384) {
            if (System.currentTimeMillis() >= deadlineMs) return null
            val b = input.read()
            if (b < 0) return null
            out.write(b)
            matched = when {
                b.toByte() == terminator[matched] -> matched + 1
                b.toByte() == terminator[0] -> 1
                else -> 0
            }
            if (matched == terminator.size) return String(out.toByteArray(), StandardCharsets.ISO_8859_1)
        }
        return null
    }

    /** Fixed-IP HTTPS fallback (see [httpByKnownIp]); [knownIpFallback] overrides it in tests. */
    private fun knownIpHttp(deadlineMs: Long): Pair<String, String>? =
        knownIpFallback?.invoke(deadlineMs) ?: httpByKnownIp(deadlineMs)

    /** One independent data-transfer endpoint (different providers, so one CDN cannot decide). */
    private data class DataEndpoint(val name: String, val host: String, val path: String)

    /**
     * DNS stage only: A queries through SOCKS5 UDP ASSOCIATE to [dnsServer]:53. Resolved = one of
     * [domains] returned a usable IPv4 (and, with [freshCheck], an uncached name got an answer).
     * [domains] may be empty with [freshCheck] ("does the live resolver answer at all?"): then
     * Resolved carries the fresh name, its A records (usually none) and its rcode.
     */
    fun resolve(
        domains: List<String> = DEFAULT_DOMAINS,
        budgetMs: Int = DEFAULT_DNS_BUDGET_MS,
        freshCheck: Boolean = false,
    ): DnsStage {
        require(domains.isNotEmpty() || freshCheck)
        val deadline = System.currentTimeMillis() + budgetMs
        val control = Socket()
        try {
            try {
                control.connect(InetSocketAddress(socksHost, socksPort), CONTROL_TIMEOUT_MS)
                control.soTimeout = CONTROL_TIMEOUT_MS
                val inp = DataInputStream(control.getInputStream())
                val out = control.getOutputStream()
                Socks5.greet(inp, out, user, pass)
                out.write(Socks5.udpAssociateRequest())
                out.flush()
                val relay = Socks5.readReply(inp)
                if (relay.rep != 0) return DnsStage.Unsupported("udp associate refused (rep=${relay.rep})")
                // Xray answers its own listen IP; a wildcard / v6 answer means "same host".
                val relayHost = relay.host.takeIf { it != "0.0.0.0" && !it.contains(':') } ?: socksHost
                return udpQuery(InetSocketAddress(relayHost, relay.port), domains, freshCheck, deadline)
            } catch (e: Socks5.Refused) {
                return DnsStage.Unsupported(e.message ?: "socks refused")
            } catch (e: IOException) {
                return DnsStage.Unsupported("socks: ${ProbeErrors.reason(e)}")
            }
        } finally {
            runCatching { control.close() }
        }
    }

    private fun udpQuery(relay: InetSocketAddress, domains: List<String>, fresh: Boolean, deadline: Long): DnsStage {
        val dnsAddr = Socks5.parseIpv4(dnsServer) ?: InetAddress.getByName(dnsServer).address
        val sent = HashMap<Int, String>()        // query id → domain (late answers to a resend still count)
        val freshSent = HashMap<Int, String>()   // query id → uncached name
        var resolved: DnsStage.Resolved? = null
        var freshAnswer: DnsStage.Resolved? = if (fresh) null else DnsStage.Resolved("", emptyList())
        var lastWhy = "timeout"
        var lastFreshWhy = "timeout"
        DatagramSocket().use { udp ->
            val buf = ByteArray(2048)
            var attempt = 0
            while (true) {
                if (System.currentTimeMillis() >= deadline) {
                    val r = resolved
                    return if (r != null || domains.isEmpty()) {
                        DnsStage.Failed("resolver not answering: uncached name $lastFreshWhy" +
                            (r?.let { " (${it.domain} answered from cache)" } ?: ""))
                    } else {
                        DnsStage.Failed(lastWhy)
                    }
                }
                val batch = ArrayList<Pair<Int, String>>(2)
                if (resolved == null && domains.isNotEmpty()) {
                    val domain = domains[attempt % domains.size]
                    val id = Random.nextInt(1, 0x10000)
                    sent[id] = domain
                    batch += id to domain
                }
                if (freshAnswer == null) {
                    val name = freshName(FRESH_ZONES[attempt % FRESH_ZONES.size])
                    var id: Int
                    do { id = Random.nextInt(1, 0x10000) } while (id in sent || id in freshSent)
                    freshSent[id] = name
                    batch += id to name
                }
                attempt++
                try {
                    for ((id, name) in batch) {
                        val pkt = Socks5.udpHeader(dnsAddr, 53) + DnsWire.buildQuery(id, name)
                        udp.send(DatagramPacket(pkt, pkt.size, relay))
                    }
                } catch (e: IOException) {
                    return DnsStage.Unsupported("udp send: ${ProbeErrors.reason(e)}")
                }
                val waitUntil = minOf(deadline, System.currentTimeMillis() + DNS_RETRANSMIT_MS)
                while (true) {
                    val left = (waitUntil - System.currentTimeMillis()).toInt()
                    if (left <= 0) break
                    udp.soTimeout = left
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        udp.receive(dp)
                    } catch (_: SocketTimeoutException) {
                        break
                    } catch (e: IOException) {
                        lastWhy = "udp: ${ProbeErrors.reason(e)}"
                        break
                    }
                    val off = Socks5.udpPayloadOffset(dp.data, dp.length)
                    if (off < 0) { lastWhy = "bad socks udp header"; continue }
                    val ans = DnsWire.parseResponse(dp.data, off, dp.length - off)
                    if (ans == null) { lastWhy = "malformed dns answer"; continue }
                    val freshQd = freshSent[ans.id]
                    if (freshQd != null) {
                        // NOERROR (with or without records) / NXDOMAIN = the live upstream answered.
                        if (ans.rcode == DnsWire.RCODE_NOERROR || ans.rcode == DnsWire.RCODE_NXDOMAIN) {
                            if (freshAnswer == null) freshAnswer = DnsStage.Resolved(freshQd, ans.ipv4, ans.rcode)
                        } else {
                            lastFreshWhy = ans.rcodeName
                        }
                    } else {
                        val qd = sent[ans.id] ?: continue   // not ours
                        val ips = ans.ipv4.filter { DnsWire.isUsableIpv4(it) }
                        when {
                            ans.rcode != 0 -> lastWhy = "${ans.rcodeName} for $qd"
                            ips.isEmpty() -> lastWhy = if (ans.ipv4.isEmpty()) "no A record for $qd"
                                else "unusable A for $qd: ${ans.ipv4.take(2).joinToString()}"
                            resolved == null -> resolved = DnsStage.Resolved(qd, ips)
                        }
                    }
                    val f = freshAnswer
                    if (f != null) {
                        if (domains.isEmpty()) return f
                        resolved?.let { return it }
                    }
                }
            }
        }
    }

    /** Small DNS-independent fallback used only to distinguish resolver failure from no route. */
    private fun httpByKnownIp(deadline: Long): Pair<String, String>? {
        val endpoints = listOf(
            "1.1.1.1" to "one.one.one.one",
            "8.8.8.8" to "dns.google",
            "9.9.9.9" to "dns.quad9.net",
        )
        for ((ip, host) in endpoints) {
            val left = (deadline - System.currentTimeMillis()).toInt()
            if (left < 250) break
            if (tlsVia(ip, host, left) == null) return ip to host
        }
        return null
    }

    /** SOCKS5 CONNECT to [ip]:443 + TLS + HTTP response. null = usable, else a short reason. */
    private fun tlsVia(ip: String, sni: String, budgetMs: Int): String? {
        val raw = Socket()
        try {
            val deadline = System.currentTimeMillis() + budgetMs
            raw.connect(InetSocketAddress(socksHost, socksPort), minOf(CONTROL_TIMEOUT_MS, budgetMs))
            raw.soTimeout = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
            val inp = DataInputStream(raw.getInputStream())
            val out = raw.getOutputStream()
            Socks5.greet(inp, out, user, pass)
            out.write(Socks5.connectRequest(InetAddress.getByName(ip).address, 443))
            out.flush()
            val rep = Socks5.readReply(inp)
            if (rep.rep != 0) return "socks connect: ${Socks5.replyName(rep.rep)}"
            val factory = tlsFactory ?: (SSLSocketFactory.getDefault() as SSLSocketFactory)
            val tls = factory.createSocket(raw, sni, 443, true) as SSLSocket
            tls.soTimeout = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
            tls.use { socket ->
                socket.startHandshake()
                val request = OutputStreamWriter(socket.outputStream, StandardCharsets.US_ASCII)
                request.write("GET / HTTP/1.1\r\nHost: $sni\r\nUser-Agent: Mozilla/5.0\r\n" +
                    "Accept: */*\r\nConnection: close\r\n\r\n")
                request.flush()
                val statusLine = BufferedReader(InputStreamReader(socket.inputStream, StandardCharsets.ISO_8859_1)).readLine()
                    ?: return "http_no_response"
                val status = AppPathHttpPolicy.parseStatus(statusLine) ?: return "http_invalid_status"
                if (!AppPathHttpPolicy.isUsable(status)) return "http_$status"
            }
            return null
        } catch (e: Exception) {
            return ProbeErrors.reason(e)
        } finally {
            runCatching { raw.close() }
        }
    }
}

object AppPathHttpPolicy {
    fun parseStatus(statusLine: String): Int? =
        statusLine.split(' ').getOrNull(1)?.toIntOrNull()?.takeIf { it in 100..599 }

    /** Any complete HTTP response proves the route carries app data; this probe doesn't judge site health. */
    fun isUsable(status: Int): Boolean = status in 200..599
}

enum class AppPathResult {
    /** Fully verified: fresh app-path DNS + real data transfer on ≥2 independent endpoints. */
    OK,
    /** No usable DNS answer via 172.19.0.2:53, and DNS-independent HTTPS checks also failed. */
    DNS_FAIL,
    /** App-path DNS failed, but independent HTTPS over the tunnel succeeded by fixed IP. */
    DNS_DEGRADED,
    /** DNS worked, but no endpoint transferred data (connect/TLS/HTTP/body failure). */
    TCP_FAIL,
    /**
     * Real data flows through at least one independent endpoint, but the route is not fully
     * proven (only one provider transferred, or only fixed-IP HTTPS works). Not a failure —
     * and never a full OK.
     */
    PARTIAL,
    /** The check itself couldn't run (SOCKS/UDP ASSOCIATE unavailable) — inconclusive. */
    UNSUPPORTED,
}

data class AppPathReport(
    val result: AppPathResult,
    val detail: String,
    val dnsMs: Int,
    val tcpMs: Int,
    val ip: String?,
    /** Full-verification verdict (see [RouteVerdict]); derived from [result] when not given. */
    val verdict: RouteVerdict = when (result) {
        AppPathResult.OK -> RouteVerdict.FULLY_WORKING
        AppPathResult.DNS_DEGRADED -> RouteVerdict.DNS_DEGRADED
        AppPathResult.PARTIAL -> RouteVerdict.PARTIALLY_WORKING
        AppPathResult.DNS_FAIL, AppPathResult.TCP_FAIL -> RouteVerdict.NO_INTERNET
        AppPathResult.UNSUPPORTED -> RouteVerdict.INCONCLUSIVE
    },
    /** SOCKS CONNECT stage of the first fully-passed endpoint; -1 when not measured. */
    val connectMs: Int = -1,
    /** TLS handshake stage of the first fully-passed endpoint; -1 when not measured. */
    val tlsMs: Int = -1,
    /** Time to first body byte of the fastest fully-passed endpoint; -1 when none passed. */
    val ttfbMs: Int = -1,
    /** Body bytes actually transferred by fully-passed endpoints. */
    val bytesDownloaded: Long = 0,
    /** Best body-transfer throughput among fully-passed endpoints, kbit/s. */
    val throughputKbps: Int = 0,
    val endpointsPassed: Int = 0,
    val endpointsTried: Int = 0,
    /** Whitelisted failure category ("data_stalled", "dns_failed", …); "" on full success. */
    val failureCategory: String = "",
) {
    override fun toString(): String =
        "$result/$verdict (dns ${dnsMs}ms, tcp ${tcpMs}ms, data ${bytesDownloaded}B " +
            "@${throughputKbps}kbps, endpoints $endpointsPassed/$endpointsTried): $detail"
}

sealed class DnsStage {
    /** [rcode] matters only for an uncached-name-only check (NOERROR or NXDOMAIN). */
    data class Resolved(val domain: String, val ips: List<String>, val rcode: Int = 0) : DnsStage()
    data class Failed(val why: String) : DnsStage()
    data class Unsupported(val why: String) : DnsStage()
}
