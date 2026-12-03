package com.myappvpn.service

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoSelectSettingsPolicyTest {
    @Test
    fun candidatesClampToSafeRange() {
        assertEquals(4, AutoSelectSettingsPolicy.candidates(Int.MIN_VALUE))
        assertEquals(12, AutoSelectSettingsPolicy.candidates(12))
        assertEquals(16, AutoSelectSettingsPolicy.candidates(Int.MAX_VALUE))
    }

    @Test
    fun backgroundSettingsOnlyAcceptSupportedValues() {
        assertEquals(10, AutoSelectSettingsPolicy.scanMinutes(11))
        assertEquals(20, AutoSelectSettingsPolicy.scanMinutes(20))
        assertEquals(30, AutoSelectSettingsPolicy.activeCheckSeconds(30))
        assertEquals(30, AutoSelectSettingsPolicy.activeCheckSeconds(31))
        assertEquals(15, AutoSelectSettingsPolicy.switchMarginPercent(15))
        assertEquals(30, AutoSelectSettingsPolicy.switchMarginPercent(30))
        assertEquals(50, AutoSelectSettingsPolicy.switchMarginPercent(50))
        assertEquals(30, AutoSelectSettingsPolicy.switchMarginPercent(14))
        assertEquals(30, AutoSelectSettingsPolicy.switchMarginPercent(40))
        assertEquals(3, AutoSelectSettingsPolicy.reserveSize(4))
        assertEquals(8, AutoSelectSettingsPolicy.reserveSize(8))
        assertEquals(1000, AutoSelectSettingsPolicy.scanLimit(999))
        assertEquals(300, AutoSelectSettingsPolicy.scanLimit(300))
    }

    @Test
    fun parallelismIsBoundedAndHonorsDeviceMemory() {
        assertEquals(1, AutoSelectSettingsPolicy.effectiveParallelism(0, 256))
        assertEquals(2, AutoSelectSettingsPolicy.effectiveParallelism(4, 96))
        assertEquals(3, AutoSelectSettingsPolicy.effectiveParallelism(3, 256))
        assertEquals(4, AutoSelectSettingsPolicy.effectiveParallelism(99, 256))
    }
}
