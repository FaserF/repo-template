// SPDX-License-Identifier: MIT
package de.faserf.agy.mascot

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Exact RGB hex palette and choreography math ported 1:1 from
 * `packages/faserf-agy-theme/scripts/scene-svg.mjs`.
 */
data class ZeroGTimePalette(
    val bgHex: Long,
    val meshAHex: Long,
    val meshBHex: Long,
    val meshCHex: Long,
    val showMoon: Boolean,
    val showStars: Boolean,
)

data class ZeroGSeasonAccent(
    val accentHex: Long,
    val secondaryHex: Long,
    val propHex: Long,
)

data class CubePhase(
    val yOffset: Float,
    val rotationDeg: Float,
    val alpha: Float,
)

data class MascotPose(
    val patrolX: Float,
    val patrolY: Float,
    val patrolRotDeg: Float,
    val bobY: Float,
    val scaleX: Float,
    val scaleY: Float,
    val finLeftDeg: Float,
    val finRightDeg: Float,
    val eyeOffsetX: Float,
    val eyeScaleY: Float,
    val haloAngleDeg: Float,
    val cube1: CubePhase,
    val cube2: CubePhase,
    val cube3: CubePhase,
)

enum class MascotMood(val wire: String) {
    HAPPY("happy"),
    FOCUSED("focused"),
    VIBING_MUSIC("vibing_music"),
    SLEEPY_CINEMA("sleepy_cinema"),
    ALERT_AGENT("alert_agent"),
    SULKY("sulky"),
}

enum class MascotReaction {
    NONE,
    PET,
    FEED,
    LEVEL_UP,
    TAP,
}

object ZeroGSceneMath {
    const val PRIMARY_HEX = 0xFF3B5BDBL
    const val LINK_HEX = 0xFF6D8DFFL
    const val CODE_FG_HEX = 0xFF56B6C2L
    const val CARD_HEX = 0xFF0E1422L
    const val FG_HEX = 0xFFEEF2F9L
    const val BLUSH_HEX = 0xFFF472B6L
    const val VISOR_HEX = 0xFF040812L
    const val SULKY_TINT_HEX = 0xFFFB7185L
    const val ALERT_TINT_HEX = 0xFFFBBF24L

    fun timePalette(time: ZeroGTimeOfDay): ZeroGTimePalette = when (time) {
        ZeroGTimeOfDay.DAWN -> ZeroGTimePalette(0xFF080C18L, 0xFF3B5BDBL, 0xFFC084FCL, 0xFFF59E8BL, false, false)
        ZeroGTimeOfDay.DAY -> ZeroGTimePalette(0xFF070B14L, 0xFF3B5BDBL, 0xFF56B6C2L, 0xFF7C5CFFL, false, false)
        ZeroGTimeOfDay.DUSK -> ZeroGTimePalette(0xFF090A16L, 0xFF3B5BDBL, 0xFFF59E6BL, 0xFFA855F7L, true, true)
        ZeroGTimeOfDay.NIGHT -> ZeroGTimePalette(0xFF040710L, 0xFF2541B2L, 0xFF38BDF8L, 0xFF6D28D9L, true, true)
    }

    fun seasonAccent(season: ZeroGSeason): ZeroGSeasonAccent = when (season) {
        ZeroGSeason.WINTER -> ZeroGSeasonAccent(0xFF7DD3FCL, 0xFF3B5BDBL, 0xFF60A5FAL)
        ZeroGSeason.SPRING -> ZeroGSeasonAccent(0xFFF9A8D4L, 0xFF86EFACL, 0xFFF472B6L)
        ZeroGSeason.SUMMER -> ZeroGSeasonAccent(0xFFFCD34DL, 0xFF38BDF8L, 0xFFF59E0BL)
        ZeroGSeason.AUTUMN -> ZeroGSeasonAccent(0xFFFB923CL, 0xFFD97706L, 0xFFEA580CL)
    }

