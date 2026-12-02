package com.myappvpn.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FailoverSignalPolicyTest {
    @Test fun `traffic stall requires sustained upload and near-zero download`() {
        val detector = TrafficStallDetector(confirmationWindowMs = 5_000)
        assertFalse(detector.onSample(2_000, 10, 1_000))
        assertFalse(detector.onSample(2_000, 10, 5_999))
        assertTrue(detector.onSample(2_000, 10, 6_000))
        assertFalse("one suspicion per episode", detector.onSample(2_000, 10, 7_000))
    }

    @Test fun `traffic stall resets on idle, incoming data, or disconnected session`() {
        val detector = TrafficStallDetector(confirmationWindowMs = 2_000)
        assertFalse(detector.onSample(2_000, 10, 1_000))
        assertFalse(detector.onSample(0, 0, 2_000))
        assertFalse(detector.onSample(2_000, 10, 3_000))
        assertFalse(detector.onSample(2_000, 500, 4_000))
        assertFalse(detector.onSample(2_000, 10, 5_000))
        assertFalse(detector.onSample(2_000, 10, 7_000, connected = false))
        assertFalse(detector.onSample(2_000, 10, 8_000))
        assertTrue(detector.onSample(2_000, 10, 10_000))
    }

    @Test fun `physical internet distinguishes offline from limited and full`() {
        assertEquals(
            PhysicalInternetState.OFFLINE,
            PhysicalInternetPolicy.classify(false, false, false, 0, 2),
        )
        assertEquals(
            PhysicalInternetState.OFFLINE,
            PhysicalInternetPolicy.classify(true, false, false, 0, 2),
        )
        assertEquals(
            PhysicalInternetState.OFFLINE,
            PhysicalInternetPolicy.classify(true, true, false, 0, 2),
        )
        assertEquals(
            PhysicalInternetState.LIMITED,
            PhysicalInternetPolicy.classify(true, true, true, 0, 2),
        )
        assertEquals(
            PhysicalInternetState.LIMITED,
            PhysicalInternetPolicy.classify(true, true, true, 1, 2),
        )
        assertEquals(
            PhysicalInternetState.FULL,
            PhysicalInternetPolicy.classify(true, true, true, 2, 2),
        )
        assertFalse(PhysicalInternetPolicy.mayAttemptFailover(PhysicalInternetState.OFFLINE))
        assertTrue(PhysicalInternetPolicy.mayAttemptFailover(PhysicalInternetState.LIMITED))
        assertTrue(PhysicalInternetPolicy.mayAttemptFailover(PhysicalInternetState.FULL))
    }
}
