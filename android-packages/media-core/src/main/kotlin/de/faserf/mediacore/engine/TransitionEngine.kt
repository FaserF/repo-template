package de.faserf.mediacore.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

enum class TransitionStyle {
    SMART,
    FADE,
    RISE,
    ECHO,
    BRAKE,
    FILTER,
    SWAP,
    CUT,
}

data class TransitionFrame(
    val gainOut: Float,
    val gainIn: Float,
    val lowPassOutHz: Float,
    val highPassInHz: Float,
    val bassSwapOutGain: Float,
    val bassSwapInGain: Float,
    val playbackSpeedOut: Float,
    val playbackSpeedIn: Float,
    val echoSendOut: Float,
    val midOutGain: Float = gainOut,
    val midInGain: Float = gainIn,
    val highOutGain: Float = gainOut,
    val highInGain: Float = gainIn,
)

/** Phase-aligned beat-grid transition schedule computed from outgoing/incoming BPMs. */
data class BeatSyncTransitionPlan(
    val style: TransitionStyle,
    val durationMs: Long,
    val startDelayMs: Long,
    val playbackSpeedIn: Float,
    val phaseOffsetMs: Long,
    val beatsCount: Int,
)

/**
 * Pure DJ transition envelope evaluator supporting all 7 Wave 6A styles + 40ms `CUT`,
 * album-aware gapless bypass, phase-aligned beat sync, and 3-band bass-swap EQ curves.
 */
object TransitionEngine {
    const val BRAKE_DURATION_MS: Long = 1_700L
    const val CUT_RAMP_MS: Long = 40L
    const val MAX_TEMPO_MATCH_DELTA: Float = 0.08f

    /** Compute a phase-aligned transition plan from real outgoing/incoming beat grids. */
    fun planBeatSync(
        style: TransitionStyle,
        outgoingGrid: BeatGridEstimate?,
        incomingGrid: BeatGridEstimate?,
        bars: Int = 4,
        defaultDurationMs: Long = 6_000L,
    ): BeatSyncTransitionPlan {
        val bpmOut = outgoingGrid?.bpm
        val bpmIn = incomingGrid?.bpm
        val effective = if (style == TransitionStyle.SMART) resolveSmartStyle(bpmOut, bpmIn) else style
        val speedIn = tempoMatchRatio(bpmOut, bpmIn)
        if (outgoingGrid == null || bpmOut == null || bpmOut <= 0f) {
            return BeatSyncTransitionPlan(effective, defaultDurationMs, 0L, speedIn, 0L, 0)
        }
        val beatsCount = (bars.coerceIn(1, 16)) * 4
        val durationMs = (outgoingGrid.beatIntervalMs * beatsCount).coerceIn(1_500L, 24_000L)
        val outPhase = outgoingGrid.downbeatOffsetMs % outgoingGrid.beatIntervalMs.coerceAtLeast(1L)
        val inPhase = (incomingGrid?.downbeatOffsetMs ?: 0L) % (incomingGrid?.beatIntervalMs ?: 1L).coerceAtLeast(1L)
        val phaseDelta = ((outPhase - inPhase) + outgoingGrid.beatIntervalMs) % outgoingGrid.beatIntervalMs.coerceAtLeast(1L)
        return BeatSyncTransitionPlan(
            style = effective,
            durationMs = durationMs,
            startDelayMs = phaseDelta,
            playbackSpeedIn = speedIn,
            phaseOffsetMs = inPhase,
            beatsCount = beatsCount,
        )
    }

    /** Evaluate a transition frame with real beat-grid BPMs and explicit 3-band EQ curves. */
    fun evaluateWithBeatGrid(
        style: TransitionStyle,
        progress01: Float,
        outgoingGrid: BeatGridEstimate?,
        incomingGrid: BeatGridEstimate?,
    ): TransitionFrame = evaluate(style, progress01, outgoingGrid?.bpm, incomingGrid?.bpm)

    fun shouldUseGaplessBypass(
        gaplessEnabled: Boolean,
        outgoingAlbum: String,
        incomingAlbum: String,
        outgoingDiscTrackAdjacent: Boolean = true,
    ): Boolean =
        gaplessEnabled &&
            outgoingAlbum.isNotBlank() &&
            outgoingAlbum.equals(incomingAlbum, ignoreCase = true) &&
            outgoingDiscTrackAdjacent

    fun resolveSmartStyle(bpmOut: Float?, bpmIn: Float?, sameEnergyBucket: Boolean = true): TransitionStyle {
        if (bpmOut != null && bpmIn != null && bpmOut > 0f && bpmIn > 0f) {
            val delta = abs(bpmIn - bpmOut) / bpmOut
            if (delta <= MAX_TEMPO_MATCH_DELTA) return TransitionStyle.SWAP
            if (delta >= 0.25f) return TransitionStyle.FILTER
        }
        return if (sameEnergyBucket) TransitionStyle.FADE else TransitionStyle.RISE
    }

    fun tempoMatchRatio(bpmOut: Float?, bpmIn: Float?): Float {
        if (bpmOut == null || bpmIn == null || bpmOut <= 0f || bpmIn <= 0f) return 1.0f
        val raw = bpmOut / bpmIn
        return if (abs(raw - 1.0f) <= MAX_TEMPO_MATCH_DELTA) raw else 1.0f
    }

    private fun sigmoid(x: Float): Float = (1.0 / (1.0 + exp(-x.toDouble()))).toFloat()

