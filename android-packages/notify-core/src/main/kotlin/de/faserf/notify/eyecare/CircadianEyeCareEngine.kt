// SPDX-License-Identifier: MIT
package de.faserf.notify.eyecare

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-JVM configuration for opt-in circadian eye-care (all booleans default to `false`).
 */
data class EyeCareConfig(
    val enabled: Boolean = false,
    val profile: String = PROFILE_CIRCADIAN_3STAGE,
    val cinemaPauseUntilMs: Long = 0L,
    val windDownEnabled: Boolean = false,
    val readingComfortEnabled: Boolean = false,
) {
    companion object {
        const val PROFILE_CIRCADIAN_3STAGE = "circadian_3stage"
        const val PROFILE_FIXED_EVENING = "fixed_evening"
        const val PROFILE_ALL_DAY_MILD = "all_day_mild"
        const val CINEMA_PAUSE_DURATION_MS = 2L * 3_600_000L
    }
}

data class CircadianTargetState(
    val active: Boolean,
    val cinemaPaused: Boolean,
    val kelvin: Int,
    val extraDimFraction: Float,
    val desaturationFraction: Float,
    val grayscaleRequested: Boolean,
    val readingScaleMultiplier: Float,
    val overlayArgb: Int,
    val stageLabel: String,
) {
    companion object {
        val INACTIVE = CircadianTargetState(
            active = false,
            cinemaPaused = false,
            kelvin = 6500,
            extraDimFraction = 0f,
            desaturationFraction = 0f,
            grayscaleRequested = false,
            readingScaleMultiplier = 1.0f,
            overlayArgb = 0,
            stageLabel = "off",
        )
    }
}

/**
 * Computes a smooth 3-stage circadian eye-care curve with 20-minute linear transitions
 * so TV and phone screens warm up gradually without abrupt brightness or color jumps.
 *
 * Stages (default `circadian_3stage`):
 * - Day (`07:00` .. sunset / `18:30`): neutral `6500K`, `0%` dim
 * - Stage 1 (sunset .. `21:30`): `3800K`, `0%` dim (preserves natural movie colors)
 * - Stage 2 (`21:30` .. `23:30`): `3000K`, `12%` extra dim, optional `+10%` reading comfort
 * - Stage 3 (`23:30` .. `06:30`): `2400K`, `25%` extra dim, optional `35%` desat / grayscale
 */
object CircadianEyeCareEngine {
    const val DAY_KELVIN = 6500
    const val STAGE1_KELVIN = 3800
    const val STAGE2_KELVIN = 3000
    const val STAGE3_KELVIN = 2400
    const val TRANSITION_MINUTES = 20

    private const val DAY_START_MIN = 7 * 60 // 07:00
    private const val MORNING_END_MIN = 6 * 60 + 30 // 06:30
    private const val DEFAULT_SUNSET_MIN = 18 * 60 + 30 // 18:30
    private const val STAGE2_START_MIN = 21 * 60 + 30 // 21:30
    private const val STAGE3_START_MIN = 23 * 60 + 30 // 23:30

