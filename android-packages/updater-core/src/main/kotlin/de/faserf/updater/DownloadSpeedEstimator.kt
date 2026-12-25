// SPDX-License-Identifier: MIT
package de.faserf.updater

/** Snapshot of smoothed APK download progress metrics. */
data class DownloadMetrics(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long,
    val etaSeconds: Long?,
    val progressFraction: Float?,
    val shouldEmitUi: Boolean,
)

/**
 * Pure JVM EMA transfer-speed and ETA estimator modeled for smooth, jitter-free progress UI.
 * Samples rate every [sampleWindowMs] with 0.7/0.3 exponential smoothing and throttles UI updates
 * to [uiThrottleMs] (always emitting completion frames immediately).
 */
class DownloadSpeedEstimator(
    private val sampleWindowMs: Long = 500L,
    private val uiThrottleMs: Long = 200L,
    private val smoothingWeight: Double = 0.7,
) {
    private var lastUiUpdateMs = -1L
    private var sampleTimeMs = -1L
    private var sampleBytes = 0L
    private var smoothedRate = -1.0

    fun reset() {
        lastUiUpdateMs = -1L
        sampleTimeMs = -1L
        sampleBytes = 0L
        smoothedRate = -1.0
    }

    fun update(downloadedBytes: Long, reportedTotalBytes: Long, expectedTotalBytes: Long = 0L, nowMs: Long): DownloadMetrics {
        if (sampleTimeMs < 0L) {
            sampleTimeMs = nowMs
            sampleBytes = downloadedBytes
        } else {
            val elapsedMs = nowMs - sampleTimeMs
            if (elapsedMs >= sampleWindowMs && downloadedBytes >= sampleBytes) {
                val instant = (downloadedBytes - sampleBytes) * 1000.0 / elapsedMs.coerceAtLeast(1L)
                smoothedRate = if (smoothedRate < 0.0) {
                    instant
                } else {
                    smoothedRate * smoothingWeight + instant * (1.0 - smoothingWeight)
                }
                sampleTimeMs = nowMs
                sampleBytes = downloadedBytes
            }
        }

        val total = when {
            reportedTotalBytes > 0L -> reportedTotalBytes
            expectedTotalBytes > 0L -> expectedTotalBytes
            else -> -1L
        }
        val finished = total in 1L..downloadedBytes
        val emit = finished || lastUiUpdateMs < 0L || (nowMs - lastUiUpdateMs) >= uiThrottleMs
        if (emit) lastUiUpdateMs = nowMs

        val rate = smoothedRate.takeIf { it > 0.0 }?.toLong() ?: 0L
        val eta = if (rate > 0L && total > downloadedBytes) {
            ((total - downloadedBytes).toDouble() / rate.toDouble()).toLong().coerceAtLeast(1L)
        } else {
            null
        }
        val fraction = if (total > 0L) {
            (downloadedBytes.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            null
        }
        return DownloadMetrics(
            downloadedBytes = downloadedBytes,
            totalBytes = total,
            bytesPerSecond = rate,
            etaSeconds = eta,
            progressFraction = fraction,
            shouldEmitUi = emit,
        )
    }
}
