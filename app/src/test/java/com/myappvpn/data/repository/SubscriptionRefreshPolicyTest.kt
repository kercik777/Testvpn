package com.myappvpn.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A partially failed refresh must never prune the failed source's last known servers. */
class SubscriptionRefreshPolicyTest {

    @Test fun `prune only when every enabled target answered`() {
        assertTrue(ConfigRepository.shouldPruneStaleResults(listOf(true, true, true)))
        assertTrue(ConfigRepository.shouldPruneStaleResults(listOf(true)))
    }

    @Test fun `any failed target keeps existing servers`() {
        assertFalse(ConfigRepository.shouldPruneStaleResults(listOf(true, false)))
        assertFalse(ConfigRepository.shouldPruneStaleResults(listOf(false)))
        assertFalse(ConfigRepository.shouldPruneStaleResults(listOf(false, false)))
    }

    @Test fun `no targets never prunes`() {
        assertFalse(ConfigRepository.shouldPruneStaleResults(emptyList()))
    }
}
