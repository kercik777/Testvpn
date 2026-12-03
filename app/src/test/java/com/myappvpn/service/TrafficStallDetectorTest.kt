package com.myappvpn.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficStallDetectorTest {

    @Test fun `sustained upload with almost no download emits once per episode`() {
        val detector = TrafficStallDetector(confirmationWindowMs = 5_000)
        assertFalse(detector.onSample(2_000, 10, 1_000))
        assertFalse(detector.onSample(2_000, 10, 5_999))
        assertTrue(detector.onSample(2_000, 10, 6_000))
        assertFalse(detector.onSample(2_000, 10, 20_000))
    }

    @Test fun `exact thresholds count as suspicious`() {
        val detector = TrafficStallDetector(confirmationWindowMs = 1_000)
        assertFalse(detector.onSample(TrafficStallDetector.MIN_UPLOAD_BPS, TrafficStallDetector.MAX_DOWNLOAD_BPS, 100))
        assertTrue(detector.onSample(TrafficStallDetector.MIN_UPLOAD_BPS, TrafficStallDetector.MAX_DOWNLOAD_BPS, 1_100))
    }

    @Test fun `below upload threshold or real download resets the episode`() {
        val detector = TrafficStallDetector(confirmationWindowMs = 1_000)
        assertFalse(detector.onSample(2_000, 10, 0))
        assertFalse(detector.onSample(100, 10, 500))
        assertFalse(detector.onSample(2_000, 10, 1_500))
        assertFalse(detector.onSample(2_000, 10_000, 2_000))
        assertFalse(detector.onSample(2_000, 10, 2_500))
        assertTrue(detector.onSample(2_000, 10, 3_500))
    }

    @Test fun `a disconnected sample resets and cannot emit`() {
        val detector = TrafficStallDetector(confirmationWindowMs = 1_000)
        assertFalse(detector.onSample(2_000, 10, 0))
        assertFalse(detector.onSample(2_000, 10, 2_000, connected = false))
        assertFalse(detector.onSample(2_000, 10, 2_500))
        assertTrue(detector.onSample(2_000, 10, 3_500))
    }

    @Test fun `manual reset starts a new episode that can emit again`() {
        val detector = TrafficStallDetector(confirmationWindowMs = 1_000)
        assertFalse(detector.onSample(2_000, 10, 0))
        assertTrue(detector.onSample(2_000, 10, 1_000))
        detector.reset()
        assertFalse(detector.onSample(2_000, 10, 2_000))
        assertTrue(detector.onSample(2_000, 10, 3_000))
    }

    @Test fun `backwards clock does not emit early`() {
        val detector = TrafficStallDetector(confirmationWindowMs = 1_000)
        assertFalse(detector.onSample(2_000, 10, 5_000))
        assertFalse(detector.onSample(2_000, 10, 4_000))
        assertTrue(detector.onSample(2_000, 10, 6_000))
    }
}
