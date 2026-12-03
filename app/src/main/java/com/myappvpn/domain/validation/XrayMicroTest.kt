package com.myappvpn.domain.validation

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import com.myappvpn.data.datastore.AppPreferences
import com.myappvpn.data.model.ServerProfile
import com.myappvpn.data.parser.VlessUriParser
import com.myappvpn.service.LocalProxyAuth
import com.myappvpn.service.ProbeConcurrencyPolicy
import com.myappvpn.util.BinaryInstaller
import com.myappvpn.util.XrayConfigBuilder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.URL
import javax.net.ssl.SSLException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

data class MicroTestResult(
    val serverId: String,
    val success: Boolean,
    val latencyMs: Int = 0,
    val errorReason: String? = null,
    /** Milliseconds from starting the body download to its first received byte; -1 when unavailable. */
    val firstDataMs: Int = -1,
    /** Body bytes actually downloaded by the data-transfer stage (0 when it never ran/passed). */
    val downloadedBytes: Long = 0,
    /** Body-transfer throughput in kbit/s; 0 when not measurable. */
    val throughputKbps: Int = 0,
) {
    /**
     * The candidate transferred a real body (≥64 KB) — the only "fully working" evidence.
     * A bare generate_204 success without the data stage never sets this.
     */
    val dataVerified: Boolean get() = success && downloadedBytes >= XrayMicroTest.PROBE_MIN_BYTES
    /**
     * The failure says something about the SERVER (or this network's path to it), not about our
     * own test harness (no port / config / Xray didn't start / cancelled).
     */
    val isServerVerdict: Boolean
        get() {
            if (success) return true
            val reason = errorReason?.substringBefore(':')?.trim()?.lowercase() ?: return false
            return reason in SERVER_FAILURES || Regex("^http_\\d{3}$").matches(reason) ||
                Regex("^download_stalled_at_\\d+kb$").matches(reason)
        }

    /** Whitelisted diagnostic label; raw exception messages may contain host/config details. */
    val safeFailureCode: String
        get() {
            val raw = errorReason?.trim()?.lowercase() ?: return "unknown"
            val code = raw.substringBefore(':').substringBefore("_http")
            return when {
                raw.startsWith("download_http_") -> "download_http_error"
                raw.startsWith("probe_endpoint_http_") -> "probe_endpoint_http_error"
                code in SERVER_FAILURES || code in HARNESS_FAILURES -> code
                Regex("^http_\\d{3}$").matches(code) -> code
                Regex("^download_stalled_at_\\d+kb$").matches(code) -> code
                else -> "probe_failed"
            }
        }

    companion object {
        private val SERVER_FAILURES = setOf(
            "timeout", "dns_failed", "connect_failed", "tls_failed", "download_failed",
        )
        val HARNESS_FAILURES = setOf(
            "no_free_port", "parse_failed", "not_started", "xray_crashed", "start_failed", "download",
            "probe_harness_error",
        )
    }
}