    fun evaluate(
        config: EyeCareConfig,
        hour: Int,
        minute: Int,
        nowMs: Long,
        isDarkOutside: Boolean? = null,
        maxOverlayAlpha: Float = 0.72f,
    ): CircadianTargetState {
        if (!config.enabled) return CircadianTargetState.INACTIVE
        if (config.cinemaPauseUntilMs > nowMs) {
            return CircadianTargetState.INACTIVE.copy(
                cinemaPaused = true,
                stageLabel = "cinema_pause",
            )
        }

        val m = (hour.coerceIn(0, 23) * 60) + minute.coerceIn(0, 59)
        if (config.profile == EyeCareConfig.PROFILE_FIXED_EVENING) {
            val isEvening = m >= 20 * 60 + 30 || m < MORNING_END_MIN
            if (!isEvening) return CircadianTargetState.INACTIVE.copy(stageLabel = "day")
            val kelvin = 3200
            val dim = 0.06f
            return CircadianTargetState(
                active = true,
                cinemaPaused = false,
                kelvin = kelvin,
                extraDimFraction = dim,
                desaturationFraction = 0f,
                grayscaleRequested = false,
                readingScaleMultiplier = if (config.readingComfortEnabled) 1.08f else 1.0f,
                overlayArgb = computeOverlayArgb(kelvin, dim, maxOverlayAlpha),
                stageLabel = "fixed_evening",
            )
        }

        val stage1Start = if (isDarkOutside == true && m in 15 * 60 until STAGE2_START_MIN) {
            minOf(m, DEFAULT_SUNSET_MIN)
        } else {
            DEFAULT_SUNSET_MIN
        }

        val target: Triple<Int, Float, String> = when {
            m in DAY_START_MIN until stage1Start -> {
                if (config.profile == EyeCareConfig.PROFILE_ALL_DAY_MILD) {
                    Triple(5000, 0.02f, "day_mild")
                } else {
                    Triple(DAY_KELVIN, 0f, "day")
                }
            }
            m in stage1Start until (stage1Start + TRANSITION_MINUTES) && isDarkOutside != true -> {
                val t = (m - stage1Start).toFloat() / TRANSITION_MINUTES
                val baseK = if (config.profile == EyeCareConfig.PROFILE_ALL_DAY_MILD) 5000 else DAY_KELVIN
                Triple(lerpInt(baseK, STAGE1_KELVIN, t), 0f, "evening_transition")
            }
            m in stage1Start until STAGE2_START_MIN -> {
                Triple(STAGE1_KELVIN, 0f, "evening_warm")
            }
            m in STAGE2_START_MIN until (STAGE2_START_MIN + TRANSITION_MINUTES) -> {
                val t = (m - STAGE2_START_MIN).toFloat() / TRANSITION_MINUTES
                Triple(lerpInt(STAGE1_KELVIN, STAGE2_KELVIN, t), lerpFloat(0f, 0.12f, t), "night_transition")
            }
            m in STAGE2_START_MIN until STAGE3_START_MIN -> {
                Triple(STAGE2_KELVIN, 0.12f, "night_comfort")
            }
            m in STAGE3_START_MIN until (STAGE3_START_MIN + TRANSITION_MINUTES) -> {
                val t = (m - STAGE3_START_MIN).toFloat() / TRANSITION_MINUTES
                val endK = if (config.windDownEnabled) STAGE3_KELVIN else STAGE2_KELVIN
                val endDim = if (config.windDownEnabled) 0.25f else 0.16f
                Triple(lerpInt(STAGE2_KELVIN, endK, t), lerpFloat(0.12f, endDim, t), "wind_down_transition")
            }
            m >= STAGE3_START_MIN || m < MORNING_END_MIN -> {
                val endK = if (config.windDownEnabled) STAGE3_KELVIN else STAGE2_KELVIN
                val endDim = if (config.windDownEnabled) 0.25f else 0.16f
                Triple(endK, endDim, if (config.windDownEnabled) "wind_down" else "night_comfort")
            }
            else -> {
                // Smooth dawn fade from 06:30 to 07:00
                val span = (DAY_START_MIN - MORNING_END_MIN).coerceAtLeast(1)
                val t = (m - MORNING_END_MIN).toFloat() / span
                val startK = if (config.windDownEnabled) STAGE3_KELVIN else STAGE2_KELVIN
                val endK = if (config.profile == EyeCareConfig.PROFILE_ALL_DAY_MILD) 5000 else DAY_KELVIN
                val startDim = if (config.windDownEnabled) 0.25f else 0.16f
                Triple(lerpInt(startK, endK, t), lerpFloat(startDim, 0f, t), "dawn_fade")
            }
        }

        val (kelvin, extraDim, stage) = target
        val isLateNight = m >= STAGE2_START_MIN || m < MORNING_END_MIN
        val isWindDown = config.windDownEnabled && (m >= STAGE3_START_MIN || m < MORNING_END_MIN)
        val desat = if (isWindDown) 0.35f else 0f
        val readingScale = if (config.readingComfortEnabled && isLateNight) 1.10f else 1.0f
        val active = kelvin < DAY_KELVIN - 100 || extraDim > 0.005f || desat > 0f
        val argb = if (active) computeOverlayArgb(kelvin, extraDim, maxOverlayAlpha) else 0

        return CircadianTargetState(
            active = active,
            cinemaPaused = false,
            kelvin = kelvin.coerceIn(1800, DAY_KELVIN),
            extraDimFraction = extraDim.coerceIn(0f, 0.55f),
            desaturationFraction = desat,
            grayscaleRequested = isWindDown,
            readingScaleMultiplier = readingScale,
            overlayArgb = argb,
            stageLabel = stage,
        )
    }

