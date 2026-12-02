package com.myappvpn.service

/**
 * Pure, per-session detector for a possible one-way traffic stall. This is only a suspicion
 * signal: callers must run a tunnel probe and confirm the result before initiating failover.
 */
class TrafficStallDetector(
    private val minUploadBytesPerSecond: Long = MIN_UPLOAD_BPS,
    private val maxDownloadBytesPerSecond: Long = MAX_DOWNLOAD_BPS,
    private val confirmationWindowMs: Long = CONFIRMATION_WINDOW_MS,
) {
    private var suspiciousSinceMs: Long? = null
    private var emittedForEpisode = false

    /** Returns true once per episode after sustained upload with almost no download. */
    fun onSample(
        uploadBytesPerSecond: Long,
        downloadBytesPerSecond: Long,
        nowElapsedMs: Long,
        connected: Boolean = true,
    ): Boolean {
        if (!connected || uploadBytesPerSecond < minUploadBytesPerSecond ||
            downloadBytesPerSecond > maxDownloadBytesPerSecond
        ) {
            reset()
            return false
        }

        val since = suspiciousSinceMs ?: nowElapsedMs.also { suspiciousSinceMs = it }
        if (!emittedForEpisode && nowElapsedMs >= since && nowElapsedMs - since >= confirmationWindowMs) {
            emittedForEpisode = true
            return true
        }
        return false
    }

    fun reset() {
        suspiciousSinceMs = null
        emittedForEpisode = false
    }

    companion object {
        // Same order of magnitude as the reference's upload activity threshold, with a conservative
        // download floor and a longer window to avoid reacting to ordinary bursty browsing.
        const val MIN_UPLOAD_BPS = 1536L
        const val MAX_DOWNLOAD_BPS = 256L
        const val CONFIRMATION_WINDOW_MS = 12_000L
    }
}
