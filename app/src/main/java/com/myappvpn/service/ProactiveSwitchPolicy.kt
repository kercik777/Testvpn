package com.myappvpn.service

/**
 * Anti-flap gate for an optional quality switch between two healthy routes. It is separate from
 * [SwitchMarginPolicy] (which proves the latency advantage) and from emergency failover (which
 * never consults this gate when the active route has failed).
 */
object ProactiveSwitchPolicy {
    /**
     * A quality switch may happen after 3 minutes: the candidate has just beaten the active
     * server in [SwitchMarginPolicy.REQUIRED_WINS] fresh paired full probes (204 + ≥64 KB),
     * so the old 15-minute wait only delayed an already-proven improvement. Emergency
     * failover never consults this policy at all (it is not gated by any of these values).
     */
    const val MIN_SESSION_AGE_MS = 3 * 60_000L

    /** Between two quality switches: long enough to observe the new route, short enough to react. */
    const val SWITCH_COOLDOWN_MS = 5 * 60_000L

    /** A→B→A needs a longer hysteresis than an ordinary switch, but not hours. */
    const val REVERSAL_COOLDOWN_MS = 30 * 60_000L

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
