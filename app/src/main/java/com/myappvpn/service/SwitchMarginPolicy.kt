package com.myappvpn.service

/**
 * Debounces proactive switches using matched real XrayMicroTest samples for one candidate /
 * active pair. A sample only counts when the same candidate beats the same active server by
 * both the configured percentage and a minimum absolute margin. Changing the candidate, the
 * active server or the configured margin starts a new streak.
 *
 * This never governs emergency failover: it is only a positive quality-improvement gate.
 */
class SwitchMarginPolicy(
    private val requiredWins: Int = REQUIRED_WINS,
    private val minAbsoluteMs: Int = MIN_ABSOLUTE_ADVANTAGE_MS,
    private val windowMs: Long = WIN_WINDOW_MS,
) {
    private var candidateId: String? = null
    private var activeId: String? = null
    private var marginPercent: Int? = null
    private var wins = 0
    private var lastSampleAtMs = 0L

    /**
     * True after [requiredWins] qualifying paired samples for the same candidate/active pair.
     * Samples must be fresh: a win streak expires after [windowMs] without a new sample, so
     * wins from an old scan cycle (or an old network situation) can never complete a switch
     * later. When both first-data timings are known, the candidate must also not be worse
     * at delivering real data — a 204-latency win with a crawling body does not qualify.
     */
    @Synchronized
    fun record(
        candidate: String,
        active: String,
        candidateLatencyMs: Int,
        activeLatencyMs: Int,
        configuredMarginPercent: Int,
        candidateFirstDataMs: Int = -1,
        activeFirstDataMs: Int = -1,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (candidate.isBlank() || active.isBlank() || candidate == active ||
            candidateLatencyMs <= 0 || activeLatencyMs <= 0
        ) {
            reset()
            return false
        }

        val margin = AutoSelectSettingsPolicy.switchMarginPercent(configuredMarginPercent)
        if (candidateId != candidate || activeId != active || marginPercent != margin) {
            candidateId = candidate
            activeId = active
            marginPercent = margin
            wins = 0
        } else if (lastSampleAtMs > 0L && nowMs - lastSampleAtMs > windowMs) {
            wins = 0   // stale streak: earlier wins were measured under old conditions
        }
        lastSampleAtMs = nowMs

        val absoluteGain = activeLatencyMs - candidateLatencyMs
        val percentGain = absoluteGain.toDouble() * 100.0 / activeLatencyMs
        val dataOk = candidateFirstDataMs < 0 || activeFirstDataMs < 0 ||
            candidateFirstDataMs <= activeFirstDataMs + maxOf(100, activeFirstDataMs / 2)
        val qualifies = absoluteGain >= minAbsoluteMs && percentGain >= margin && dataOk
        wins = if (qualifies) wins + 1 else 0
        return wins >= requiredWins
    }

    @Synchronized
    fun reset() {
        candidateId = null
        activeId = null
        marginPercent = null
        wins = 0
        lastSampleAtMs = 0L
    }

    companion object {
        const val REQUIRED_WINS = 3
        const val MIN_ABSOLUTE_ADVANTAGE_MS = 25

        /**
         * Wins must accumulate within this window (paired samples are taken back-to-back
         * after a scan, so three wins land minutes apart — not across scan cycles hours
         * apart, and never across a network change, which resets the policy anyway).
         */
        const val WIN_WINDOW_MS = 10 * 60_000L
    }
}
