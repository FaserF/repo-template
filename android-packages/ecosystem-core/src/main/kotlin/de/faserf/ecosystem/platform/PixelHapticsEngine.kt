// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.platform

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import androidx.core.view.HapticFeedbackConstantsCompat

/** Selected haptic rendering tier across Android 8–18 devices. */
enum class HapticTier {
    PWLE_ENVELOPE,
    PRIMITIVE_COMPOSITION,
    VIEW_COMPAT,
}

/** Semantic tactile signature for FaserF controls and Pixel 10 Pro PWLE envelopes. */
enum class PixelHapticCue {
    SPRING_DETENT,
    ELASTIC_TICK,
    CONFIRM_WAVE,
    REJECT_PULSE,
}

/**
 * PWLE Envelope Haptics engine for Pixel 10 Pro (API 36 / 37 QPR3 / 38).
 *
 * Cascade:
 * 1. `PWLE_ENVELOPE`: Reflective `Vibrator.areEnvelopeEffectsSupported()` +
 *    `VibrationEffect.BasicEnvelopeBuilder` / `WaveformEnvelopeBuilder` (safe against SDK 37.1).
 * 2. `PRIMITIVE_COMPOSITION`: `VibrationEffect.startComposition()` using `PRIMITIVE_LOW_TICK`,
 *    `PRIMITIVE_QUICK_RISE`, and `PRIMITIVE_THUD` (API 30–35).
 * 3. `VIEW_COMPAT`: `HapticFeedbackConstantsCompat` fallback (API 26–29 or view-only).
 */
object PixelHapticsEngine {
    /** Pure-JVM testable haptic tier resolver. */
    fun resolveHapticTier(
        apiLevel: Int,
        envelopeSupported: Boolean,
        hasVibrator: Boolean = true,
    ): HapticTier = when {
        hasVibrator && apiLevel >= 36 && envelopeSupported -> HapticTier.PWLE_ENVELOPE
        hasVibrator && apiLevel >= Build.VERSION_CODES.R -> HapticTier.PRIMITIVE_COMPOSITION
        else -> HapticTier.VIEW_COMPAT
    }

    fun springDetent(context: Context, view: View? = null): HapticTier =
        play(context, view, PixelHapticCue.SPRING_DETENT)

    fun elasticTick(context: Context, view: View? = null): HapticTier =
        play(context, view, PixelHapticCue.ELASTIC_TICK)

    fun confirmWave(context: Context, view: View? = null): HapticTier =
        play(context, view, PixelHapticCue.CONFIRM_WAVE)

    fun rejectPulse(context: Context, view: View? = null): HapticTier =
        play(context, view, PixelHapticCue.REJECT_PULSE)

    fun play(context: Context, view: View?, cue: PixelHapticCue): HapticTier {
        val vibrator = resolveVibrator(context)
        val hasVibrator = vibrator?.hasVibrator() == true
        val envelopeSupported = hasVibrator && Build.VERSION.SDK_INT >= 36 && checkEnvelopeSupported(vibrator)
        val tier = resolveHapticTier(
            apiLevel = Build.VERSION.SDK_INT,
            envelopeSupported = envelopeSupported,
            hasVibrator = hasVibrator,
        )

        if (tier == HapticTier.PWLE_ENVELOPE && vibrator != null) {
            val effect = buildEnvelopeEffect(cue)
            if (effect != null && runCatching { vibrator.vibrate(effect) }.isSuccess) {
                return HapticTier.PWLE_ENVELOPE
            }
        }
        if (tier != HapticTier.VIEW_COMPAT && vibrator != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val effect = buildCompositionEffect(cue)
            if (effect != null && runCatching { vibrator.vibrate(effect) }.isSuccess) {
                return HapticTier.PRIMITIVE_COMPOSITION
            }
        }
        view?.performHapticFeedback(compatConstantFor(cue))
        return HapticTier.VIEW_COMPAT
    }

    fun compatConstantFor(cue: PixelHapticCue): Int = when (cue) {
        PixelHapticCue.SPRING_DETENT -> HapticFeedbackConstantsCompat.CONTEXT_CLICK
        PixelHapticCue.ELASTIC_TICK -> HapticFeedbackConstantsCompat.SEGMENT_TICK
        PixelHapticCue.CONFIRM_WAVE -> HapticFeedbackConstantsCompat.CONFIRM
        PixelHapticCue.REJECT_PULSE -> HapticFeedbackConstantsCompat.REJECT
    }

