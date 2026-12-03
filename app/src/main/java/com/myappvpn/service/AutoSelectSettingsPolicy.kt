package com.myappvpn.service

/** Safe bounds for the small set of user-facing Auto Select controls. */
object AutoSelectSettingsPolicy {
    const val DEFAULT_CANDIDATES = 12
    const val MIN_CANDIDATES = 4
    const val MAX_CANDIDATES = 16
    const val DEFAULT_PARALLELISM = 3
    const val MIN_PARALLELISM = 1
    const val MAX_PARALLELISM = 4
    const val DEFAULT_SCAN_MINUTES = 10
    const val DEFAULT_ACTIVE_CHECK_SECONDS = 30
    const val DEFAULT_SWITCH_MARGIN_PERCENT = 30
    const val DEFAULT_RESERVE_SIZE = 3
    const val DEFAULT_SCAN_LIMIT = 1000

    private val scanMinutesOptions = setOf(5, 10, 20, 30)
    private val activeCheckOptions = setOf(15, 30, 60, 120)
    private val marginOptions = setOf(15, 30, 50)
    private val reserveOptions = setOf(3, 5, 8)
    private val scanLimitOptions = setOf(100, 300, 500, 1000)

    fun scanMinutes(value: Int) = value.takeIf { it in scanMinutesOptions } ?: DEFAULT_SCAN_MINUTES
    fun activeCheckSeconds(value: Int) = value.takeIf { it in activeCheckOptions } ?: DEFAULT_ACTIVE_CHECK_SECONDS
    fun switchMarginPercent(value: Int) = value.takeIf { it in marginOptions } ?: DEFAULT_SWITCH_MARGIN_PERCENT
    fun reserveSize(value: Int) = value.takeIf { it in reserveOptions } ?: DEFAULT_RESERVE_SIZE
    fun scanLimit(value: Int) = value.takeIf { it in scanLimitOptions } ?: DEFAULT_SCAN_LIMIT

    fun candidates(value: Int): Int = value.coerceIn(MIN_CANDIDATES, MAX_CANDIDATES)

    fun parallelism(value: Int): Int = value.coerceIn(MIN_PARALLELISM, MAX_PARALLELISM)

    /** Enforces the same memory-class cap used by XrayMicroTest's process semaphore. */
    fun effectiveParallelism(value: Int, memoryClassMb: Int): Int =
        ProbeConcurrencyPolicy.limit(memoryClassMb, parallelism(value))
}
