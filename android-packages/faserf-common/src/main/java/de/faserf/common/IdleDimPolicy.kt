// SPDX-License-Identifier: MIT
package de.faserf.common

/**
 * Single source of truth for idle brightness reduction across Launcher & Screensaver surfaces.
 *
 * Keeps the user's configured percentage label intact (default `30%`) while internally applying
 * an extra `-15%` deep-idle reduction offset, clamped to a `5%` floor (`30%` -> `15%`, `15%` -> `5%`).
 */
object IdleDimPolicy {
    const val DEEP_IDLE_OFFSET_PERCENT = 15
    const val MIN_FLOOR_PERCENT = 5
    const val MAX_FLOOR_PERCENT = 100
    const val MAX_SCRIM_ALPHA = 0.95f

    /** Effective minimum brightness percentage (`5..100`) after applying the `-15%` offset. */
    fun effectiveMinPercent(configuredMinPercent: Int): Int =
        (configuredMinPercent.coerceIn(MIN_FLOOR_PERCENT, MAX_FLOOR_PERCENT) - DEEP_IDLE_OFFSET_PERCENT)
            .coerceIn(MIN_FLOOR_PERCENT, MAX_FLOOR_PERCENT)

    /** Effective minimum brightness multiplier (`0.05f..1.0f`) after applying the `-15%` offset. */
    fun effectiveMinFactor(configuredMinPercent: Int): Float =
        effectiveMinPercent(configuredMinPercent) / 100f

    /** Progressive brightness multiplier (`effectiveMinFactor..1.0f`) over `rampMs` after `startMs`. */
    fun computeDimFactor(
        idleElapsedMs: Long,
        startMs: Long,
        rampMs: Long,
        configuredMinPercent: Int,
        enabled: Boolean,
    ): Float {
        if (!enabled) return 1.0f
        val safeElapsed = idleElapsedMs.coerceAtLeast(0L)
        val safeStart = startMs.coerceAtLeast(0L)
        if (safeElapsed <= safeStart) return 1.0f
        val safeRamp = rampMs.coerceAtLeast(1L)
        val progress = ((safeElapsed - safeStart).toFloat() / safeRamp.toFloat()).coerceIn(0f, 1f)
        val floor = effectiveMinFactor(configuredMinPercent)
        return (1.0f + (floor - 1.0f) * progress).coerceIn(floor, 1.0f)
    }

    /** Full-screen black scrim alpha (`0f..0.95f`) matching [dimFactor] and [configuredMinPercent]. */
    fun scrimAlphaFor(dimFactor: Float, configuredMinPercent: Int): Float {
        val floor = effectiveMinFactor(configuredMinPercent)
        val maxAlpha = (1.0f - floor).coerceIn(0f, MAX_SCRIM_ALPHA)
        return (1.0f - dimFactor.coerceIn(0.05f, 1.0f)).coerceIn(0f, maxAlpha)
    }

    /** Hardware/window `screenBrightness` (`0.02f..1.0f`) for Dream / Screensaver surfaces. */
    fun dreamScreenBrightness(dimFactor: Float): Float =
        (0.95f * dimFactor.coerceIn(0.02f, 1.0f)).coerceIn(0.02f, 1.0f)

    /** Foreground content opacity (`0.15f..1.0f`) for Dream / Screensaver surfaces. */
    fun dreamContentAlpha(dimFactor: Float): Float =
        (0.15f + 0.85f * dimFactor.coerceIn(0.0f, 1.0f)).coerceIn(0.15f, 1.0f)
}
