package com.myappvpn.service

/** Safe bounds for the small set of user-facing Auto Select controls. */
object AutoSelectSettingsPolicy {
    const val DEFAULT_CANDIDATES = 12
    const val MIN_CANDIDATES = 4
    const val MAX_CANDIDATES = 16
    const val DEFAULT_PARALLELISM = 3
    const val MIN_PARALLELISM = 1
    const val MAX_PARALLELISM = 4

    fun candidates(value: Int): Int = value.coerceIn(MIN_CANDIDATES, MAX_CANDIDATES)

    fun parallelism(value: Int): Int = value.coerceIn(MIN_PARALLELISM, MAX_PARALLELISM)

    /** Enforces the same memory-class cap used by XrayMicroTest's process semaphore. */
    fun effectiveParallelism(value: Int, memoryClassMb: Int): Int =
        ProbeConcurrencyPolicy.limit(memoryClassMb, parallelism(value))
}
