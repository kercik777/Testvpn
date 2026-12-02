package com.myappvpn.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionUrlsTest {
    @Test
    fun appUsesExactlyOneConfiguredSubscriptionUrl() {
        assertEquals(
            "https://gitverse.ru/api/repos/Bayram/Mifasub/raw/branch/master/sub.txt",
            SubscriptionUrls.SUBSCRIPTION_URL,
        )
        assertEquals(listOf(SubscriptionUrls.SUBSCRIPTION_URL), SubscriptionUrls.MYAPPVPN_CHAIN)
        assertEquals(1, SubscriptionUrls.BUILTIN_SOURCES.size)
        assertTrue(SubscriptionUrls.FALLBACK_CHAIN.isEmpty())
    }
}
