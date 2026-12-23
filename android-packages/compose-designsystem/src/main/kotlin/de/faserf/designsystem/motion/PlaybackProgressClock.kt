package de.faserf.designsystem.motion

import android.os.SystemClock

/**
 * Draw-phase monotonic playback progress clock (zero Compose snapshot writes, zero recompositions).
 */
class PlaybackProgressClock(
    initialPositionMs: Long = 0L,
    initialDurationMs: Long = 0L,
    initialSpeed: Float = 0f,
) {
    @Volatile var anchorPositionMs: Long = initialPositionMs
        private set
    @Volatile var anchorUptimeMs: Long = SystemClock.uptimeMillis()
        private set
    @Volatile var durationMs: Long = initialDurationMs
        private set
    @Volatile var speed: Float = initialSpeed
        private set

    fun update(positionMs: Long, durationMs: Long, isPlaying: Boolean, playbackSpeed: Float = 1f) {
        anchorPositionMs = positionMs.coerceAtLeast(0L)
        anchorUptimeMs = SystemClock.uptimeMillis()
        this.durationMs = durationMs.coerceAtLeast(0L)
        speed = if (isPlaying) playbackSpeed.coerceAtLeast(0f) else 0f
    }

    fun currentPositionMs(nowUptimeMs: Long = SystemClock.uptimeMillis()): Long {
        val elapsed = (nowUptimeMs - anchorUptimeMs).coerceAtLeast(0L)
        val extrapolated = anchorPositionMs + (elapsed * speed).toLong()
        return if (durationMs > 0L) extrapolated.coerceIn(0L, durationMs) else extrapolated.coerceAtLeast(0L)
    }

    fun fraction(nowUptimeMs: Long = SystemClock.uptimeMillis()): Float {
        if (durationMs <= 0L) return 0f
        return (currentPositionMs(nowUptimeMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
}
