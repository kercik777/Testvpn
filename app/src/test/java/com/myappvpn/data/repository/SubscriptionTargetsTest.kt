package com.myappvpn.data.repository

import com.myappvpn.data.model.FetchTarget
import com.myappvpn.data.model.SubscriptionSource
import com.myappvpn.data.remote.SubscriptionUrls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** User-added subscriptions must reach the fetch pipeline, not just be stored. */
class SubscriptionTargetsTest {

    private fun custom(
        url: String,
        enabled: Boolean = true,
        userAgent: String? = null,
        workingUserAgent: String? = null,
    ) = SubscriptionSource(
        id = url,
        name = "custom",
        urls = listOf(url),
        enabled = enabled,
        isBuiltin = false,
        userAgent = userAgent,
        workingUserAgent = workingUserAgent,
    )

    @Test fun `sources list builtins with stored enabled state followed by customs`() {
        val sources = SubscriptionRepository.sourcesFor(
            disabledBuiltinIds = setOf(SubscriptionUrls.ID_GIST),
            customSources = listOf(custom("https://sub.example/list")),
        )
        assertEquals(SubscriptionUrls.BUILTIN_SOURCES.size + 1, sources.size)
        assertTrue(sources.first { it.id == SubscriptionUrls.ID_POZOR }.enabled)
        assertFalse(sources.first { it.id == SubscriptionUrls.ID_GIST }.enabled)
        assertEquals("https://sub.example/list", sources.last().urls.single())
        assertFalse(sources.last().isBuiltin)
    }

    @Test fun `enabled custom subscription becomes a fetch target with its user agents`() {
        val targets = SubscriptionRepository.targetsFor(
            SubscriptionRepository.sourcesFor(
                disabledBuiltinIds = emptySet(),
                customSources = listOf(
                    custom("https://sub.example/list", userAgent = "clash/1", workingUserAgent = "Happ/3"),
                ),
            ),
        )
        val customTargets = targets.filterIsInstance<FetchTarget.Custom>()
        assertEquals(1, customTargets.size)
        assertEquals("https://sub.example/list", customTargets.single().url)
        assertEquals("clash/1", customTargets.single().userAgent)
        assertEquals("Happ/3", customTargets.single().workingUserAgent)
        // Built-ins stay first so their ranking order is unchanged.
        assertTrue(targets.first() is FetchTarget.Builtin)
    }

    @Test fun `disabled sources and urlless customs are not fetched`() {
        val targets = SubscriptionRepository.targetsFor(
            SubscriptionRepository.sourcesFor(
                disabledBuiltinIds = setOf(SubscriptionUrls.ID_POZOR, SubscriptionUrls.ID_GIST),
                customSources = listOf(
                    custom("https://off.example/list", enabled = false),
                    custom("", enabled = true),
                ),
            ),
        )
        assertTrue(targets.isEmpty())
    }

    @Test fun `with no customs the targets are exactly the enabled builtins`() {
        val targets = SubscriptionRepository.targetsFor(
            SubscriptionRepository.sourcesFor(emptySet(), emptyList()),
        )
        assertEquals(
            SubscriptionUrls.BUILTIN_SOURCES.map { FetchTarget.Builtin(it.urls) },
            targets,
        )
    }
}