    /** Tanner-Helland approximation returning packed RGB (0xRRGGBB). */
    fun kelvinToRgb(kelvin: Int): Int {
        val temp = kelvin.coerceIn(1500, 10000) / 100.0
        val r = if (temp <= 66.0) 255.0 else 329.698727446 * (temp - 60.0).pow(-0.1332047592)
        val g = if (temp <= 66.0) {
            99.4708025861 * ln(temp) - 161.1195681661
        } else {
            288.1221695283 * (temp - 60.0).pow(-0.0755148492)
        }
        val b = when {
            temp >= 66.0 -> 255.0
            temp <= 19.0 -> 0.0
            else -> 138.5177312231 * ln(temp - 10.0) - 305.0447927307
        }
        val ri = r.roundToInt().coerceIn(0, 255)
        val gi = g.roundToInt().coerceIn(0, 255)
        val bi = b.roundToInt().coerceIn(0, 255)
        return (ri shl 16) or (gi shl 8) or bi
    }

    /**
     * Combines warm amber color-temperature tinting with extra dimming into one safe ARGB layer.
     * On Android 12+ callers should pass `maxOverlayAlpha <= 0.72f` to preserve touch passthrough.
     */
    fun computeOverlayArgb(kelvin: Int, extraDimFraction: Float, maxOverlayAlpha: Float = 0.72f): Int {
        val clampedK = kelvin.coerceIn(1800, DAY_KELVIN)
        val warmth = ((DAY_KELVIN - clampedK).toFloat() / (DAY_KELVIN - 1800f)).coerceIn(0f, 1f)
        val dim = extraDimFraction.coerceIn(0f, 0.55f)
        val warmAlpha = warmth * 0.28f
        val totalAlpha = (1f - (1f - warmAlpha) * (1f - dim)).coerceIn(0f, maxOverlayAlpha.coerceIn(0.1f, 0.85f))
        if (totalAlpha <= 0.004f) return 0

        val rgb = kelvinToRgb(clampedK)
        val wr = (rgb ushr 16) and 0xFF
        val wg = (rgb ushr 8) and 0xFF
        val wb = rgb and 0xFF
        // Blend warm hue toward deep black proportionally to extra-dim so shadows stay clean.
        val dimWeight = if (totalAlpha > 0f) (dim / totalAlpha).coerceIn(0f, 0.85f) else 0f
        val r = (wr * (1f - dimWeight)).roundToInt().coerceIn(0, 255)
        val g = (wg * (1f - dimWeight)).roundToInt().coerceIn(0, 255)
        val b = (wb * (1f - dimWeight)).roundToInt().coerceIn(0, 255)
        val a = (totalAlpha * 255f).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun lerpInt(a: Int, b: Int, t: Float): Int = (a + (b - a) * t.coerceIn(0f, 1f)).roundToInt()
    private fun lerpFloat(a: Float, b: Float, t: Float): Float = a + (b - a) * t.coerceIn(0f, 1f)
}