    fun evaluate(
        style: TransitionStyle,
        progress01: Float,
        bpmOut: Float? = null,
        bpmIn: Float? = null,
    ): TransitionFrame {
        val p = progress01.coerceIn(0f, 1f)
        val effectiveStyle = if (style == TransitionStyle.SMART) resolveSmartStyle(bpmOut, bpmIn) else style
        val matchedSpeedIn = tempoMatchRatio(bpmOut, bpmIn)
        val equalPowerOut = cos(p * PI * 0.5).toFloat()
        val equalPowerIn = sin(p * PI * 0.5).toFloat()

        return when (effectiveStyle) {
            TransitionStyle.CUT -> TransitionFrame(
                gainOut = if (p < 0.5f) (1f - p * 2f).coerceIn(0f, 1f) else 0f,
                gainIn = if (p >= 0.5f) ((p - 0.5f) * 2f).coerceIn(0f, 1f) else 0f,
                lowPassOutHz = 20_000f,
                highPassInHz = 20f,
                bassSwapOutGain = if (p < 0.5f) 1f else 0f,
                bassSwapInGain = if (p >= 0.5f) 1f else 0f,
                playbackSpeedOut = 1f,
                playbackSpeedIn = 1f,
                echoSendOut = 0f,
            )

            TransitionStyle.FADE, TransitionStyle.SMART -> TransitionFrame(
                gainOut = equalPowerOut,
                gainIn = equalPowerIn,
                lowPassOutHz = 20_000f,
                highPassInHz = 20f,
                bassSwapOutGain = equalPowerOut,
                bassSwapInGain = equalPowerIn,
                playbackSpeedOut = 1f,
                playbackSpeedIn = matchedSpeedIn,
                echoSendOut = 0f,
            )

            TransitionStyle.RISE -> TransitionFrame(
                gainOut = (1f - p).pow(1.4f),
                gainIn = p.pow(0.75f),
                lowPassOutHz = 20_000f - 12_000f * p,
                highPassInHz = 900f * (1f - p) + 20f,
                bassSwapOutGain = (1f - p * 1.25f).coerceIn(0f, 1f),
                bassSwapInGain = ((p - 0.15f) / 0.85f).coerceIn(0f, 1f),
                midOutGain = (1f - p).pow(1.1f),
                midInGain = p.pow(0.8f),
                highOutGain = (1f - p).pow(1.3f),
                highInGain = p.pow(0.65f),
                playbackSpeedOut = 1f,
                playbackSpeedIn = matchedSpeedIn,
                echoSendOut = 0.15f * p,
            )

            TransitionStyle.ECHO -> TransitionFrame(
                gainOut = (1f - p).pow(1.25f),
                gainIn = equalPowerIn,
                lowPassOutHz = 20_000f - 8_000f * p,
                highPassInHz = 20f,
                bassSwapOutGain = 1f - p,
                bassSwapInGain = equalPowerIn,
                playbackSpeedOut = 1f,
                playbackSpeedIn = 1f,
                echoSendOut = sin(p * PI).toFloat().coerceIn(0f, 1f) * 0.72f,
            )

            TransitionStyle.BRAKE -> {
                val speedOut = (1f - p).pow(1.6f).coerceAtLeast(0.08f)
                TransitionFrame(
                    gainOut = (1f - p).pow(1.1f),
                    gainIn = if (p < 0.35f) 0f else ((p - 0.35f) / 0.65f).coerceIn(0f, 1f),
                    lowPassOutHz = 20_000f * (1f - 0.85f * p),
                    highPassInHz = 20f,
                    bassSwapOutGain = 1f - p,
                    bassSwapInGain = p,
                    playbackSpeedOut = speedOut,
                    playbackSpeedIn = 1f,
                    echoSendOut = 0f,
                )
            }

            TransitionStyle.FILTER -> {
                val sig = sigmoid((p - 0.5f) * 8f)
                val lpOut = 20_000f * (1f - sig) + 200f * sig
                val hpIn = 2_000f * (1f - sig) + 20f * sig
                TransitionFrame(
                    gainOut = equalPowerOut,
                    gainIn = equalPowerIn,
                    lowPassOutHz = lpOut.coerceIn(200f, 20_000f),
                    highPassInHz = hpIn.coerceIn(20f, 2_000f),
                    bassSwapOutGain = 1f - sig,
                    bassSwapInGain = sig,
                    midOutGain = equalPowerOut,
                    midInGain = equalPowerIn,
                    highOutGain = (1f - sig * 0.85f).coerceIn(0f, 1f),
                    highInGain = (0.25f + 0.75f * sig).coerceIn(0f, 1f),
                    playbackSpeedOut = 1f,
                    playbackSpeedIn = matchedSpeedIn,
                    echoSendOut = 0f,
                )
            }

            TransitionStyle.SWAP -> {
                val swapT = ((p - 0.40f) / 0.20f).coerceIn(0f, 1f)
                val gOut = (1f - p * 0.4f).coerceIn(0f, 1f) * (1f - ((p - 0.6f) / 0.4f).coerceIn(0f, 1f))
                val gIn = (0.4f + 0.6f * p).coerceIn(0f, 1f)
                TransitionFrame(
                    gainOut = gOut,
                    gainIn = gIn,
                    lowPassOutHz = 20_000f,
                    highPassInHz = 20f,
                    bassSwapOutGain = 1f - swapT,
                    bassSwapInGain = swapT,
                    midOutGain = (1f - p * 0.55f).coerceIn(0f, 1f),
                    midInGain = (0.55f + 0.45f * p).coerceIn(0f, 1f),
                    highOutGain = equalPowerOut,
                    highInGain = equalPowerIn,
                    playbackSpeedOut = 1f,
                    playbackSpeedIn = matchedSpeedIn,
                    echoSendOut = 0f,
                )
            }
        }
    }
}
