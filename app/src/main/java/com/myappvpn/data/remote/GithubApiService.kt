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

    /** Last-resort legacy community mirrors, used only if both configured feeds fail. */
    val RECOVERY_CHAIN = listOf(
        "https://hub.mos.ru/zieng2/wl/raw/main/list_universal.txt",
        "https://gitverse.ru/api/repos/zieng2/wl/raw/branch/master/list_universal.txt",
        "https://raw.githubusercontent.com/zieng2/wl/main/vless_universal.txt",
        "https://codeberg.org/zieng2/wl/raw/branch/main/vless_universal.txt",
        "https://gitlab.com/zieng2/wl/raw/main/vless_universal.txt",
    )

    const val SUBSCRIPTION_URL_GIST_API = AppConfig.SUBSCRIPTION_URL_GIST_API
    const val ID_POZOR = "builtin:pozor"
    const val ID_GIST = "builtin:gist"

    /** Fixed user-requested sources; the Pozor endpoint may require a client-specific User-Agent. */
    val BUILTIN_SOURCES: List<SubscriptionSource> = listOf(
        SubscriptionSource(
            id = ID_POZOR,
            name = "Pozor",
            urls = listOf(AppConfig.SUBSCRIPTION_URL_POZOR),
            enabled = true,
            isBuiltin = true,
        ),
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
