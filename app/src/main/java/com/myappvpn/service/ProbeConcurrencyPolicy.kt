package com.myappvpn.service

/** Limits concurrent temporary Xray processes according to the app's memory class. */
object ProbeConcurrencyPolicy {
    const val MAX_PARALLEL = 4

    fun limit(memoryClassMb: Int, configuredMax: Int = MAX_PARALLEL): Int {
        if (configuredMax <= 0) return 1
        val memoryLimit = when {
            memoryClassMb < 128 -> 2
            memoryClassMb < 192 -> 3
            else -> MAX_PARALLEL
        }
        return minOf(configuredMax, memoryLimit, MAX_PARALLEL).coerceAtLeast(1)
    }
}
