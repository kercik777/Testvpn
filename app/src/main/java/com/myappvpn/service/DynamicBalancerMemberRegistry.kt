package com.myappvpn.service

/**
 * Thread-safe bookkeeping for outbounds added to a running Xray balancer after its initial
 * bounded pool window was created.
 *
 * The registry is the app-side source of truth for those dynamic members. A slot is occupied
 * until Xray has confirmed removal: if removal fails, the member stays registered (and its tag
 * is retired) because the outbound may still exist in the running process. Tags are never
 * reused within a pool; freeing a slot means freeing capacity, not recycling a tag that a stale
 * restart config could still contain.
 */
internal class DynamicBalancerMemberRegistry(
    private val maxMembers: Int,
) {
    data class Member(val serverId: String, val tag: String)

    private val membersByServerId = LinkedHashMap<String, String>()
    private val retiredTags = LinkedHashSet<String>()
    private var nextIndex = 0

    val size: Int
        @Synchronized get() = membersByServerId.size

    @Synchronized
    fun reset(initialPoolSize: Int) {
        membersByServerId.clear()
        retiredTags.clear()
        nextIndex = initialPoolSize.coerceAtLeast(0)
    }

    @Synchronized
    fun tagFor(serverId: String): String? = membersByServerId[serverId]

    @Synchronized
    fun memberFor(serverId: String): Member? =
        membersByServerId[serverId]?.let { Member(serverId, it) }

    @Synchronized
    fun serverIdFor(tag: String?): String? {
        if (tag == null) return null
        return membersByServerId.entries.firstOrNull { it.value == tag }?.key
    }

    @Synchronized
    fun members(): List<Member> = membersByServerId.map { (serverId, tag) -> Member(serverId, tag) }

    @Synchronized
    fun retiredTags(): Set<String> = retiredTags.toSet()

    @Synchronized
    fun isRetired(tag: String): Boolean = tag in retiredTags

    @Synchronized
    fun nextIndex(): Int = nextIndex

    @Synchronized
    fun canAdd(): Boolean = membersByServerId.size < maxMembers.coerceAtLeast(0)

    /**
     * Records a member only after Xray accepted it. Returns false without changing state if
     * the capacity bound was reached concurrently or a different tag already owns [serverId].
     */
    @Synchronized
    fun recordAdded(serverId: String, tag: String, index: Int): Boolean {
        val existing = membersByServerId[serverId]
        if (existing != null) return existing == tag
        if (!canAdd() || tag in membersByServerId.values) return false
        membersByServerId[serverId] = tag
        nextIndex = maxOf(nextIndex, index + 1)
        return true
    }

    @Synchronized
    fun hasStale(activeTag: String?): Boolean =
        membersByServerId.values.any { it != activeTag }

    /**
     * Oldest members that may be removed now. The active tag and [protectedServerIds] (for
     * example ready reserves the caller still wants immediately available) are never returned.
     * Members whose previous removal failed are skipped unless [retryRemovalFailed] is set,
     * which callers use when capacity is needed and Xray may have recovered.
     */
    @Synchronized
    fun releaseCandidates(
        activeTag: String?,
        protectedServerIds: Set<String> = emptySet(),
        retryRemovalFailed: Boolean = false,
        limit: Int = Int.MAX_VALUE,
    ): List<Member> {
        if (limit <= 0) return emptyList()
        return membersByServerId.entries.asSequence()
            .filter { (serverId, tag) ->
                tag != activeTag && serverId !in protectedServerIds &&
                    (retryRemovalFailed || tag !in retiredTags)
            }
            .take(limit)
            .map { (serverId, tag) -> Member(serverId, tag) }
            .toList()
    }

    /** Marks [serverId] removed from Xray and frees its capacity slot. The tag stays retired. */
    @Synchronized
    fun markRemoved(serverId: String): Member? {
        val tag = membersByServerId.remove(serverId) ?: return null
        retiredTags += tag
        return Member(serverId, tag)
    }

    /**
     * Keeps [serverId] registered after a failed removal. Xray may still hold the outbound,
     * so pretending the slot is free would desynchronise app state from the balancer.
     */
    @Synchronized
    fun markRemovalFailed(serverId: String): Member? {
        val tag = membersByServerId[serverId] ?: return null
        retiredTags += tag
        return Member(serverId, tag)
    }
}
