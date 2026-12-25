// SPDX-License-Identifier: MIT
package de.faserf.mediacore.engine

import java.util.Locale

data class ReverbParams(
    val enabled: Boolean = false,
    val wetMix: Float = 0.0f,
    val decaySec: Float = 0.8f,
    val preDelayMs: Float = 12f,
    val damping: Float = 0.5f,
)

data class CompressorParams(
    val enabled: Boolean = false,
    val thresholdDb: Float = -12f,
    val ratio: Float = 2.0f,
    val attackMs: Float = 10f,
    val releaseMs: Float = 120f,
    val makeupGainDb: Float = 0f,
)

data class SpatialParams(
    val stereoWidth: Float = 1.0f,
    val crossfeedAmount: Float = 0.0f,
    val balance: Float = 0.0f,
    val eightDEnabled: Boolean = false,
    val eightDRateHz: Float = 0.15f,
    val monoFold: Boolean = false,
)

data class DspScenePreset(
    val id: String,
    val name: String,
    val eqGainsDb: List<Double> = List(10) { 0.0 },
    val preampDb: Double = 0.0,
    val reverb: ReverbParams = ReverbParams(),
    val compressor: CompressorParams = CompressorParams(),
    val spatial: SpatialParams = SpatialParams(),
) {
    fun toEqPreset(): EqPreset {
        val gains = eqGainsDb.take(BiquadFilterMath.ISO_10_BAND_HZ.size)
        val bands = BiquadFilterMath.ISO_10_BAND_HZ.mapIndexed { idx, freq ->
            EqBand(freqHz = freq, gainDb = gains.getOrElse(idx) { 0.0 }.coerceIn(-15.0, 15.0))
        }
        return EqPreset(name = name, preampDb = preampDb.coerceIn(-18.0, 6.0), bands = bands)
    }
}

/** 24 named DSP effect scene presets spanning EQ, reverb, dynamics, and spatial processing. */
object DspScenePresets {
    private val FLAT_GAINS = listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

