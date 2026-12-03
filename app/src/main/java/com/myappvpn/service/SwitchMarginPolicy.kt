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
) {
    private var candidateId: String? = null
    private var activeId: String? = null
    private var marginPercent: Int? = null
    private var wins = 0

    /** True after [requiredWins] consecutive valid paired samples exceed both margins. */
    @Synchronized
    fun record(
        candidate: String,
        active: String,
        candidateLatencyMs: Int,
        activeLatencyMs: Int,
        configuredMarginPercent: Int,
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
        }

        val absoluteGain = activeLatencyMs - candidateLatencyMs
        val percentGain = absoluteGain.toDouble() * 100.0 / activeLatencyMs
        val qualifies = absoluteGain >= minAbsoluteMs && percentGain >= margin
        wins = if (qualifies) wins + 1 else 0
        return wins >= requiredWins
    }

    @Synchronized
    fun reset() {
        candidateId = null
        activeId = null
        marginPercent = null
        wins = 0
    }

    companion object {
        const val REQUIRED_WINS = 3
        const val MIN_ABSOLUTE_ADVANTAGE_MS = 25
    }
}
