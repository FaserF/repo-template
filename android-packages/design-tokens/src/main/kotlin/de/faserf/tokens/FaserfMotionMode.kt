// SPDX-License-Identifier: MIT
package de.faserf.tokens

/**
 * User-configurable cross-platform motion preference.
 * Always yields to OS reduced-motion accessibility settings via [resolveEffective].
 */
enum class FaserfMotionMode(val wireValue: String) {
    FULL("full"),
    SUBTLE("subtle"),
    REDUCED("reduced");

    /** Amplitude multiplier applied to shake, edge-bump, pop, and stagger offsets. */
    fun amplitudeScale(): Float = when (this) {
        FULL -> 1.0f
        SUBTLE -> 0.55f
        REDUCED -> 0.0f
    }

    /** Expressive spring damping ratio (more playful in FULL, calmer in SUBTLE). */
    fun shakeDampingRatio(): Float = when (this) {
        FULL -> 0.42f
        SUBTLE -> 0.68f
        REDUCED -> 1.0f
    }

    fun popPeakScale(): Float = when (this) {
        FULL -> 1.14f
        SUBTLE -> 1.06f
        REDUCED -> 1.0f
    }

    fun pressTargetScale(): Float = when (this) {
        FULL -> 0.945f
        SUBTLE -> 0.975f
        REDUCED -> 1.0f
    }

    companion object {
        val ALL_WIRE_VALUES: List<String> = entries.map { it.wireValue }

        fun fromWire(raw: String?): FaserfMotionMode = when (raw?.trim()?.lowercase()) {
            "subtle", "minimal", "calm", "soft" -> SUBTLE
            "reduced", "off", "none", "false", "0" -> REDUCED
            else -> FULL
        }

        /** Clamps the user preference to [REDUCED] whenever the OS accessibility setting requests reduced motion. */
        fun resolveEffective(
            preferred: FaserfMotionMode,
            osReducedMotion: Boolean,
        ): FaserfMotionMode = if (osReducedMotion) REDUCED else preferred

        /** Functional micro-feedback (reject-shake, edge-bump, press-scale) stays active unless reduced. */
        fun allowsFunctionalFeedback(effective: FaserfMotionMode): Boolean =
            effective != REDUCED

        /** Ambient polish (staggered entrances, shimmer crossfades, parallax) is disabled on low-tier TVs & OLED zero-blur. */
        fun allowsAmbientEffects(
            effective: FaserfMotionMode,
            lowTierTv: Boolean = false,
            oledZeroBlur: Boolean = false,
        ): Boolean = effective == FULL && !lowTierTv && !oledZeroBlur
    }
}

/** Pure-JVM keyframe math helpers shared by Android, Desktop, and unit tests. */
object FaserfQolMotionMath {
    val REJECT_SHAKE_PATTERN_DP: FloatArray = floatArrayOf(-9f, 7.5f, -5f, 2.5f, 0f)
    const val EDGE_BUMP_DP: Float = 5f
    const val EMPTY_BACKSPACE_DEBOUNCE_MS: Long = 240L
    const val MAX_STAGGER_INDEX: Int = 6
    const val STAGGER_STEP_MS: Long = 32L

    fun scaledShakeOffsetsDp(mode: FaserfMotionMode): FloatArray {
        val scale = mode.amplitudeScale()
        if (scale <= 0f) return FloatArray(REJECT_SHAKE_PATTERN_DP.size) { 0f }
        return FloatArray(REJECT_SHAKE_PATTERN_DP.size) { i -> REJECT_SHAKE_PATTERN_DP[i] * scale }
    }

    fun edgeBumpOffsetDp(sign: Float, mode: FaserfMotionMode): Float =
        sign.coerceIn(-1f, 1f) * EDGE_BUMP_DP * mode.amplitudeScale()

    fun staggerDelayMs(index: Int, mode: FaserfMotionMode): Long {
        if (mode != FaserfMotionMode.FULL) return 0L
        return index.coerceIn(0, MAX_STAGGER_INDEX).toLong() * STAGGER_STEP_MS
    }

    /** Returns +1 when rolling upward (increment), -1 when rolling downward (decrement), or 0 if unchanged. */
    fun digitRollDirection(previous: Char, current: Char): Int {
        if (previous == current) return 0
        val p = previous.digitToIntOrNull()
        val c = current.digitToIntOrNull()
        if (p != null && c != null) {
            return if (c > p) 1 else -1
        }
        return if (current > previous) 1 else -1
    }

    /** Returns true when a debounced empty-backspace trigger should fire. */
    fun shouldFireEmptyBackspace(nowMs: Long, lastFiredMs: Long, isEmpty: Boolean): Boolean =
        isEmpty && (nowMs - lastFiredMs >= EMPTY_BACKSPACE_DEBOUNCE_MS || lastFiredMs <= 0L)
}