    val ALL: List<DspScenePreset> = listOf(
        DspScenePreset("flat", "Flat", FLAT_GAINS),
        DspScenePreset(
            "studio", "Studio", listOf(0.5, 0.5, 0.0, 0.0, 0.0, 0.5, 0.5, 1.0, 1.0, 0.5), -0.5,
            ReverbParams(true, 0.08f, 0.55f, 8f, 0.7f),
            CompressorParams(true, -14f, 1.6f, 12f, 110f, 0.5f),
        ),
        DspScenePreset(
            "club", "Club", listOf(4.5, 4.0, 2.5, 0.5, -0.5, 0.5, 1.5, 2.5, 2.0, 1.5), -4.0,
            ReverbParams(true, 0.24f, 1.4f, 18f, 0.45f),
            CompressorParams(true, -16f, 3.0f, 8f, 100f, 2.0f),
            SpatialParams(stereoWidth = 1.15f),
        ),
        DspScenePreset(
            "room", "Room", listOf(0.5, 0.5, 0.0, 0.0, 0.0, 0.0, 0.0, -0.5, -0.5, -1.0), 0.0,
            ReverbParams(true, 0.16f, 0.75f, 10f, 0.6f),
        ),
        DspScenePreset(
            "hall", "Hall", listOf(1.0, 1.0, 0.5, 0.0, 0.0, 0.5, 1.0, 1.0, 0.5, 0.0), -1.0,
            reverb = ReverbParams(true, 0.32f, 2.4f, 28f, 0.4f),
            spatial = SpatialParams(stereoWidth = 1.2f),
        ),
        DspScenePreset(
            "plate", "Plate", listOf(-0.5, 0.0, 0.0, 0.5, 1.0, 1.5, 1.5, 1.0, 0.5, 0.0), -1.0,
            ReverbParams(true, 0.22f, 1.6f, 6f, 0.25f),
        ),
        DspScenePreset(
            "cathedral", "Cathedral", listOf(1.5, 1.0, 0.5, -0.5, 0.0, 0.5, 1.5, 2.0, 1.5, 1.0), -1.5,
            reverb = ReverbParams(true, 0.45f, 4.2f, 42f, 0.35f),
            spatial = SpatialParams(stereoWidth = 1.35f),
        ),
        DspScenePreset(
            "bass_boost", "Bass Boost", listOf(6.0, 5.5, 3.5, 1.5, 0.0, 0.0, 0.0, 0.5, 0.5, 0.0), -5.5,
            compressor = CompressorParams(true, -14f, 2.2f, 15f, 140f, 1.0f),
        ),
        DspScenePreset(
            "vocal_presence", "Vocal Presence", listOf(-2.0, -1.5, -0.5, 0.5, 2.0, 3.5, 4.0, 2.5, 1.0, 0.0), -3.0,
            compressor = CompressorParams(true, -18f, 2.5f, 10f, 120f, 1.5f),
        ),
        DspScenePreset(
            "night", "Night", listOf(-3.0, -2.0, 0.0, 1.0, 1.5, 1.5, 1.0, 0.0, -1.5, -2.5), -1.0,
            compressor = CompressorParams(true, -24f, 4.5f, 5f, 180f, 4.0f),
        ),
        DspScenePreset(
            "warm_vinyl", "Warm Vinyl", listOf(2.0, 2.5, 2.0, 1.0, 0.5, 0.0, -1.0, -2.0, -3.0, -4.0), -2.0,
            reverb = ReverbParams(true, 0.06f, 0.45f, 5f, 0.8f),
            spatial = SpatialParams(stereoWidth = 0.92f, crossfeedAmount = 0.15f),
        ),
        DspScenePreset(
            "concert", "Concert", listOf(2.5, 2.0, 1.0, 0.0, 0.5, 1.0, 2.0, 2.5, 2.0, 1.5), -2.0,
            reverb = ReverbParams(true, 0.28f, 2.0f, 24f, 0.45f),
            spatial = SpatialParams(stereoWidth = 1.25f),
        ),
        DspScenePreset(
            "live_arena", "Live Arena", listOf(3.0, 2.5, 1.5, 0.0, -0.5, 1.0, 2.0, 3.0, 2.5, 1.5), -2.5,
            ReverbParams(true, 0.36f, 2.9f, 34f, 0.4f),
            CompressorParams(true, -16f, 2.4f, 10f, 130f, 1.5f),
            SpatialParams(stereoWidth = 1.3f),
        ),
        DspScenePreset(
            "wide_stereo", "Wide Stereo", listOf(0.5, 0.5, 0.0, 0.0, 0.0, 0.5, 1.0, 1.5, 1.5, 1.0), -1.0,
            spatial = SpatialParams(stereoWidth = 1.55f),
        ),
        DspScenePreset(
            "crossfeed", "Crossfeed", FLAT_GAINS, 0.0,
            spatial = SpatialParams(stereoWidth = 0.95f, crossfeedAmount = 0.45f),
        ),
        DspScenePreset(
            "8d_spatial", "8D Spatial", listOf(1.0, 1.0, 0.5, 0.0, 0.0, 0.5, 1.0, 1.5, 1.5, 1.0), -1.0,
            ReverbParams(true, 0.26f, 1.9f, 22f, 0.5f),
            spatial = SpatialParams(stereoWidth = 1.4f, eightDEnabled = true, eightDRateHz = 0.12f),
        ),
        DspScenePreset(
            "mono_fold", "Mono Fold", FLAT_GAINS, 0.0,
            spatial = SpatialParams(stereoWidth = 0.0f, monoFold = true),
        ),
        DspScenePreset(
            "podcast_voice", "Podcast Voice", listOf(-4.5, -3.0, -1.0, 1.0, 2.5, 3.5, 3.0, 1.5, -1.0, -2.5), -2.0,
            compressor = CompressorParams(true, -22f, 3.8f, 6f, 140f, 3.0f),
            spatial = SpatialParams(stereoWidth = 0.5f),
        ),
        DspScenePreset(
            "lo_fi", "Lo-Fi", listOf(-2.5, 1.0, 2.5, 2.0, 1.0, -0.5, -2.0, -4.0, -6.0, -8.0), -1.5,
            reverb = ReverbParams(true, 0.14f, 0.9f, 12f, 0.85f),
            spatial = SpatialParams(stereoWidth = 0.8f, crossfeedAmount = 0.2f),
        ),
        DspScenePreset(
            "electronic", "Electronic", listOf(4.5, 3.5, 1.5, -0.5, -1.0, 0.5, 2.0, 3.5, 3.5, 2.5), -4.0,
            compressor = CompressorParams(true, -14f, 2.6f, 8f, 95f, 1.5f),
            spatial = SpatialParams(stereoWidth = 1.2f),
        ),
        DspScenePreset(
            "classical", "Classical", listOf(1.0, 0.5, 0.0, 0.0, 0.0, 0.0, 0.5, 1.5, 2.0, 2.5), -1.5,
            reverb = ReverbParams(true, 0.2f, 1.8f, 20f, 0.5f),
            spatial = SpatialParams(stereoWidth = 1.1f),
        ),
        DspScenePreset(
            "rock", "Rock", listOf(3.5, 2.5, 1.0, -0.5, -1.0, 0.5, 2.0, 3.0, 3.0, 2.0), -3.0,
            compressor = CompressorParams(true, -15f, 2.4f, 10f, 110f, 1.0f),
        ),
        DspScenePreset(
            "acoustic", "Acoustic", listOf(1.5, 1.0, 0.5, 1.0, 1.5, 1.5, 2.0, 2.5, 2.0, 1.0), -2.0,
            ReverbParams(true, 0.12f, 1.0f, 14f, 0.6f),
        ),
        DspScenePreset("custom", "Custom", FLAT_GAINS),
    )

    private val byIdMap = ALL.associateBy { it.id.lowercase(Locale.ROOT) }
    private val byNameMap = ALL.associateBy { it.name.lowercase(Locale.ROOT) }

    fun byId(id: String): DspScenePreset? = byIdMap[id.trim().lowercase(Locale.ROOT)]
    fun byName(name: String): DspScenePreset? = byNameMap[name.trim().lowercase(Locale.ROOT)]
}
