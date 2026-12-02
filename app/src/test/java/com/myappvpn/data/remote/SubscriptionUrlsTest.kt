package com.myappvpn.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionUrlsTest {
    @Test
    fun appUsesGistRawSubscriptionWithGitHubApiFallback() {
        assertEquals(1, SubscriptionUrls.BUILTIN_SOURCES.size)
        val source = SubscriptionUrls.BUILTIN_SOURCES.single()
        assertEquals("builtin:gist", source.id)
        assertEquals("Gist", source.name)
        assertEquals(
            listOf(
                "https://gist.githubusercontent.com/Diman331/8c868070c0b5a5ec0c7d94507717b67b/raw/subscription.txt",
                "https://api.github.com/gists/8c868070c0b5a5ec0c7d94507717b67b",
            ),
            source.urls,
        )
        assertTrue(source.enabled && source.isBuiltin)
    }
}
