package com.myappvpn.service

import org.junit.Assert.assertEquals
import org.junit.Test

class ReservePoolPolicyTest {
    @Test fun `no candidates means no reserve and small lists scale down`() {
        assertEquals(0, ReservePoolPolicy.targetCount(0, 256, 20_000))
        assertEquals(1, ReservePoolPolicy.targetCount(1, 256, 20_000))
        assertEquals(2, ReservePoolPolicy.targetCount(8, 256, 20_000))
    }

    @Test fun `memory and slow-link budgets cap the number of cached candidates`() {
        assertEquals(2, ReservePoolPolicy.targetCount(40, 96, 20_000))
        assertEquals(2, ReservePoolPolicy.targetCount(40, 256, 500))
        assertEquals(3, ReservePoolPolicy.targetCount(40, 256, 0)) // unknown bandwidth is middle-budget
        assertEquals(5, ReservePoolPolicy.targetCount(40, 256, 20_000))
    }
}
