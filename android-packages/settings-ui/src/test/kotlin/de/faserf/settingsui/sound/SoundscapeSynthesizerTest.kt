// SPDX-License-Identifier: MIT
package de.faserf.settingsui.sound

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class SoundscapeSynthesizerTest {
    @Test
    fun wavHeaderMatches48Khz16BitMonoSpec() {
        val wav = SoundscapeSynthesizer.synthesizeWav(SoundscapeProfile.WARM_FELT_MARIMBA, SoundCue.NAV_MOVE)
        assertTrue(wav.size > SoundscapeSynthesizer.WAV_HEADER_BYTES)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(wav.size - 8, buf.getInt(4))
        assertEquals(16, buf.getInt(16))
        assertEquals(1.toShort(), buf.getShort(20)) // PCM
        assertEquals(1.toShort(), buf.getShort(22)) // Mono
        assertEquals(48_000, buf.getInt(24))
        assertEquals(96_000, buf.getInt(28))
        assertEquals(2.toShort(), buf.getShort(32))
        assertEquals(16.toShort(), buf.getShort(34))
        assertEquals(wav.size - 44, buf.getInt(40))
    }

    @Test
    fun allProfilesAndCuesRespectDurationBoundsAndNeverClip() {
        for (profile in SoundscapeProfile.entries) {
            for (cue in SoundCue.entries) {
                for (step in 0 until 5) {
                    val pcm = SoundscapeSynthesizer.synthesizePcm(profile, cue, step)
                    val durationMs = SoundscapeSynthesizer.durationMsFor(pcm)
                    assertTrue(
                        "$profile/$cue step=$step exceeded 180ms ($durationMs ms)",
                        durationMs <= SoundscapeSynthesizer.MAX_DURATION_MS + 0.01,
                    )
                    if (profile == SoundscapeProfile.VELVET_AIR_ZEN_CHIME && cue == SoundCue.NAV_MOVE) {
                        assertTrue(
                            "Velvet air NAV_MOVE must be <= 35ms, was $durationMs ms",
                            durationMs <= SoundscapeSynthesizer.VELVET_AIR_MAX_MOVE_MS + 0.01,
                        )
                    }
                    val peak = pcm.maxOfOrNull { abs(it.toInt()) } ?: 0
                    assertTrue("Expected audible signal for $profile/$cue", peak > 1000)
                    assertTrue("Clipping detected for $profile/$cue: peak=$peak", peak < Short.MAX_VALUE)
                }
            }
        }
    }

    @Test
    fun synthesisIsDeterministicAndPentatonicStepsDiffer() {
        val a = SoundscapeSynthesizer.synthesizePcm(SoundscapeProfile.PENTATONIC_RAINDROP_GLASS, SoundCue.NAV_MOVE, 1)
        val b = SoundscapeSynthesizer.synthesizePcm(SoundscapeProfile.PENTATONIC_RAINDROP_GLASS, SoundCue.NAV_MOVE, 1)
        val c = SoundscapeSynthesizer.synthesizePcm(SoundscapeProfile.PENTATONIC_RAINDROP_GLASS, SoundCue.NAV_MOVE, 2)
        assertArrayEquals(a, b)
        assertFalse("Adjacent pentatonic steps should differ in pitch", a.contentEquals(c))
    }

    @Test
    fun velocityDuckingAndDebounceMathAreExact() {
        assertEquals(0f, LauncherSoundscapeEngine.computeEffectiveGain(65, elapsedMs = 0L), 0.0001f)
        assertEquals(0f, LauncherSoundscapeEngine.computeEffectiveGain(65, elapsedMs = 44L), 0.0001f)
        assertEquals(0.65f * 0.25f, LauncherSoundscapeEngine.computeEffectiveGain(65, elapsedMs = 45L), 0.0001f)
        assertEquals(0.65f * 0.25f, LauncherSoundscapeEngine.computeEffectiveGain(65, elapsedMs = 129L), 0.0001f)
        assertEquals(0.65f, LauncherSoundscapeEngine.computeEffectiveGain(65, elapsedMs = 130L), 0.0001f)
        assertEquals(0f, LauncherSoundscapeEngine.computeEffectiveGain(0, elapsedMs = 500L), 0.0001f)
    }

    @Test
    fun strictSurfaceGuardAndOptInDefault() {
        val events = mutableListOf<Triple<SoundscapeProfile, SoundCue, Float>>()
        var now = 1_000L
        val engine = LauncherSoundscapeEngine(
            clockMs = { now },
            sink = SoundPlaybackSink { profile, cue, _, gain -> events.add(Triple(profile, cue, gain)) },
        )

        // Default config MUST be disabled (strict opt-in).
        assertFalse(engine.config.enabled)
        assertEquals(65, engine.config.volumePct)
        assertFalse(engine.play(SoundCue.NAV_MOVE, LauncherSoundSurface.LAUNCHER_HOME))
        assertTrue(events.isEmpty())

        // Enable engine and test every surface.
        engine.updateConfig(LauncherSoundConfig(enabled = true, profile = SoundscapeProfile.WARM_FELT_MARIMBA, volumePct = 80))
        val blockedSurfaces = listOf(
            LauncherSoundSurface.IN_APP_MEDIA,
            LauncherSoundSurface.MUSIC_PLAYER,
            LauncherSoundSurface.CINEMA_PLAYER,
            LauncherSoundSurface.WEB_PWA,
            LauncherSoundSurface.BACKGROUND,
        )
        for (surface in blockedSurfaces) {
            assertFalse("Surface $surface must be silent", engine.play(SoundCue.NAV_MOVE, surface))
        }
        assertTrue(events.isEmpty())

        // Allowed surfaces play and apply anti-fatigue debounce + ducking.
        assertTrue(engine.play(SoundCue.NAV_MOVE, LauncherSoundSurface.LAUNCHER_HOME))
        assertEquals(0.80f, events.last().third, 0.0001f)

        now += 20L // debounced
        assertFalse(engine.play(SoundCue.NAV_MOVE, LauncherSoundSurface.LAUNCHER_SETTINGS))

        now += 60L // total elapsed = 80ms -> ducked -12dB (0.25x)
        assertTrue(engine.play(SoundCue.NAV_MOVE, LauncherSoundSurface.LAUNCHER_SETTINGS))
        assertEquals(0.20f, events.last().third, 0.0001f)
    }
}