    private fun resolveVibrator(context: Context): Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    private fun checkEnvelopeSupported(vibrator: Vibrator): Boolean = runCatching {
        val m = vibrator.javaClass.getMethod("areEnvelopeEffectsSupported")
        (m.invoke(vibrator) as? Boolean) == true
    }.getOrDefault(false)

    private fun buildEnvelopeEffect(cue: PixelHapticCue): VibrationEffect? = when (cue) {
        PixelHapticCue.SPRING_DETENT, PixelHapticCue.ELASTIC_TICK -> buildBasicEnvelope(cue)
        PixelHapticCue.CONFIRM_WAVE, PixelHapticCue.REJECT_PULSE ->
            buildWaveformEnvelope(cue) ?: buildBasicEnvelope(cue)
    }

    private fun buildBasicEnvelope(cue: PixelHapticCue): VibrationEffect? = runCatching {
        val cls = Class.forName("android.os.VibrationEffect\$BasicEnvelopeBuilder")
        val builder = cls.getDeclaredConstructor().newInstance()
        val addPt = cls.getMethod("addControlPoint", Float::class.javaPrimitiveType, Float::class.javaPrimitiveType, Long::class.javaPrimitiveType)
        when (cue) {
            PixelHapticCue.SPRING_DETENT -> {
                addPt.invoke(builder, 0.72f, 0.55f, 12L)
                addPt.invoke(builder, 0.0f, 0.35f, 24L)
            }
            PixelHapticCue.ELASTIC_TICK -> {
                addPt.invoke(builder, 0.45f, 0.80f, 8L)
                addPt.invoke(builder, 0.0f, 0.50f, 14L)
            }
            PixelHapticCue.CONFIRM_WAVE -> {
                addPt.invoke(builder, 0.35f, 0.40f, 18L)
                addPt.invoke(builder, 0.85f, 0.72f, 32L)
                addPt.invoke(builder, 0.0f, 0.50f, 40L)
            }
            PixelHapticCue.REJECT_PULSE -> {
                addPt.invoke(builder, 0.90f, 0.25f, 22L)
                addPt.invoke(builder, 0.15f, 0.20f, 26L)
                addPt.invoke(builder, 0.85f, 0.22f, 22L)
                addPt.invoke(builder, 0.0f, 0.18f, 30L)
            }
        }
        cls.getMethod("build").invoke(builder) as? VibrationEffect
    }.getOrNull()

    private fun buildWaveformEnvelope(cue: PixelHapticCue): VibrationEffect? = runCatching {
        val cls = Class.forName("android.os.VibrationEffect\$WaveformEnvelopeBuilder")
        val builder = cls.getDeclaredConstructor().newInstance()
        val addPt = cls.getMethod("addControlPoint", Float::class.javaPrimitiveType, Float::class.javaPrimitiveType, Long::class.javaPrimitiveType)
        when (cue) {
            PixelHapticCue.CONFIRM_WAVE -> {
                addPt.invoke(builder, 0.30f, 130f, 20L)
                addPt.invoke(builder, 0.82f, 210f, 35L)
                addPt.invoke(builder, 0.0f, 175f, 45L)
            }
            PixelHapticCue.REJECT_PULSE -> {
                addPt.invoke(builder, 0.88f, 95f, 24L)
                addPt.invoke(builder, 0.10f, 80f, 28L)
                addPt.invoke(builder, 0.82f, 85f, 24L)
                addPt.invoke(builder, 0.0f, 70f, 32L)
            }
            else -> return null
        }
        cls.getMethod("build").invoke(builder) as? VibrationEffect
    }.getOrNull()

    private fun buildCompositionEffect(cue: PixelHapticCue): VibrationEffect? = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val comp = VibrationEffect.startComposition()
        val lowTick = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK
        } else {
            VibrationEffect.Composition.PRIMITIVE_TICK
        }
        when (cue) {
            PixelHapticCue.SPRING_DETENT -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.65f)
            PixelHapticCue.ELASTIC_TICK -> comp.addPrimitive(lowTick, 0.55f)
            PixelHapticCue.CONFIRM_WAVE -> comp
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.65f)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.8f, 35)
            PixelHapticCue.REJECT_PULSE -> comp
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.85f)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.7f, 60)
        }
        comp.compose()
    }.getOrNull()
}
