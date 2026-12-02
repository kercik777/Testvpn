package com.myappvpn.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionUrlsTest {
    @Test
    fun appUsesBothConfiguredSubscriptionSources() {
        assertEquals(2, SubscriptionUrls.BUILTIN_SOURCES.size)
        assertEquals("builtin:pozor", SubscriptionUrls.BUILTIN_SOURCES[0].id)
        assertEquals("Pozor", SubscriptionUrls.BUILTIN_SOURCES[0].name)
        assertEquals(
            listOf("https://pozor.bond/sub/ry2627uz9cp7"),
            SubscriptionUrls.BUILTIN_SOURCES[0].urls,
        )
        assertEquals("builtin:gist", SubscriptionUrls.BUILTIN_SOURCES[1].id)
        assertEquals("Gist", SubscriptionUrls.BUILTIN_SOURCES[1].name)
        assertEquals(
            listOf("https://gist.githubusercontent.com/Diman331/8c868070c0b5a5ec0c7d94507717b67b/raw/subscription.txt"),
            SubscriptionUrls.BUILTIN_SOURCES[1].urls,
        )
        assertTrue(SubscriptionUrls.BUILTIN_SOURCES.all { it.enabled && it.isBuiltin })
    }
}