    fun computePose(
        elapsedSec: Float,
        mood: MascotMood = MascotMood.HAPPY,
        reducedMotion: Boolean = false,
        patrolAmplitude: Float = 1f,
    ): MascotPose {
        if (reducedMotion) {
            return MascotPose(
                patrolX = 0f, patrolY = 0f, patrolRotDeg = 0f,
                bobY = 0f, scaleX = 1f, scaleY = 1f,
                finLeftDeg = if (mood == MascotMood.SULKY) 18f else -14f,
                finRightDeg = if (mood == MascotMood.SULKY) -18f else 14f,
                eyeOffsetX = if (mood == MascotMood.SULKY) -3.5f else 0f,
                eyeScaleY = if (mood == MascotMood.SLEEPY_CINEMA) 0.16f else 1f,
                haloAngleDeg = 0f,
                cube1 = CubePhase(0f, 15f, 0.7f),
                cube2 = CubePhase(-8f, 45f, 0.75f),
                cube3 = CubePhase(10f, 90f, 0.65f),
            )
        }

        val twoPi = (2.0 * PI).toFloat()
        val pPhase = ((elapsedSec % 20f) / 20f) * twoPi
        val patrolX = (sin(pPhase) * 18f + sin(pPhase * 2f) * 6f) * patrolAmplitude
        val patrolY = (cos(pPhase * 2f) * 6f) * patrolAmplitude
        val patrolRot = (sin(pPhase) * 7f) * patrolAmplitude

        val bobSpeed = when (mood) {
            MascotMood.VIBING_MUSIC -> 2.1f
            MascotMood.SLEEPY_CINEMA -> 6.8f
            MascotMood.ALERT_AGENT -> 1.8f
            MascotMood.SULKY -> 6.0f
            else -> 4.2f
        }
        val bPhase = ((elapsedSec % bobSpeed) / bobSpeed) * twoPi
        val bobAmp = when (mood) {
            MascotMood.VIBING_MUSIC -> 12f
            MascotMood.SLEEPY_CINEMA -> 4f
            MascotMood.SULKY -> 3f
            else -> 8f
        }
        val bobY = -sin(bPhase) * bobAmp
        val stretch = sin(bPhase) * if (mood == MascotMood.VIBING_MUSIC) 0.055f else 0.03f

        val finSpeed = when (mood) {
            MascotMood.VIBING_MUSIC -> 0.9f
            MascotMood.ALERT_AGENT -> 0.75f
            MascotMood.SLEEPY_CINEMA -> 5.0f
            else -> 2.1f
        }
        val finWave = (sin(((elapsedSec % finSpeed) / finSpeed) * twoPi) + 1f) * 0.5f
        val finL = when (mood) {
            MascotMood.SULKY -> 20f + finWave * 4f
            MascotMood.SLEEPY_CINEMA -> -2f - finWave * 6f
            else -> -8f - finWave * 30f
        }
        val finR = when (mood) {
            MascotMood.SULKY -> -20f - finWave * 4f
            MascotMood.SLEEPY_CINEMA -> 2f + finWave * 6f
            else -> 8f + finWave * 30f
        }

        val eyeT = (elapsedSec % 6.4f) / 6.4f
        val blink = if (mood == MascotMood.SLEEPY_CINEMA) {
            0.14f
        } else if (eyeT in 0.68f..0.76f) {
            0.12f
        } else {
            1f
        }
        val eyeX = when {
            mood == MascotMood.SULKY -> -4.5f
            eyeT in 0.24f..0.40f -> -4.5f
            eyeT in 0.46f..0.62f -> 4.5f
            else -> 0f
        }
        val haloAngle = ((elapsedSec % 12f) / 12f) * 360f

        return MascotPose(
            patrolX = patrolX,
            patrolY = patrolY,
            patrolRotDeg = if (mood == MascotMood.SULKY) -10f else patrolRot,
            bobY = bobY,
            scaleX = 1f - stretch,
            scaleY = 1f + stretch,
            finLeftDeg = finL,
            finRightDeg = finR,
            eyeOffsetX = eyeX,
            eyeScaleY = blink,
            haloAngleDeg = haloAngle,
            cube1 = liftCube(elapsedSec, 3.8f, 0f),
            cube2 = liftCube(elapsedSec, 4.6f, 1.2f),
            cube3 = liftCube(elapsedSec, 4.1f, 2.3f),
        )
    }

    private fun liftCube(elapsedSec: Float, periodSec: Float, delaySec: Float): CubePhase {
        val t = (((elapsedSec + delaySec) % periodSec) / periodSec).coerceIn(0f, 1f)
        val y = 18f - t * 40f
        val rot = t * 120f
        val alpha = when {
            t < 0.2f -> (t / 0.2f) * 0.9f
            t > 0.8f -> ((1f - t) / 0.2f) * 0.85f
            else -> 0.85f
        }
        return CubePhase(yOffset = y, rotationDeg = rot, alpha = alpha)
    }
}
