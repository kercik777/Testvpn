package com.myappvpn.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionUrlsTest {
    @Test
    fun appUsesBothRequestedSubscriptionSourcesAndGistFallback() {
        assertEquals(2, SubscriptionUrls.BUILTIN_SOURCES.size)
        val pozor = SubscriptionUrls.BUILTIN_SOURCES[0]
        assertEquals("builtin:pozor", pozor.id)
        assertEquals("Pozor", pozor.name)
        assertEquals(listOf("https://pozor.bond/sub/ry2627uz9cp7"), pozor.urls)

        val gist = SubscriptionUrls.BUILTIN_SOURCES[1]
        assertEquals("builtin:gist", gist.id)
        assertEquals("Gist", gist.name)
        assertEquals(
            listOf(
                "https://gist.githubusercontent.com/Diman331/8c868070c0b5a5ec0c7d94507717b67b/raw/subscription.txt",
                "https://api.github.com/gists/8c868070c0b5a5ec0c7d94507717b67b",
            ),
            gist.urls,
        )
        assertTrue(SubscriptionUrls.BUILTIN_SOURCES.all { it.enabled && it.isBuiltin })
        assertTrue(SubscriptionUrls.RECOVERY_CHAIN.isNotEmpty())
        assertFalse(SubscriptionUrls.RECOVERY_CHAIN.any { it == "https://gitverse.ru/api/repos/Bayram/Mifasub/raw/branch/master/sub.txt" })
    }
}
