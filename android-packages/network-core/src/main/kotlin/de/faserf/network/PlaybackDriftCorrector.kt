// SPDX-License-Identifier: MIT
package de.faserf.network

import kotlin.math.abs

/** Pure-JVM playback drift correction decision shared by Together rooms and Watch Party v2. */
sealed interface PlaybackDriftAction {
    data object InSync : PlaybackDriftAction
    data class RateNudge(val playbackSpeed: Float) : PlaybackDriftAction
    data class HardSeek(val targetPositionMs: Long) : PlaybackDriftAction
}

/**
 * Shared proportional playback drift corrector:
 * - `|drift| < deadbandMs` -> [PlaybackDriftAction.InSync]
 * - `deadbandMs <= |drift| <= hardSeekMs` -> proportional [PlaybackDriftAction.RateNudge]
 * - `|drift| > hardSeekMs` -> [PlaybackDriftAction.HardSeek]
 */
object PlaybackDriftCorrector {
    const val DEFAULT_DEADBAND_MS: Long = 25L
    const val DEFAULT_HARD_SEEK_MS: Long = 400L
    const val DEFAULT_MAX_NUDGE: Float = 0.01f

    fun correctDrift(
        localPositionMs: Long,
        targetPositionMs: Long,
        deadbandMs: Long = DEFAULT_DEADBAND_MS,
        hardSeekMs: Long = DEFAULT_HARD_SEEK_MS,
        maxNudge: Float = DEFAULT_MAX_NUDGE,
    ): PlaybackDriftAction {
        val driftMs = targetPositionMs - localPositionMs
        val absDrift = abs(driftMs)
        return when {
            absDrift < deadbandMs -> PlaybackDriftAction.InSync
            absDrift > hardSeekMs -> PlaybackDriftAction.HardSeek(targetPositionMs.coerceAtLeast(0L))
            else -> {
                val safeRange = hardSeekMs.coerceAtLeast(1L).toFloat()
                val frac = (driftMs.toFloat() / safeRange).coerceIn(-1f, 1f)
                val speed = (1.0f + frac * maxNudge).coerceIn(1.0f - maxNudge, 1.0f + maxNudge)
                PlaybackDriftAction.RateNudge(speed)
            }
        }
    }
}
