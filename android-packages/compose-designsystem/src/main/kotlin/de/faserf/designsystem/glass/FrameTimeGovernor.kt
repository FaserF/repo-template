package de.faserf.designsystem.glass

import de.faserf.designsystem.tokens.FaserfGlassTokens
import kotlin.math.ceil

/**
 * Rolling p95 frame-time governor that downgrades [FaserfGlassTier] when frame deltas
 * exceed [FaserfGlassTokens.FrameGovernorThresholdMs] (18 ms).
 */
class FrameTimeGovernor(
    private val windowSize: Int = 60,
    private val thresholdMs: Float = FaserfGlassTokens.FrameGovernorThresholdMs,
    private val initialTier: FaserfGlassTier = FaserfGlassTier.FROST_BLUR,
) {
    private val samples = ArrayDeque<Float>(windowSize)
    var currentTier: FaserfGlassTier = initialTier
        private set

    fun recordFrameMs(deltaMs: Float): FaserfGlassTier {
        if (deltaMs <= 0f || deltaMs.isNaN()) return currentTier
        if (samples.size >= windowSize) samples.removeFirst()
        samples.addLast(deltaMs)
        if (samples.size >= windowSize / 2 && p95Ms() > thresholdMs) {
            currentTier = currentTier.stepDown()
            samples.clear()
        }
        return currentTier
    }

    fun p95Ms(): Float {
        if (samples.isEmpty()) return 0f
        val sorted = samples.sorted()
        val idx = (ceil(sorted.size * 0.95).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    fun reset(tier: FaserfGlassTier = initialTier) {
        samples.clear()
        currentTier = tier
    }
}
