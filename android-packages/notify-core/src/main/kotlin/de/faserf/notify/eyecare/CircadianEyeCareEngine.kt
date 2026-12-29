// SPDX-License-Identifier: MIT
package de.faserf.notify.eyecare

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-JVM configuration for opt-in circadian eye-care (all booleans default to `false`).
 * Supports customizable schedules (`ha_sun` or `manual`), per-stage Kelvin, dim %, and transitions.
 */
data class EyeCareConfig(
    val enabled: Boolean = false,
    val profile: String = PROFILE_CIRCADIAN_3STAGE,
    val cinemaPauseUntilMs: Long = 0L,
    val windDownEnabled: Boolean = false,
    val readingComfortEnabled: Boolean = false,
    val scheduleMode: String = SCHEDULE_HA_SUN,
    val dayStartMin: Int = 7 * 60,
    val eveningStartMin: Int = 18 * 60 + 30,
    val nightStartMin: Int = 21 * 60 + 30,
    val windDownStartMin: Int = 23 * 60 + 30,
    val morningEndMin: Int = 6 * 60 + 30,
    val eveningKelvin: Int = CircadianEyeCareEngine.STAGE1_KELVIN,
    val nightKelvin: Int = CircadianEyeCareEngine.STAGE2_KELVIN,
    val windDownKelvin: Int = CircadianEyeCareEngine.STAGE3_KELVIN,
    val nightDimFraction: Float = 0.12f,
    val windDownDimFraction: Float = 0.25f,
    val transitionMinutes: Int = CircadianEyeCareEngine.TRANSITION_MINUTES,
    val customFixedKelvin: Int = 3200,
    val customFixedDimFraction: Float = 0.06f,
) {
    companion object {
        const val PROFILE_CIRCADIAN_3STAGE = "circadian_3stage"
        const val PROFILE_FIXED_EVENING = "fixed_evening"
        const val PROFILE_ALL_DAY_MILD = "all_day_mild"
        const val PROFILE_CUSTOM = "custom"
        const val SCHEDULE_HA_SUN = "ha_sun"
        const val SCHEDULE_MANUAL = "manual"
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
 * Computes a smooth circadian eye-care curve with configurable linear transitions
 * so TV, Phone, Desktop, and Web screens warm up gradually without abrupt jumps.
 */
object CircadianEyeCareEngine {
    const val DAY_KELVIN = 6500
    const val STAGE1_KELVIN = 3800
    const val STAGE2_KELVIN = 3000
    const val STAGE3_KELVIN = 2400
    const val TRANSITION_MINUTES = 20

    fun evaluate(
        config: EyeCareConfig,
        hour: Int,
        minute: Int,
        nowMs: Long,
        isDarkOutside: Boolean? = null,
        maxOverlayAlpha: Float = 0.72f,
        sunsetMinuteOfDay: Int? = null,
    ): CircadianTargetState {
        if (!config.enabled) return CircadianTargetState.INACTIVE
        if (config.cinemaPauseUntilMs > nowMs) {
            return CircadianTargetState.INACTIVE.copy(
                cinemaPaused = true,
                stageLabel = "cinema_pause",
            )
        }

        val m = (hour.coerceIn(0, 23) * 60) + minute.coerceIn(0, 59)
        val dayStart = config.dayStartMin.coerceIn(240, 660)
        val morningEnd = config.morningEndMin.coerceIn(240, minOf(dayStart, 600))
        val nightStart = config.nightStartMin.coerceIn(1080, 1410)
        val windDownStart = config.windDownStartMin.coerceIn(nightStart, 1439)
        val transition = config.transitionMinutes.coerceIn(0, 60)
        val evK = config.eveningKelvin.coerceIn(1800, DAY_KELVIN)
        val nightK = config.nightKelvin.coerceIn(1800, DAY_KELVIN)
        val wdK = config.windDownKelvin.coerceIn(1800, DAY_KELVIN)
        val nightDim = config.nightDimFraction.coerceIn(0f, 0.55f)
        val wdDim = config.windDownDimFraction.coerceIn(0f, 0.55f)

        if (config.profile == EyeCareConfig.PROFILE_FIXED_EVENING) {
            val fixedStart = if (config.scheduleMode == EyeCareConfig.SCHEDULE_HA_SUN && sunsetMinuteOfDay != null) {
                sunsetMinuteOfDay.coerceIn(900, 1320)
            } else {
                20 * 60 + 30
            }
            val isEvening = m >= fixedStart || m < morningEnd
            if (!isEvening) return CircadianTargetState.INACTIVE.copy(stageLabel = "day")
            val kelvin = config.customFixedKelvin.coerceIn(1800, DAY_KELVIN)
            val dim = config.customFixedDimFraction.coerceIn(0f, 0.55f)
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

        val configuredEveningStart = if (config.scheduleMode == EyeCareConfig.SCHEDULE_HA_SUN && sunsetMinuteOfDay != null) {
            sunsetMinuteOfDay.coerceIn(900, nightStart - 1)
        } else {
            config.eveningStartMin.coerceIn(900, nightStart - 1)
        }
        val stage1Start = if (config.scheduleMode == EyeCareConfig.SCHEDULE_HA_SUN && isDarkOutside == true && m in 15 * 60 until nightStart) {
            minOf(m, configuredEveningStart)
        } else {
            configuredEveningStart
        }

        val baseDayK = if (config.profile == EyeCareConfig.PROFILE_ALL_DAY_MILD) 5000 else DAY_KELVIN
        val baseDayDim = if (config.profile == EyeCareConfig.PROFILE_ALL_DAY_MILD) 0.02f else 0f
        val endK = if (config.windDownEnabled) wdK else nightK
        val endDim = if (config.windDownEnabled) wdDim else maxOf(nightDim, 0.16f).coerceAtMost(0.55f)

        val target: Triple<Int, Float, String> = when {
            m in dayStart until stage1Start -> {
                if (config.profile == EyeCareConfig.PROFILE_ALL_DAY_MILD) {
                    Triple(baseDayK, baseDayDim, "day_mild")
                } else {
                    Triple(DAY_KELVIN, 0f, "day")
                }
            }
            transition > 0 && m in stage1Start until (stage1Start + transition) && isDarkOutside != true -> {
                val t = (m - stage1Start).toFloat() / transition
                Triple(lerpInt(baseDayK, evK, t), lerpFloat(baseDayDim, 0f, t), "evening_transition")
            }
            m in stage1Start until nightStart -> {
                Triple(evK, 0f, "evening_warm")
            }
            transition > 0 && m in nightStart until (nightStart + transition) -> {
                val t = (m - nightStart).toFloat() / transition
                Triple(lerpInt(evK, nightK, t), lerpFloat(0f, nightDim, t), "night_transition")
            }
            m in nightStart until windDownStart -> {
                Triple(nightK, nightDim, "night_comfort")
            }
            transition > 0 && m in windDownStart until (windDownStart + transition) -> {
                val t = (m - windDownStart).toFloat() / transition
                Triple(lerpInt(nightK, endK, t), lerpFloat(nightDim, endDim, t), "wind_down_transition")
            }
            m >= windDownStart || m < morningEnd -> {
                Triple(endK, endDim, if (config.windDownEnabled) "wind_down" else "night_comfort")
            }
            else -> {
                val span = (dayStart - morningEnd).coerceAtLeast(1)
                val t = (m - morningEnd).toFloat() / span
                Triple(lerpInt(endK, baseDayK, t), lerpFloat(endDim, baseDayDim, t), "dawn_fade")
            }
        }

        val (kelvin, extraDim, stage) = target
        val isLateNight = m >= nightStart || m < morningEnd
        val isWindDown = config.windDownEnabled && (m >= windDownStart || m < morningEnd)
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
