package com.myappvpn.data.remote

import com.myappvpn.config.AppConfig
import com.myappvpn.data.model.SubscriptionSource
import okhttp3.ResponseBody
import retrofit2.http.GET
import retrofit2.http.Streaming
import retrofit2.http.Url

/**
 * Legacy Retrofit entry point. Subscription fetching now goes through [SubscriptionFetcher]
 * (8 MB cap, SSRF-safe DNS + redirect validation, real cancellation). Returns a streaming
 * [ResponseBody] so a caller can never accidentally buffer an unbounded body into a String.
 */
interface GithubApiService {

    @Streaming
    @GET
    suspend fun fetchRawFile(@Url url: String): ResponseBody
}

/** Configuration for the app's one fixed server-list endpoint. */
object SubscriptionUrls {

    /** The one server list shipped with MyVpn. It is intentionally not exposed in the UI. */
    const val SUBSCRIPTION_URL = AppConfig.SUBSCRIPTION_URL

    /** Compatibility wrapper for the existing fetch pipeline: a single fixed URL, no mirrors. */
    val MYAPPVPN_CHAIN = listOf(SUBSCRIPTION_URL)

    /** No secondary list: refresh failure leaves the last successfully stored server pool intact. */
    val FALLBACK_CHAIN = emptyList<String>()

    const val ID_MYAPPVPN = "builtin:myvpn"

    val BUILTIN_SOURCES: List<SubscriptionSource> = listOf(
        SubscriptionSource(
            id = ID_MYAPPVPN,
            name = "MyVpn",
            urls = MYAPPVPN_CHAIN,
            enabled = true,
            isBuiltin = true,
        ),
    )
}
