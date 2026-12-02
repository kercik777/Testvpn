package com.myappvpn.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
 * Checks the phone's physical network directly, bypassing the VPN. This is invoked on suspected
 * route failure, not polled continuously. No extra library or service is required.
 */
@Singleton
class PhysicalInternetProbe @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun check(): PhysicalInternetReport = try {
        withContext(Dispatchers.IO) {
            val cm = context.getSystemService(ConnectivityManager::class.java)
                ?: return@withContext PhysicalInternetReport(PhysicalInternetState.OFFLINE, "unknown", 0, 0)
            val selected = physicalNetwork(cm)
                ?: return@withContext PhysicalInternetReport(PhysicalInternetState.OFFLINE, "none", 0, 0)
            val (network, caps) = selected
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return@withContext PhysicalInternetReport(PhysicalInternetState.OFFLINE, transportName(caps), 0, CHECK_URLS.size)
            }

            var successes = 0
            for (url in CHECK_URLS) {
                try {
                    if (checkUrl(network, url)) successes++
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Probe endpoints are independent; one blocked host is not proof of total outage.
                }
            }
            PhysicalInternetReport(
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
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        PhysicalInternetReport(PhysicalInternetState.OFFLINE, "unknown", 0, CHECK_URLS.size)
    }

    @Suppress("DEPRECATION")
    private fun physicalNetwork(cm: ConnectivityManager): Pair<Network, NetworkCapabilities>? =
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
