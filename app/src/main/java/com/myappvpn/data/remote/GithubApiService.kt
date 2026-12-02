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

/** Configuration for the app's two fixed server-list endpoints. */
object SubscriptionUrls {

    const val SUBSCRIPTION_URL_GIST_API = AppConfig.SUBSCRIPTION_URL_GIST_API
    const val ID_GIST = "builtin:gist"

    /**
     * The Pozor URL supplied for the app is a browser dashboard (HTML), not a VLESS subscription
     * body. The Gist raw URL is the actual share-link list; GitHub's API is a content fallback for
     * networks that block raw.githubusercontent.com.
     */
    val BUILTIN_SOURCES: List<SubscriptionSource> = listOf(
        SubscriptionSource(
            id = ID_GIST,
            name = "Gist",
            urls = listOf(
                AppConfig.SUBSCRIPTION_URL_GIST,
                AppConfig.SUBSCRIPTION_URL_GIST_API,
            ),
            enabled = true,
            isBuiltin = true,
        ),
    )
}
