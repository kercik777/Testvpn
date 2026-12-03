package com.myappvpn.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicBalancerMemberRegistryTest {

    private fun registry(max: Int = 8) =
        DynamicBalancerMemberRegistry(max).apply { reset(initialPoolSize = 50) }

    private fun add(r: DynamicBalancerMemberRegistry, serverId: String): String {
        val index = r.nextIndex()
        val tag = "spare-$index"
        assertTrue("recordAdded($serverId)", r.recordAdded(serverId, tag, index))
        return tag
    }

    @Test fun `reset starts dynamic tags after the initial pool and clears retired tags`() {
        val r = registry()
        val tag = add(r, "old")
        r.markRemoved("old")
        assertTrue(r.isRetired(tag))

        r.reset(initialPoolSize = 20)
        assertEquals(0, r.size)
        assertEquals(20, r.nextIndex())
        assertFalse(r.isRetired(tag))
        assertNull(r.tagFor("old"))
    }

    @Test fun `eighth member fills capacity and a removed slot can be reused`() {
        val r = registry()
        val tags = (0 until 8).map { add(r, "s$it") }
        assertEquals(8, r.size)
        assertFalse(r.canAdd())
        assertFalse(r.recordAdded("overflow", "spare-99", 99))

        val oldest = r.releaseCandidates(activeTag = tags.last()).first()
        assertEquals("s0", oldest.serverId)
        r.markRemoved(oldest.serverId)

        assertTrue(r.canAdd())
        val reused = add(r, "s8")
        assertEquals(8, r.size)
        assertFalse(reused in tags)   // capacity is reused, the retired tag is not
        assertTrue(r.isRetired(tags.first()))
    }

    @Test fun `more than eight successful promotions keep reusing slots`() {
        val r = registry()
        var activeTag: String? = null
        repeat(24) { i ->
            val tag = add(r, "candidate-$i")
            activeTag = tag
            // The newly activated member stays; every previous, unprotected member is stale.
            r.releaseCandidates(activeTag = activeTag)
                .forEach { r.markRemoved(it.serverId) }
            assertEquals("after promotion $i", 1, r.size)
            assertEquals(tag, r.tagFor("candidate-$i"))
        }
        assertEquals(50 + 24, r.nextIndex())
    }

    @Test fun `active and reserve-protected members are never release candidates`() {
        val r = registry()
        val active = add(r, "active")
        add(r, "reserve")
        add(r, "stale")

        val candidates = r.releaseCandidates(
            activeTag = active,
            protectedServerIds = setOf("reserve"),
        )
        assertEquals(listOf("stale"), candidates.map { it.serverId })
    }

    @Test fun `failed removal keeps the slot occupied until a later retry succeeds`() {
        val r = registry(max = 2)
        val first = add(r, "first")
        add(r, "second")
        assertFalse(r.canAdd())

        r.markRemovalFailed("first")
        assertEquals(2, r.size)                 // Xray may still hold it: slot is not freed
        assertTrue(r.isRetired(first))
        assertTrue(r.releaseCandidates(activeTag = "spare-51").isEmpty())

        val retry = r.releaseCandidates(activeTag = "spare-51", retryRemovalFailed = true)
        assertEquals(listOf("first"), retry.map { it.serverId })
        r.markRemoved("first")
        assertEquals(1, r.size)
        assertTrue(r.canAdd())
    }

    @Test fun `rollback of a newly added member frees its slot at once`() {
        val r = registry(max = 1)
        val tag = add(r, "candidate")
        assertFalse(r.canAdd())

        // Pin/confirmation failed and the pin moved away: the caller removes the member.
        assertEquals(tag, r.markRemoved("candidate")?.tag)
        assertEquals(0, r.size)
        assertTrue(r.canAdd())
        assertNull(r.serverIdFor(tag))
    }

    @Test fun `duplicate registration and tag conflicts do not corrupt state`() {
        val r = registry()
        val tag = add(r, "one")
        assertTrue(r.recordAdded("one", tag, 50))          // same member again: harmless
        assertFalse(r.recordAdded("two", tag, 50))         // same tag, another server: refused
        assertEquals(1, r.size)
        assertEquals("one", r.serverIdFor(tag))
    }
}