@Singleton   // one shared semaphore for batch, Auto search, background probe and re-verify callers
class XrayMicroTest @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: AppPreferences,
) {
    companion object {
        private const val TAG = "XrayMicroTest"
        const val TEST_TIMEOUT_MS = 8000L
        const val MAX_PARALLEL_TESTS = ProbeConcurrencyPolicy.MAX_PARALLEL
        const val XRAY_STARTUP_WAIT_MS = 1200L
        /** SOCKS port of a test Xray must accept within this (mirrors FirstPinPolicy.PORT_WAIT_MS). */
        const val PORT_WAIT_MS = 2_500L

        /** Quick probe, step 1: tiny connectivity check through the candidate. */
        const val PROBE_204_URL = "https://www.gstatic.com/generate_204"
        /**
         * Quick probe, step 2: at least this many body bytes must arrive through the candidate.
         * The RF TSPU "freeze" lets a flow to a datacenter IP pass ~16-20 KB and then stalls it,
         * so generate_204 alone (and the observatory's probes) call such servers alive while
         * every real page hangs. 64 KB is well past the freeze point and cheap.
         */
        const val PROBE_MIN_BYTES = 65_536
        /**
         * Download endpoints, tried in order (the next one only if the previous answered with an
         * HTTP error — a network failure is the candidate's verdict). Cloudflare's speed-test
         * endpoint: anycast, serves exactly `bytes=` of incompressible data, no auth/cookies,
         * already used by the watchdog's speed check. CacheFly's 100 KB test file as a fallback
         * if Cloudflare rate-limits an exit.
         */
        fun downloadUrls(bytes: Int): List<String> = listOf(
            "https://speed.cloudflare.com/__down?bytes=$bytes",
            "https://cachefly.cachefly.net/100kb.test",
        )
    }

    // Bounded striped single-flight locks prevent overlapping scans of the same profile without
    // retaining an unbounded map of every server id in large subscriptions.
    private val serverLocks = Array(32) { Mutex() }

    private fun lockFor(serverId: String): Mutex =
        serverLocks[(serverId.hashCode() and Int.MAX_VALUE) % serverLocks.size]

    private val semaphore = Semaphore(
        ProbeConcurrencyPolicy.limit(
            memoryClassMb = context.getSystemService(ActivityManager::class.java)?.memoryClass ?: 128,
            configuredMax = MAX_PARALLEL_TESTS,
        ),
    )

    /**
     * Manual full test of one server — the SAME check Auto uses ([quickProbe]): a throwaway
     * Xray, generate_204 for latency, then a ≥[PROBE_MIN_BYTES] body download for data
     * verification (bytes / throughput / [MicroTestResult.firstDataMs] recorded).
     *
     * A HEAD to generate_204 (the old implementation) proved almost nothing: servers that
     * stall real traffic after a few KB passed it with a great "ping". Manual testing and
     * Auto must never disagree, so there is exactly one probe implementation now.
     *
     * Note: this validates the SERVER through a candidate Xray. It does not prove the live
     * Android VPN/TUN session works — that is the app-path check's job (AppPathProbe).
     */
    suspend fun test(server: ServerProfile): MicroTestResult =
        quickProbe(server, TEST_TIMEOUT_MS, PORT_WAIT_MS)

    /** Tests every server (rolling bounded workers) and returns all results, best evidence kept. */
    suspend fun testAll(servers: List<ServerProfile>): List<MicroTestResult> {
        if (servers.isEmpty()) return emptyList()
        val results = java.util.Collections.synchronizedList(ArrayList<MicroTestResult>())
        val index = java.util.concurrent.atomic.AtomicInteger(0)
        val workers = minOf(MAX_PARALLEL_TESTS, servers.size).coerceAtLeast(1)
        coroutineScope {
            repeat(workers) {
                launch(Dispatchers.IO) {
                    while (true) {
                        val i = index.getAndIncrement()
                        if (i >= servers.size) break
                        results += test(servers[i])
                    }
                }
            }
        }
        return results.toList()
    }

    /** A running throwaway Xray for one test (see [startTestXray]); [close] always. */
    private inner class TestXray(val port: Int, val process: Process?, private val configFile: File) {
        fun close() {
            process?.let {
                try {
                    it.destroy()
                    if (!it.waitFor(2, TimeUnit.SECONDS)) {
                        it.destroyForcibly()
                        it.waitFor(1, TimeUnit.SECONDS)
                    }
                } catch (_: Exception) {}
            }
            configFile.delete()
            LocalProxyAuth.unregisterTestPort(port)
        }
    }

    /**
     * Starts a throwaway Xray with a single outbound for [server] on a random loopback SOCKS port
     * with random credentials. Returns the running instance or a failed result.
     */
    private suspend fun startTestXray(server: ServerProfile): Pair<TestXray?, MicroTestResult?> {
        val testPort = try {
            LocalProxyAuth.pickFreeLoopbackPorts(1).first()
        } catch (e: Exception) {
            return null to MicroTestResult(server.id, false, errorReason = "no_free_port")
        }
        val (testUser, testPass) = LocalProxyAuth.randomCredentials()
        val configFile = File(context.filesDir, "xray_test_${testPort}_${UUID.randomUUID()}.json")
        val vlessConfig = VlessUriParser.parse(server.vlessUri)
            ?: return null to MicroTestResult(server.id, false, errorReason = "parse_failed")
        var started: TestXray? = null
        try {
            val baseJson = XrayConfigBuilder.build(
                vlessConfig, socksPort = testPort,
                socksAccount = testUser to testPass,
            )
            // Test the server the way the tunnel will dial it: with "Обход DPI" on, a server
            // reachable only via a fragmented ClientHello must pass (and vice versa).
            val fragment = preferences.tlsFragmentEnabled.first()   // flow already catches IO errors
            val xrayJson = if (fragment) XrayConfigBuilder.applyTlsFragment(baseJson, true) else baseJson
            configFile.writeText(xrayJson)
            LocalProxyAuth.registerTestPort(testPort, testUser, testPass)
            started = TestXray(testPort, null, configFile)

            val xrayBin = BinaryInstaller.getXrayBinaryPath(context)
            val pb = ProcessBuilder(xrayBin, "run", "-c", configFile.absolutePath)
                .redirectErrorStream(true)
            pb.environment()["xray.location.asset"] = context.filesDir.absolutePath
            val proc = pb.start()
            // Drain stdout in background to prevent buffer deadlock
            Thread {
                try {
                    proc.inputStream.bufferedReader().forEachLine { /* discard */ }
                } catch (_: Exception) {}
            }.apply { isDaemon = true; start() }
            return TestXray(testPort, proc, configFile) to null
        } catch (e: CancellationException) {
            started?.close() ?: configFile.delete()
            throw e
        } catch (e: Exception) {
            started?.close() ?: configFile.delete()
            return null to MicroTestResult(server.id, false, errorReason = "start_failed: ${e.message}")
        }
    }

    /**
     * Auto's side test (connect / failover searches): a throwaway Xray for [server], then
     * generate_204 AND a ≥[PROBE_MIN_BYTES] download through it, all within [timeoutMs].
     *  - the SOCKS port must accept within [portWaitMs], else an explicit "not_started" failure
     *    (a harness failure: [MicroTestResult.isServerVerdict] = false) — never a silent go-on;
     *  - cancellable: cancelling the caller (another candidate won, budget over) kills the test
     *    Xray at once, which also unblocks the blocking HTTP read;
     *  - uses the same shared semaphore as batch and background tests; each caller may fan out,
     *    but aggregate Xray/process competition stays bounded across the service.
     * latencyMs = generate_204 round trip.
     */
    suspend fun quickProbe(server: ServerProfile, timeoutMs: Long, portWaitMs: Long): MicroTestResult =
        lockFor(server.id).withLock {
            semaphore.withPermit {
                withContext(Dispatchers.IO) {
                val deadline = System.currentTimeMillis() + timeoutMs
                val (x, failed) = startTestXray(server)
                if (x == null) return@withContext failed!!
                val conn = AtomicReference<HttpURLConnection?>(null)
                try {
                    if (!awaitPort(x.port, minOf(portWaitMs, timeoutMs))) {
                        val why = if (x.process?.isAlive == true) "not_started" else "xray_crashed"
                        return@withContext MicroTestResult(server.id, false, errorReason = why)
                    }
                    coroutineScope {
                        val http = async(Dispatchers.IO) { httpProbe(server.id, x.port, deadline, conn) }
                        try {
                            withTimeoutOrNull((deadline - System.currentTimeMillis()).coerceAtLeast(1L)) { http.await() }
                                ?: MicroTestResult(server.id, false, errorReason = "timeout")
                        } finally {
                            if (!http.isCompleted) {
                                // Unblock the blocking read: kill the SOCKS server under it.
                                x.process?.destroy()
                                try { conn.get()?.disconnect() } catch (_: Exception) {}
                                http.cancel()
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MicroTestResult(server.id, false, errorReason = "probe_harness_error")
                } finally {
                    x.close()
                }
                }
            }
        }

    /** Blocking body of [quickProbe]: generate_204, then the ≥64 KB download. */
    private fun httpProbe(
        serverId: String,
        port: Int,
        deadline: Long,
        conn: AtomicReference<HttpURLConnection?>,
    ): MicroTestResult {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
        fun left(): Int = (deadline - System.currentTimeMillis()).coerceAtLeast(1L).toInt()
        fun open(url: String): HttpURLConnection = (URL(url).openConnection(proxy) as HttpURLConnection).also {
            conn.set(it)
            it.connectTimeout = left()
            it.readTimeout = left()
            it.instanceFollowRedirects = false
            it.useCaches = false
            it.setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        return try {
            val t0 = System.currentTimeMillis()
            val c1 = open(PROBE_204_URL)
            val code1 = c1.responseCode
            runCatching { (if (code1 < 400) c1.inputStream else c1.errorStream)?.use { it.readBytes() } }
            c1.disconnect()
            val latency = (System.currentTimeMillis() - t0).toInt()
            if (code1 !in 200..299) return MicroTestResult(serverId, false, latency, "probe_endpoint_http_$code1")

            val bytes = PROBE_MIN_BYTES + Random.nextInt(0, 32_768)   // not a fixed-size fingerprint
            var lastHttpError: String? = null
            for (url in downloadUrls(bytes)) {
                val c = open(url)
                val code = c.responseCode
                if (code !in 200..299) {
                    runCatching { c.errorStream?.use { it.readBytes() } }
                    c.disconnect()
                    lastHttpError = "download_http_$code"
                    continue   // the endpoint refused us, not the candidate's path — try the next one
                }
                var total = 0L
                var firstDataMs = -1
                val downloadStartedAt = System.currentTimeMillis()
                val buf = ByteArray(8192)
                c.inputStream.use { s ->
                    while (total < PROBE_MIN_BYTES) {
                        if (System.currentTimeMillis() >= deadline) break
                        val n = s.read(buf)
                        if (n < 0) break
                        if (n > 0 && firstDataMs < 0) firstDataMs = (System.currentTimeMillis() - downloadStartedAt).toInt()
                        total += n
                    }
                }
                c.disconnect()
                val downloadMs = (System.currentTimeMillis() - downloadStartedAt).coerceAtLeast(1L)
                val throughputKbps = (total * 8 / downloadMs).toInt()
                return if (total >= PROBE_MIN_BYTES) {
                    MicroTestResult(
                        serverId, true, latency, firstDataMs = firstDataMs,
                        downloadedBytes = total, throughputKbps = throughputKbps,
                    )
                } else {
                    MicroTestResult(
                        serverId, false, latency, "download_stalled_at_${total / 1024}KB",
                        firstDataMs, downloadedBytes = total, throughputKbps = throughputKbps,
                    )
                }
            }
            MicroTestResult(serverId, false, latency, lastHttpError ?: "download_failed")
        } catch (e: Exception) {
            val why = when (e) {
                is SocketTimeoutException -> "timeout"
                is UnknownHostException -> "dns_failed"
                is SSLException -> "tls_failed"
                is SocketException -> "connect_failed"
                else -> "probe_io_error"
            }
            MicroTestResult(serverId, false, errorReason = why)
        }
    }

    // Losing tests of firstSuccess() finish here in the background: their blocking HTTP call
    // can't be interrupted, and waiting for them is exactly what made Auto connect take ~30 s.
    private val backgroundScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
    )

    /**
     * Tests [servers] (up to [MAX_PARALLEL_TESTS] at a time, in order) and returns the FIRST
     * success as soon as it arrives — the first to answer is effectively the fastest. Remaining
     * tests keep running in the background (each cleans up its own Xray) but don't delay us.
     * Null if none succeeded.
     */
    suspend fun firstSuccess(servers: List<ServerProfile>): MicroTestResult? =
        firstSuccessWith(servers) { test(it) }   // test() is itself limited by [semaphore]

    /** Polls the loopback [port] until it accepts a connection; false if [maxWaitMs] passed first. */
    private suspend fun awaitPort(port: Int, maxWaitMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val up = try {
                java.net.Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 100) }
                true
            } catch (_: Exception) { false }
            if (up) return true
            delay(50L)
        }
        return false
    }

    private suspend fun firstSuccessWith(
        servers: List<ServerProfile>,
        runner: suspend (ServerProfile) -> MicroTestResult,
    ): MicroTestResult? {
        if (servers.isEmpty()) return null
        val winner = kotlinx.coroutines.CompletableDeferred<MicroTestResult?>()
        val remaining = java.util.concurrent.atomic.AtomicInteger(servers.size)
        val jobs = servers.map { server ->
            backgroundScope.launch {
                try {
                    if (winner.isCompleted) return@launch
                    val r = runner(server)
                    if (r.success) winner.complete(r)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "firstSuccess: test error ${e.javaClass.simpleName}")
                } finally {
                    if (remaining.decrementAndGet() == 0) winner.complete(null)
                }
            }
        }
        return try {
            winner.await().also {
                // Tests still queued on the semaphore are pointless now — cancel them. Ones
                // already running finish their blocking request, then clean up in finally.
                jobs.forEach { j -> j.cancel() }
            }
        } catch (e: CancellationException) {
            jobs.forEach { it.cancel() }   // queued ones won't start; running ones clean up
            throw e
        }
    }

    /**
     * Rolling bounded batch: a fixed pool of workers pulls the next server as soon as it
     * frees up (no chunk barrier — a slow candidate never holds back the rest of its group).
     * Stops starting new tests once [targetCount] successes are in; running ones finish and
     * clean up their Xray processes.
     */
    suspend fun testBatch(
        servers: List<ServerProfile>,
        targetCount: Int = 3
    ): List<MicroTestResult> = withContext(Dispatchers.IO) {
        val results = java.util.concurrent.CopyOnWriteArrayList<MicroTestResult>()
        val verified = java.util.concurrent.atomic.AtomicInteger(0)
        val index = java.util.concurrent.atomic.AtomicInteger(0)
        val workers = minOf(MAX_PARALLEL_TESTS, servers.size).coerceAtLeast(1)

        coroutineScope {
            repeat(workers) {
                launch {
                    while (verified.get() < targetCount) {
                        val i = index.getAndIncrement()
                        if (i >= servers.size) break
                        val result = test(servers[i])
                        results.add(result)
                        if (result.success) verified.incrementAndGet()
                    }
                }
            }
        }

        results.toList()
    }
}
