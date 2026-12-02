package com.myappvpn.service

import org.junit.Assert.assertEquals
import org.junit.Test

class ProbeConcurrencyPolicyTest {
    @Test fun `low memory class reduces temporary Xray concurrency`() {
        assertEquals(2, ProbeConcurrencyPolicy.limit(96))
        assertEquals(3, ProbeConcurrencyPolicy.limit(160))
        assertEquals(4, ProbeConcurrencyPolicy.limit(256))
    }

    @Test fun `configured and global caps are always respected`() {
        assertEquals(1, ProbeConcurrencyPolicy.limit(256, configuredMax = 1))
        assertEquals(3, ProbeConcurrencyPolicy.limit(256, configuredMax = 3))
        assertEquals(4, ProbeConcurrencyPolicy.limit(512, configuredMax = 12))
        assertEquals(1, ProbeConcurrencyPolicy.limit(256, configuredMax = 0))
    }
}
