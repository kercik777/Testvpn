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
    fun parallelismIsBoundedAndHonorsDeviceMemory() {
        assertEquals(1, AutoSelectSettingsPolicy.effectiveParallelism(0, 256))
        assertEquals(2, AutoSelectSettingsPolicy.effectiveParallelism(4, 96))
        assertEquals(3, AutoSelectSettingsPolicy.effectiveParallelism(3, 256))
        assertEquals(4, AutoSelectSettingsPolicy.effectiveParallelism(99, 256))
    }
}
