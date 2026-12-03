package com.myappvpn.service

import com.myappvpn.domain.validation.MicroTestResult

/** Pure classification for completed search probes: separate server verdicts from harness failures. */
object ProbeOutcomePolicy {
    data class Decision(
        val conclusiveFailures: List<MicroTestResult>,
        val deferred: Boolean,
    )

    fun requiresPhysicalCheck(results: List<MicroTestResult>, winnerFound: Boolean): Boolean =
        !winnerFound && results.any { !it.success && it.isServerVerdict }

    fun evaluate(
        results: List<MicroTestResult>,
        winnerFound: Boolean,
        physicalInternetAvailable: Boolean,
    ): Decision {
        val failures = results.filterNot { it.success }
        val hasServerFailures = failures.any { it.isServerVerdict }
        val failuresAreConclusive = winnerFound || !hasServerFailures || physicalInternetAvailable
        val conclusiveFailures = if (failuresAreConclusive) {
            failures.filter { it.isServerVerdict }
        } else {
            emptyList()
        }
        val deferred = !winnerFound && (
            failures.any { !it.isServerVerdict } || (hasServerFailures && !failuresAreConclusive)
        )
        return Decision(conclusiveFailures, deferred)
    }
}
