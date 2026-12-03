package com.myappvpn.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicalInternetPolicyTest {

    @Test fun `no physical network means offline and failover is blocked`() {
        assertEquals(
            PhysicalInternetState.OFFLINE,
            PhysicalInternetPolicy.classify(false, true, true, 2, 2),
        )
        assertFalse(PhysicalInternetPolicy.mayAttemptFailover(PhysicalInternetState.OFFLINE))
    }

    @Test fun `network without internet capability is offline`() {
        assertEquals(
            PhysicalInternetState.OFFLINE,
            PhysicalInternetPolicy.classify(true, false, true, 2, 2),
        )
    }

    @Test fun `a check set with no endpoints cannot prove connectivity`() {
        assertEquals(
            PhysicalInternetState.OFFLINE,
            PhysicalInternetPolicy.classify(true, true, true, 0, 0),
        )
    }

    @Test fun `all endpoints passing is full connectivity`() {
        assertEquals(
            PhysicalInternetState.FULL,
            PhysicalInternetPolicy.classify(true, true, false, 3, 3),
        )
        assertTrue(PhysicalInternetPolicy.mayAttemptFailover(PhysicalInternetState.FULL))
    }

    @Test fun `partial success or a validated network is limited but failover may proceed`() {
        assertEquals(
            PhysicalInternetState.LIMITED,
            PhysicalInternetPolicy.classify(true, true, false, 1, 3),
        )
        assertEquals(
            PhysicalInternetState.LIMITED,
            PhysicalInternetPolicy.classify(true, true, true, 0, 3),
        )
        assertTrue(PhysicalInternetPolicy.mayAttemptFailover(PhysicalInternetState.LIMITED))
    }

    @Test fun `present but unvalidated network with zero passing endpoints is offline`() {
        assertEquals(
            PhysicalInternetState.OFFLINE,
            PhysicalInternetPolicy.classify(true, true, false, 0, 3),
        )
    }

    @Test fun `success counts are clamped to the endpoint range`() {
        assertEquals(
            PhysicalInternetState.FULL,
            PhysicalInternetPolicy.classify(true, true, false, 99, 3),
        )
        assertEquals(
            PhysicalInternetState.OFFLINE,
            PhysicalInternetPolicy.classify(true, true, false, -5, 3),
        )
    }
}
