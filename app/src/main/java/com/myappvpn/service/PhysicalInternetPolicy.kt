package com.myappvpn.service

/** Physical-network verdict, deliberately separate from reachability through the VPN tunnel. */
enum class PhysicalInternetState { FULL, LIMITED, OFFLINE }

object PhysicalInternetPolicy {
    /**
     * With no physical Internet-capable network, failover must not walk server candidates.
     * A present network with zero successful endpoints is LIMITED rather than OFFLINE: selective
     * blocking/captive portals make a small endpoint sample inconclusive about all destinations.
     */
    fun classify(
        hasPhysicalNetwork: Boolean,
        hasInternetCapability: Boolean,
        networkValidated: Boolean,
        successfulChecks: Int,
        totalChecks: Int,
    ): PhysicalInternetState {
        if (!hasPhysicalNetwork || !hasInternetCapability || totalChecks <= 0) {
            return PhysicalInternetState.OFFLINE
        }
        val successes = successfulChecks.coerceIn(0, totalChecks)
        if (successes == totalChecks) return PhysicalInternetState.FULL
        if (successes > 0 || networkValidated) return PhysicalInternetState.LIMITED
        return PhysicalInternetState.OFFLINE
    }

    /** Limited connectivity may still be enough for VPN endpoints; only confirmed offline blocks failover. */
    fun mayAttemptFailover(state: PhysicalInternetState): Boolean = state != PhysicalInternetState.OFFLINE
}
