package com.myappvpn.service

/**
 * Anti-flap gate for an optional quality switch between two healthy routes. It is separate from
 * [SwitchMarginPolicy] (which proves the latency advantage) and from emergency failover (which
 * never consults this gate when the active route has failed).
 */
object ProactiveSwitchPolicy {
    const val MIN_SESSION_AGE_MS = 15 * 60_000L
    const val SWITCH_COOLDOWN_MS = 30 * 60_000L
    const val REVERSAL_COOLDOWN_MS = 2 * 60 * 60_000L

    fun allowed(
        nowMs: Long,
        sessionStartedAtMs: Long,
        lastSwitchAtMs: Long,
        lastFromServerId: String?,
        lastToServerId: String?,
        candidateServerId: String,
        currentServerId: String,
    ): Boolean {
        if (candidateServerId.isBlank() || currentServerId.isBlank() || candidateServerId == currentServerId) {
            return false
        }
        if (sessionStartedAtMs > 0L && nowMs - sessionStartedAtMs < MIN_SESSION_AGE_MS) return false
        if (lastSwitchAtMs <= 0L) return true
        val sinceLastSwitch = nowMs - lastSwitchAtMs
        if (sinceLastSwitch < SWITCH_COOLDOWN_MS) return false
        // A -> B is allowed after the ordinary cooldown; B -> A is treated as a reversal and
        // needs the much longer hysteresis window.
        val isReversal = currentServerId == lastToServerId && candidateServerId == lastFromServerId
        return !isReversal || sinceLastSwitch >= REVERSAL_COOLDOWN_MS
    }
}
