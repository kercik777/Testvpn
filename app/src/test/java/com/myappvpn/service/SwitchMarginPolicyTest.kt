package com.myappvpn.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchMarginPolicyTest {
    @Test
    fun requiresThreeConsecutiveSamplesWithAbsoluteAndRelativeGain() {
        val p = SwitchMarginPolicy()
        assertFalse(p.record("candidate", "active", 50, 100, 30))
        assertFalse(p.record("candidate", "active", 50, 100, 30))
        assertTrue(p.record("candidate", "active", 50, 100, 30))
    }

    @Test
    fun oneBadSampleResetsAndWeakAbsoluteGainDoesNotPass() {
        val p = SwitchMarginPolicy()
        assertFalse(p.record("a", "active", 50, 100, 30))
        assertFalse(p.record("a", "active", 80, 100, 15))
        assertFalse(p.record("a", "active", 50, 100, 30))
        assertFalse(p.record("a", "active", 50, 100, 30))
        assertTrue(p.record("a", "active", 50, 100, 30))
    }

    @Test
    fun candidateOrActiveChangeResetsTheStreak() {
        val p = SwitchMarginPolicy()
        assertFalse(p.record("a", "active", 50, 100, 30))
        assertFalse(p.record("b", "active", 50, 100, 30))
        assertFalse(p.record("b", "active", 50, 100, 30))
        assertFalse(p.record("b", "other-active", 50, 100, 30))
        assertFalse(p.record("b", "other-active", 50, 100, 30))
        assertTrue(p.record("b", "other-active", 50, 100, 30))
    }

    @Test
    fun marginChangeAndInvalidSamplesResetTheStreak() {
        val p = SwitchMarginPolicy()
        assertFalse(p.record("a", "active", 50, 100, 15))
        assertFalse(p.record("a", "active", 50, 100, 15))
        // The first two samples only proved a 15% setting; they must not count towards 50%.
        assertFalse(p.record("a", "active", 40, 100, 50))
        assertFalse(p.record("a", "active", 40, 100, 50))
        assertFalse(p.record("a", "active", 0, 100, 50))
        assertFalse(p.record("a", "active", 40, 100, 50))
        assertFalse(p.record("a", "active", 40, 100, 50))
        assertTrue(p.record("a", "active", 40, 100, 50))
    }

    @Test
    fun unsupportedMarginFallsBackToTheDefaultThreshold() {
        val p = SwitchMarginPolicy()
        assertFalse(p.record("a", "active", 60, 100, 40))
        assertFalse(p.record("a", "active", 60, 100, 40))
        assertTrue(p.record("a", "active", 60, 100, 40))
    }

    @Test
    fun exactPercentAndAbsoluteThresholdsQualify() {
        val p = SwitchMarginPolicy()
        repeat(2) {
            assertFalse(p.record("a", "active", 70, 100, 30))
        }
        assertTrue(p.record("a", "active", 70, 100, 30))
    }

    @Test
    fun relativeGainWithoutMinimumAbsoluteGainNeverQualifies() {
        val p = SwitchMarginPolicy()
        repeat(3) {
            assertFalse(p.record("a", "active", 80, 100, 15))
        }
    }

    @Test
    fun smallRandomPingImprovementNeverSwitches() {
        val p = SwitchMarginPolicy()
        // 100 -> 90 ms is only 10% and 10 ms: below both the 15% and 25 ms gates.
        repeat(10) {
            assertFalse(p.record("candidate", "active", 90, 100, 15))
        }
    }

    @Test
    fun oneJitterSampleBreaksAnOtherwiseRealImprovementStreak() {
        val p = SwitchMarginPolicy()
        assertFalse(p.record("candidate", "active", 50, 100, 30))
        assertFalse(p.record("candidate", "active", 50, 100, 30))
        assertFalse(p.record("candidate", "active", 98, 100, 30)) // jitter / near-tie resets
        assertFalse(p.record("candidate", "active", 50, 100, 30))
        assertFalse(p.record("candidate", "active", 50, 100, 30))
        assertTrue(p.record("candidate", "active", 50, 100, 30))
    }

    @Test
    fun sustainedRealImprovementAtFifteenPercentSwitchesAfterThreeSamples() {
        val p = SwitchMarginPolicy()
        assertFalse(p.record("candidate", "active", 170, 200, 15))
        assertFalse(p.record("candidate", "active", 170, 200, 15))
        assertTrue(p.record("candidate", "active", 170, 200, 15))
    }

    @Test
    fun sameServerAndBlankIdsResetTheStreak() {
        val p = SwitchMarginPolicy()
        assertFalse(p.record("a", "active", 50, 100, 30))
        assertFalse(p.record("a", "a", 50, 100, 30))
        assertFalse(p.record("a", "active", 50, 100, 30))
        assertFalse(p.record("", "active", 50, 100, 30))
        assertFalse(p.record("a", "active", 50, 100, 30))
        assertFalse(p.record("a", "active", 50, 100, 30))
        assertTrue(p.record("a", "active", 50, 100, 30))
    }
}
