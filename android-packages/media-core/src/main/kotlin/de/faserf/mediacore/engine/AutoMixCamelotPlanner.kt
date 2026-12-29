// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.engine

import kotlin.math.abs

/** 24-cell Camelot Wheel key code (e.g. `8A`, `11B`). */
@JvmInline
value class CamelotKey(val code: String) {
    val number: Int get() = code.dropLast(1).toIntOrNull() ?: 0
    val letter: Char get() = code.lastOrNull()?.uppercaseChar() ?: '?'
    val isValid: Boolean get() = number in 1..12 && (letter == 'A' || letter == 'B')

    override fun toString(): String = if (isValid) "$number$letter" else "?"

    companion object {
        val UNKNOWN = CamelotKey("?")
    }
}

enum class HarmonicCompatibilityTier {
    PERFECT_LOCK,
    ENERGY_OR_MODAL,
    DISSONANT,
}

data class HarmonicMatchEvaluation(
    val tier: HarmonicCompatibilityTier,
    val score: Float,
    val keyPairLabel: String,
    val suggestedPitchShiftSemitones: Int = 0,
    val allowedDurationMultiplier: Float = 1.0f,
)

/**
 * Normalizes ID3/Vorbis key tags (e.g. `"F#m"`, `"Bb major"`, `"CSharp"`, `"8A"`) onto
 * the Camelot Wheel and scores harmonic compatibility between adjacent tracks.
 */
object AutoMixCamelotClassifier {
    private const val UNKNOWN_SCORE = 0.65f

    private val PITCH_MAJOR = mapOf(
        11 to "1B", 6 to "2B", 1 to "3B", 8 to "4B", 3 to "5B", 10 to "6B",
        5 to "7B", 0 to "8B", 7 to "9B", 2 to "10B", 9 to "11B", 4 to "12B",
    )
    private val PITCH_MINOR = mapOf(
        8 to "1A", 3 to "2A", 10 to "3A", 5 to "4A", 0 to "5A", 7 to "6A",
        2 to "7A", 9 to "8A", 4 to "9A", 11 to "10A", 6 to "11A", 1 to "12A",
    )
    private val NOTE_BASE = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)
    private val CAMELOT_REGEX = Regex("^(1[0-2]|[1-9])([AB])$")

    fun parseToCamelotKey(rawKey: String?): CamelotKey {
        if (rawKey.isNullOrBlank()) return CamelotKey.UNKNOWN
        val cleaned = rawKey.trim()
            .replace("sharp", "#", ignoreCase = true)
            .replace("flat", "b", ignoreCase = true)
            .replace("♯", "#")
            .replace("♭", "b")
        val upper = cleaned.uppercase()
        CAMELOT_REGEX.matchEntire(upper)?.let { return CamelotKey(it.value) }

        val letter = cleaned.first().uppercaseChar()
        var pitch = NOTE_BASE[letter] ?: return CamelotKey.UNKNOWN
        var rest = cleaned.drop(1).trimStart()
        when {
            rest.startsWith("#") -> { pitch = (pitch + 1) % 12; rest = rest.drop(1).trimStart() }
            rest.startsWith("b") -> { pitch = (pitch + 11) % 12; rest = rest.drop(1).trimStart() }
        }
        val low = rest.lowercase()
        val isMinor = low == "m" || low.startsWith("min") || (low.endsWith("m") && !low.startsWith("maj"))
        val code = if (isMinor) PITCH_MINOR[pitch] else PITCH_MAJOR[pitch]
        return code?.let(::CamelotKey) ?: CamelotKey.UNKNOWN
    }

    fun evaluate(fromRaw: String?, toRaw: String?): HarmonicMatchEvaluation {
        val from = parseToCamelotKey(fromRaw)
        val to = parseToCamelotKey(toRaw)
        if (!from.isValid || !to.isValid) {
            return HarmonicMatchEvaluation(
                tier = HarmonicCompatibilityTier.ENERGY_OR_MODAL,
                score = UNKNOWN_SCORE,
                keyPairLabel = "$from -> $to",
                allowedDurationMultiplier = 0.85f,
            )
        }
        val rawDiff = abs(from.number - to.number)
        val ringDist = minOf(rawDiff, 12 - rawDiff)
        val sameMode = from.letter == to.letter
        return when {
            ringDist == 0 && sameMode -> HarmonicMatchEvaluation(
                HarmonicCompatibilityTier.PERFECT_LOCK, 1.0f, "$from -> $to", 0, 1.25f,
            )
            ringDist == 0 && !sameMode -> HarmonicMatchEvaluation(
                HarmonicCompatibilityTier.ENERGY_OR_MODAL, 0.90f, "$from -> $to", 0, 1.15f,
            )
            ringDist == 1 && sameMode -> HarmonicMatchEvaluation(
                HarmonicCompatibilityTier.PERFECT_LOCK, 0.94f, "$from -> $to", 0, 1.20f,
            )
            ringDist <= 2 && sameMode -> HarmonicMatchEvaluation(
                HarmonicCompatibilityTier.ENERGY_OR_MODAL, 0.78f, "$from -> $to", 0, 0.95f,
            )
            else -> HarmonicMatchEvaluation(
                HarmonicCompatibilityTier.DISSONANT, 0.42f, "$from -> $to",
                suggestedPitchShiftSemitones = if (ringDist >= 5) 1 else 0,
                allowedDurationMultiplier = 0.55f,
            )
        }
    }
}

/** Beat/key-aware DJ transition plan with bass-swap EQ crossover. */
data class SmartTransitionPlan(
    val crossfadeMs: Long,
    val bassSwapAtFraction: Float,
    val lowCutOutgoingDb: Float,
    val lowBoostIncomingDb: Float,
    val harmonic: HarmonicMatchEvaluation,
    val bpmRatio: Float,
)

/** Plans smooth harmonic EQ bass-swap crossfades between adjacent tracks. */
object SmartTransitionPlanner {
    fun plan(
        outgoingBpm: Double?,
        outgoingKey: String?,
        incomingBpm: Double?,
        incomingKey: String?,
        baseCrossfadeSec: Int = 6,
    ): SmartTransitionPlan {
        val harmonic = AutoMixCamelotClassifier.evaluate(outgoingKey, incomingKey)
        val baseMs = (baseCrossfadeSec.coerceIn(2, 16) * 1000L)
        val bpmRatio = if (outgoingBpm != null && outgoingBpm > 40.0 && incomingBpm != null && incomingBpm > 40.0) {
            (incomingBpm / outgoingBpm).toFloat().coerceIn(0.6f, 1.6f)
        } else {
            1.0f
        }
        val tempoPenalty = if (abs(bpmRatio - 1.0f) > 0.14f) 0.65f else 1.0f
        val computedMs = (baseMs * harmonic.allowedDurationMultiplier * tempoPenalty)
            .toLong()
            .coerceIn(2_000L, 16_000L)
        val swapFrac = when (harmonic.tier) {
            HarmonicCompatibilityTier.PERFECT_LOCK -> 0.50f
            HarmonicCompatibilityTier.ENERGY_OR_MODAL -> 0.45f
            HarmonicCompatibilityTier.DISSONANT -> 0.35f
        }
        return SmartTransitionPlan(
            crossfadeMs = computedMs,
            bassSwapAtFraction = swapFrac,
            lowCutOutgoingDb = -12f,
            lowBoostIncomingDb = 0f,
            harmonic = harmonic,
            bpmRatio = bpmRatio,
        )
    }
}
