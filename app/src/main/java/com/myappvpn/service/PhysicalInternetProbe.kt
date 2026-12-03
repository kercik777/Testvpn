package com.myappvpn.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** Result of a short HTTP check bound to a non-VPN Android Network. */
data class PhysicalInternetReport(
    val state: PhysicalInternetState,
    val networkType: String,
    val successfulChecks: Int,
    val totalChecks: Int,
)

/**
 * Short-lived cache for physical-network checks. Large Auto scans used to re-run the same
 * multi-endpoint check for every failed candidate; within one network state that verdict
 * cannot change instantly, and re-checking only added seconds of delay.
 *
 * Safety rules:
 *  - the caller keys every entry by the selected network and its relevant capabilities, so
 *    a network change or a capabilities change never reuses an old entry;
 *  - a missing / non-Internet network bypasses the cache entirely (handled by the caller);
 *  - offline verdicts expire much sooner than positive ones, so recovery is seen quickly.
 */
internal class PhysicalInternetProbeCache(
    private val positiveTtlMs: Long = POSITIVE_TTL_MS,
    private val negativeTtlMs: Long = NEGATIVE_TTL_MS,
    private val clockMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private data class Entry(
        val key: String,
        val report: PhysicalInternetReport,
        val storedAtMs: Long,
    )

    private var entry: Entry? = null

    @Synchronized
    fun get(key: String, nowMs: Long = clockMs()): PhysicalInternetReport? {
        val current = entry ?: return null
        if (current.key != key) return null
        val ttl = if (current.report.state == PhysicalInternetState.OFFLINE) {
            negativeTtlMs
        } else {
            positiveTtlMs
        }
        val age = nowMs - current.storedAtMs
        if (age < 0L || age >= ttl.coerceAtLeast(0L)) {
            entry = null
            return null
        }
        return current.report
    }

    @Synchronized
    fun put(key: String, report: PhysicalInternetReport, nowMs: Long = clockMs()) {
        entry = Entry(key, report, nowMs)
    }

    @Synchronized
    fun invalidate() {
        entry = null
    }

    companion object {
        const val POSITIVE_TTL_MS = 15_000L
        const val NEGATIVE_TTL_MS = 3_000L
    }
}

/**
 * Checks the phone's physical network directly, bypassing the VPN. This is invoked on suspected
 * route failure, not polled continuously. No extra library or service is required.
 */
@Singleton
class PhysicalInternetProbe @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val cache = PhysicalInternetProbeCache()

    /** Single-flight: concurrent callers share one real check instead of probing in parallel. */
    private val checkMutex = Mutex()

    suspend fun check(): PhysicalInternetReport = try {
        withContext(Dispatchers.IO) {
            val cm = context.getSystemService(ConnectivityManager::class.java)
                ?: return@withContext PhysicalInternetReport(PhysicalInternetState.OFFLINE, "unknown", 0, 0)
            checkMutex.withLock {
                val selected = physicalNetwork(cm)
                if (selected == null) {
                    // No physical network right now: never answer from a stale positive cache.
                    cache.invalidate()
                    return@withLock PhysicalInternetReport(PhysicalInternetState.OFFLINE, "none", 0, 0)
                }
                val (network, caps) = selected
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    cache.invalidate()
                    return@withLock PhysicalInternetReport(
                        PhysicalInternetState.OFFLINE, transportName(caps), 0, CHECK_URLS.size,
                    )
                }

                val key = cacheKey(network, caps)
                cache.get(key)?.let { return@withLock it }

                var successes = 0
                for (url in CHECK_URLS) {
                    try {
                        if (checkUrl(network, url)) successes++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Probe endpoints are independent; one blocked host (or one DNS
                        // failure) is not proof of total outage when another HTTPS check
                        // passes — classify() below sees the aggregate.
                    }
                }
                val report = PhysicalInternetReport(
                    state = PhysicalInternetPolicy.classify(
                        hasPhysicalNetwork = true,
                        hasInternetCapability = true,
                        networkValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                        successfulChecks = successes,
                        totalChecks = CHECK_URLS.size,
                    ),
                    networkType = transportName(caps),
                    successfulChecks = successes,
                    totalChecks = CHECK_URLS.size,
                )
                // The network may have changed while the HTTP checks ran; only cache a
                // verdict that still belongs to the currently selected network/capabilities.
                val after = physicalNetwork(cm)
                if (after != null && cacheKey(after.first, after.second) == key) {
                    cache.put(key, report)
                }
                report
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        PhysicalInternetReport(PhysicalInternetState.OFFLINE, "unknown", 0, CHECK_URLS.size)
    }

    /**
     * The network physical traffic would actually use. The active (default) network wins when
     * it is a non-VPN Internet network; only when the active network is our VPN (or absent) do
     * we fall back to scanning all networks. Judging a non-default leftover network instead
     * would let a dead default route look "online".
     */
    private fun physicalNetwork(cm: ConnectivityManager): Pair<Network, NetworkCapabilities>? {
        try {
            cm.activeNetwork?.let { active ->
                val caps = cm.getNetworkCapabilities(active)
                if (caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                ) {
                    return active to caps
                }
            }
        } catch (_: Exception) {
            // Fall through to the all-networks scan.
        }
        return allPhysicalNetworks(cm)
    }

    /** Identity of one physical-network state for [cache]: network + relevant capabilities. */
    private fun cacheKey(network: Network, caps: NetworkCapabilities): String {
        val transports = StringBuilder()
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transports.append('W')
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.append('C')
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.append('E')
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transports.append('V')
        if (transports.isEmpty()) transports.append('O')
        return StringBuilder()
            .append(network.networkHandle).append('|')
            .append(transports).append('|')
            .append(if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) 'I' else '-')
            .append(if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) 'V' else '-')
            .append(if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) 'N' else '-')
            .toString()
    }

    @Suppress("DEPRECATION")
    private fun allPhysicalNetworks(cm: ConnectivityManager): Pair<Network, NetworkCapabilities>? =
        cm.allNetworks.mapNotNull { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@mapNotNull null
            network to caps
        }.sortedWith(
            compareByDescending<Pair<Network, NetworkCapabilities>> {
                it.second.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }.thenByDescending {
                it.second.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    it.second.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            },
        ).firstOrNull()

    private fun checkUrl(network: Network, url: String): Boolean {
        val connection = network.openConnection(URL(url)) as HttpURLConnection
        return try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.requestMethod = "HEAD"
            connection.instanceFollowRedirects = true
            connection.responseCode in 200..399
        } finally {
            connection.disconnect()
        }
    }

    private fun transportName(caps: NetworkCapabilities): String = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        else -> "other"
    }

    private companion object {
        const val TIMEOUT_MS = 1_500
        val CHECK_URLS = listOf(
            "https://connectivitycheck.gstatic.com/generate_204",
            "https://ya.ru/",
        )
    }
}
