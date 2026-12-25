// SPDX-License-Identifier: MIT
package de.faserf.settingsui.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Playback sink abstraction so [LauncherSoundscapeEngine] stays cleanly unit-testable on JVM. */
fun interface SoundPlaybackSink {
    fun play(profile: SoundscapeProfile, cue: SoundCue, stepIndex: Int, gain: Float)
    fun release() {}
}

/**
 * Calming launcher soundscape engine wrapping Android `SoundPool` lazily.
 * - Strict opt-in (`config.enabled == false` by default).
 * - Strict surface guard (ONLY `LAUNCHER_HOME` and `LAUNCHER_SETTINGS`).
 * - Anti-fatigue velocity soft-ducking (`dt < 130ms` -> `0.25x` / `-12 dB`, `45ms` debounce gate).
 */
class LauncherSoundscapeEngine(
    initialConfig: LauncherSoundConfig = LauncherSoundConfig(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val sink: SoundPlaybackSink,
) {
    @Volatile
    var config: LauncherSoundConfig = initialConfig
        private set

    private var lastPlayedAtMs: Long = Long.MIN_VALUE / 4
    private val moveStep = AtomicInteger(0)

    fun updateConfig(newConfig: LauncherSoundConfig) {
        config = newConfig
    }

    /**
     * Attempts to play [cue] on [surface]. Returns `true` if audio was dispatched,
     * `false` if blocked by opt-in state, surface guard, zero volume, or debounce gate.
     */
    fun play(cue: SoundCue, surface: LauncherSoundSurface): Boolean {
        val current = config
        if (!shouldPlayOnSurface(current, surface)) return false
        val now = clockMs()
        val elapsed = now - lastPlayedAtMs
        val gain = computeEffectiveGain(current.clampedVolumePct, elapsed)
        if (gain <= 0f) return false
        lastPlayedAtMs = now
        val step = if (cue == SoundCue.NAV_MOVE) moveStep.getAndIncrement() else moveStep.get()
        sink.play(current.profile, cue, step, gain)
        return true
    }

    /** Plays a short confirmation preview for [profile] in Launcher Settings regardless of opt-in toggle. */
    fun preview(profile: SoundscapeProfile, volumePct: Int = config.clampedVolumePct) {
        val gain = (volumePct.coerceIn(0, 100) / 100f)
        if (gain <= 0f) return
        sink.play(profile, SoundCue.CONFIRM_OPEN, 0, gain)
    }

    fun release() {
        sink.release()
    }

    companion object {
        const val DEBOUNCE_MS = 45L
        const val DUCK_THRESHOLD_MS = 130L
        const val DUCK_GAIN = 0.25f // ~ -12 dB

        fun shouldPlayOnSurface(config: LauncherSoundConfig, surface: LauncherSoundSurface): Boolean =
            config.enabled && surface.allowsLauncherSound && config.clampedVolumePct > 0

        /**
         * Returns effective linear gain (`0f` when debounced, `0.25x` when rapid-scrolling
         * under 130ms, full normalized volume otherwise).
         */
        fun computeEffectiveGain(volumePct: Int, elapsedMs: Long): Float {
            val base = volumePct.coerceIn(0, 100) / 100f
            if (base <= 0f) return 0f
            if (elapsedMs in 0L until DEBOUNCE_MS) return 0f
            val duck = if (elapsedMs in DEBOUNCE_MS until DUCK_THRESHOLD_MS) DUCK_GAIN else 1f
            return base * duck
        }

        /** Creates an Android engine backed by a lazy [SoundPool] and cache-dir synthesized WAVs. */
        fun createAndroid(
            context: Context,
            initialConfig: LauncherSoundConfig = LauncherSoundConfig(),
        ): LauncherSoundscapeEngine = LauncherSoundscapeEngine(
            initialConfig = initialConfig,
            sink = LazySoundPoolSink(context.applicationContext),
        )
    }
}

private class LazySoundPoolSink(private val appContext: Context) : SoundPlaybackSink {
    private val lock = Any()
    private var pool: SoundPool? = null
    private val loadedIds = mutableMapOf<String, Int>()
    private val readyIds = mutableSetOf<Int>()
    private val pendingGain = mutableMapOf<Int, Float>()

    private fun ensurePool(): SoundPool = pool ?: SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()
        .also { created ->
            created.setOnLoadCompleteListener { sp, sampleId, status ->
                val gain = synchronized(lock) {
                    if (status == 0) readyIds.add(sampleId)
                    pendingGain.remove(sampleId)
                }
                if (status == 0 && gain != null) {
                    sp.play(sampleId, gain, gain, 1, 0, 1f)
                }
            }
            pool = created
        }

    override fun play(profile: SoundscapeProfile, cue: SoundCue, stepIndex: Int, gain: Float) {
        val stepKey = if (profile == SoundscapeProfile.PENTATONIC_RAINDROP_GLASS && cue == SoundCue.NAV_MOVE) {
            Math.floorMod(stepIndex, 5)
        } else {
            0
        }
        val key = "${profile.id}_${cue.name.lowercase()}_$stepKey"
        synchronized(lock) {
            val sp = ensurePool()
            val existing = loadedIds[key]
            if (existing != null && existing in readyIds) {
                sp.play(existing, gain, gain, 1, 0, 1f)
                return
            }
            if (existing != null) {
                pendingGain[existing] = gain
                return
            }
            val dir = File(appContext.cacheDir, "faserf_soundscape").apply { mkdirs() }
            val wavFile = File(dir, "$key.wav")
            if (!wavFile.isFile || wavFile.length() <= SoundscapeSynthesizer.WAV_HEADER_BYTES) {
                val bytes = SoundscapeSynthesizer.synthesizeWav(profile, cue, stepKey)
                val tmp = File(dir, "$key.wav.tmp")
                tmp.writeBytes(bytes)
                tmp.renameTo(wavFile)
            }
            val sampleId = sp.load(wavFile.absolutePath, 1)
            loadedIds[key] = sampleId
            pendingGain[sampleId] = gain
        }
    }

    override fun release() {
        synchronized(lock) {
            pool?.release()
            pool = null
            loadedIds.clear()
            readyIds.clear()
            pendingGain.clear()
        }
    }
}
