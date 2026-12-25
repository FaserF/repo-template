// SPDX-License-Identifier: MIT
package de.faserf.mediacore.engine

import java.util.Locale
import kotlin.math.min

enum class HeadphoneFormFactor { OVER_EAR, ON_EAR, IN_EAR, TRUE_WIRELESS }

data class AutoEqProfile(
    val id: String,
    val modelName: String,
    val brand: String,
    val formFactor: HeadphoneFormFactor,
    val eqPreset: EqPreset,
    val sourceTag: String = "AutoEq",
)

/**
 * Offline AutoEq parametric profile parser (`Preamp:` + `Filter N: ON PK/LSC/HSC/LP/HP ...`)
 * plus a built-in starter headphone database.
 */
object AutoEqDatabase {
    private val PREAMP_RE = Regex("""(?i)Preamp:\s*([-+]?\d+(?:\.\d+)?)\s*dB""")
    private val FILTER_RE = Regex(
        """(?i)Filter\s+\d+:\s*(ON|OFF)\s+(PK|LSC|HSC|LP|HP)\s+Fc\s+(\d+(?:\.\d+)?)\s*Hz\s+Gain\s*([-+]?\d+(?:\.\d+)?)\s*dB\s+Q\s+(\d+(?:\.\d+)?)""",
    )

    fun parseParametricProfile(
        id: String,
        modelName: String,
        brand: String,
        parametricText: String,
        formFactor: HeadphoneFormFactor = HeadphoneFormFactor.OVER_EAR,
    ): AutoEqProfile {
        val preamp = PREAMP_RE.find(parametricText)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val bands = FILTER_RE.findAll(parametricText).mapNotNull { mr ->
            if (!mr.groupValues[1].equals("ON", ignoreCase = true)) return@mapNotNull null
            val kind = when (mr.groupValues[2].uppercase(Locale.ROOT)) {
                "PK" -> FilterKind.PEAKING
                "LSC" -> FilterKind.LOW_SHELF
                "HSC" -> FilterKind.HIGH_SHELF
                "LP" -> FilterKind.LOW_PASS
                "HP" -> FilterKind.HIGH_PASS
                else -> return@mapNotNull null
            }
            EqBand(
                freqHz = mr.groupValues[3].toDoubleOrNull() ?: return@mapNotNull null,
                gainDb = (mr.groupValues[4].toDoubleOrNull() ?: 0.0).coerceIn(-18.0, 18.0),
                q = (mr.groupValues[5].toDoubleOrNull() ?: 1.0).coerceIn(0.1, 18.0),
                kind = kind,
            )
        }.toList()
        return AutoEqProfile(
            id = id,
            modelName = modelName,
            brand = brand,
            formFactor = formFactor,
            eqPreset = EqPreset(name = "$brand $modelName", preampDb = preamp.coerceIn(-18.0, 6.0), bands = bands),
        )
    }

    val STARTER_PROFILES: List<AutoEqProfile> = listOf(
        parseParametricProfile(
            "sony_wh1000xm5", "WH-1000XM5", "Sony",
            "Preamp: -4.2 dB\nFilter 1: ON LSC Fc 105 Hz Gain -3.2 dB Q 0.70\nFilter 2: ON PK Fc 240 Hz Gain -2.4 dB Q 1.10\nFilter 3: ON PK Fc 2900 Hz Gain 3.8 dB Q 1.80\nFilter 4: ON HSC Fc 9500 Hz Gain 2.0 dB Q 0.70",
            HeadphoneFormFactor.OVER_EAR,
        ),
        parseParametricProfile(
            "sony_wh1000xm4", "WH-1000XM4", "Sony",
            "Preamp: -4.8 dB\nFilter 1: ON PK Fc 125 Hz Gain -4.5 dB Q 0.90\nFilter 2: ON PK Fc 3200 Hz Gain 4.2 dB Q 1.60\nFilter 3: ON HSC Fc 10000 Hz Gain 2.5 dB Q 0.70",
            HeadphoneFormFactor.OVER_EAR,
        ),
        parseParametricProfile(
            "apple_airpods_pro_2", "AirPods Pro 2", "Apple",
            "Preamp: -2.4 dB\nFilter 1: ON LSC Fc 85 Hz Gain -1.2 dB Q 0.70\nFilter 2: ON PK Fc 2500 Hz Gain 1.8 dB Q 1.40\nFilter 3: ON PK Fc 6200 Hz Gain -1.6 dB Q 2.40",
            HeadphoneFormFactor.TRUE_WIRELESS,
        ),
        parseParametricProfile(
            "sennheiser_hd650", "HD 650", "Sennheiser",
            "Preamp: -5.4 dB\nFilter 1: ON LSC Fc 95 Hz Gain 5.2 dB Q 0.70\nFilter 2: ON PK Fc 220 Hz Gain -1.8 dB Q 1.20\nFilter 3: ON PK Fc 4400 Hz Gain 2.2 dB Q 1.90",
            HeadphoneFormFactor.OVER_EAR,
        ),
        parseParametricProfile(
            "sennheiser_hd600", "HD 600", "Sennheiser",
            "Preamp: -5.8 dB\nFilter 1: ON LSC Fc 90 Hz Gain 5.5 dB Q 0.70\nFilter 2: ON PK Fc 3400 Hz Gain -1.5 dB Q 2.20\nFilter 3: ON HSC Fc 11000 Hz Gain 1.5 dB Q 0.70",
            HeadphoneFormFactor.OVER_EAR,
        ),
        parseParametricProfile(
            "ath_m50x", "ATH-M50x", "Audio-Technica",
            "Preamp: -3.5 dB\nFilter 1: ON PK Fc 110 Hz Gain -2.5 dB Q 1.10\nFilter 2: ON PK Fc 420 Hz Gain 1.8 dB Q 1.40\nFilter 3: ON PK Fc 4800 Hz Gain -2.8 dB Q 2.50",
            HeadphoneFormFactor.OVER_EAR,
        ),
        parseParametricProfile(
            "beyer_dt770_pro", "DT 770 Pro", "Beyerdynamic",
            "Preamp: -3.6 dB\nFilter 1: ON PK Fc 210 Hz Gain 2.4 dB Q 1.50\nFilter 2: ON PK Fc 8400 Hz Gain -4.5 dB Q 3.20\nFilter 3: ON LSC Fc 80 Hz Gain 1.5 dB Q 0.70",
            HeadphoneFormFactor.OVER_EAR,
        ),
        parseParametricProfile(
            "bose_qc_ultra", "QuietComfort Ultra", "Bose",
            "Preamp: -3.0 dB\nFilter 1: ON PK Fc 140 Hz Gain -2.2 dB Q 1.00\nFilter 2: ON PK Fc 2800 Hz Gain 2.6 dB Q 1.60\nFilter 3: ON PK Fc 7200 Hz Gain -1.8 dB Q 2.80",
            HeadphoneFormFactor.OVER_EAR,
        ),
        parseParametricProfile(
            "samsung_buds2_pro", "Galaxy Buds2 Pro", "Samsung",
            "Preamp: -2.0 dB\nFilter 1: ON LSC Fc 90 Hz Gain -1.5 dB Q 0.70\nFilter 2: ON PK Fc 7800 Hz Gain -2.4 dB Q 3.00",
            HeadphoneFormFactor.TRUE_WIRELESS,
        ),
        parseParametricProfile(
            "moondrop_chu_2", "Chu II", "Moondrop",
            "Preamp: -2.2 dB\nFilter 1: ON PK Fc 160 Hz Gain -1.2 dB Q 1.20\nFilter 2: ON PK Fc 3000 Hz Gain 1.4 dB Q 1.80\nFilter 3: ON PK Fc 11500 Hz Gain -1.8 dB Q 2.40",
            HeadphoneFormFactor.IN_EAR,
        ),
    )

    fun findById(id: String): AutoEqProfile? =
        STARTER_PROFILES.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }

    fun search(query: String): List<AutoEqProfile> {
        val tokens = query.trim().lowercase(Locale.ROOT).split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return STARTER_PROFILES
        return STARTER_PROFILES.filter { p ->
            val hay = "${p.brand} ${p.modelName} ${p.id}".lowercase(Locale.ROOT)
            tokens.all { hay.contains(it) }
        }
    }
}

enum class AudioOutputRoute {
    PHONE_SPEAKER,
    WIRED_HEADSET,
    BLUETOOTH_A2DP,
    BLUETOOTH_LE_AUDIO,
    USB_DAC,
    HDMI_ARC,
    CAST_DEVICE,
    ANDROID_AUTO,
}

data class DeviceAudioProfile(
    val route: AudioOutputRoute,
    val deviceKey: String = "",
    val scenePresetId: String = "flat",
    val autoEqProfileId: String? = null,
    val bitPerfectPreferred: Boolean = false,
    val offloadAllowed: Boolean = true,
    val targetLufs: Double = -14.0,
)

/** Routes DSP scenes, AutoEq profiles, and offload flags by exact device key or output route. */
class PerDeviceProfileRouter(
    private val defaultProfile: DeviceAudioProfile = DeviceAudioProfile(AudioOutputRoute.PHONE_SPEAKER),
) {
    private val routeProfiles = LinkedHashMap<AudioOutputRoute, DeviceAudioProfile>()
    private val deviceProfiles = LinkedHashMap<String, DeviceAudioProfile>()

    fun putRouteProfile(profile: DeviceAudioProfile) {
        routeProfiles[profile.route] = profile
    }

    fun putDeviceProfile(deviceKey: String, profile: DeviceAudioProfile) {
        val key = deviceKey.trim().lowercase(Locale.ROOT)
        if (key.isNotEmpty()) deviceProfiles[key] = profile.copy(deviceKey = deviceKey.trim())
    }

    fun resolve(route: AudioOutputRoute, deviceKey: String = ""): DeviceAudioProfile {
        val key = deviceKey.trim().lowercase(Locale.ROOT)
        if (key.isNotEmpty()) deviceProfiles[key]?.let { return it }
        return routeProfiles[route] ?: defaultProfile.copy(route = route)
    }
}

enum class KaraokeMode {
    OFF,
    MID_SIDE_DSP,
    ONNX_STUDIO_FULL_FLEET,
}

data class StemMixLevels(
    val vocalsGain: Float = 0.0f,
    val drumsGain: Float = 1.0f,
    val bassGain: Float = 1.0f,
    val otherGain: Float = 1.0f,
)

/**
 * Capability boundary separating lean `tvOnly` builds (Mid-Side DSP, zero ONNX bloat)
 * from `fullFleet` smartphone builds that plug in ONNX Studio stem separation.
 */
interface OnnxAudioSeparationCapability {
    val isAvailable: Boolean
    val modelVersion: String
    fun supportedModes(): Set<KaraokeMode>
    fun separateInterleavedStereo(pcm: FloatArray, sampleRateHz: Int, mix: StemMixLevels): FloatArray
}

object NoOpOnnxAudioSeparation : OnnxAudioSeparationCapability {
    override val isAvailable: Boolean = false
    override val modelVersion: String = "none"
    override fun supportedModes(): Set<KaraokeMode> = setOf(KaraokeMode.OFF, KaraokeMode.MID_SIDE_DSP)
    override fun separateInterleavedStereo(pcm: FloatArray, sampleRateHz: Int, mix: StemMixLevels): FloatArray = pcm.copyOf()
}

object KaraokeRouter {
    fun resolveEffectiveMode(
        requested: KaraokeMode,
        onnxCapability: OnnxAudioSeparationCapability,
    ): KaraokeMode = when (requested) {
        KaraokeMode.OFF -> KaraokeMode.OFF
        KaraokeMode.MID_SIDE_DSP -> KaraokeMode.MID_SIDE_DSP
        KaraokeMode.ONNX_STUDIO_FULL_FLEET ->
            if (onnxCapability.isAvailable && KaraokeMode.ONNX_STUDIO_FULL_FLEET in onnxCapability.supportedModes()) {
                KaraokeMode.ONNX_STUDIO_FULL_FLEET
            } else {
                KaraokeMode.MID_SIDE_DSP
            }
    }

    /** Clean-room Mid-Side vocal suppression (`M=(L+R)/2`, `S=(L-R)/2`) for zero-ONNX builds. */
    fun applyMidSideVocalSuppression(interleavedStereo: FloatArray, suppressionStrength: Float = 0.85f) {
        val s = suppressionStrength.coerceIn(0f, 1f)
        val midKeep = 1.0f - s
        var i = 0
        while (i + 1 < interleavedStereo.size) {
            val l = interleavedStereo[i]
            val r = interleavedStereo[i + 1]
            val mid = 0.5f * (l + r) * midKeep
            val side = 0.5f * (l - r)
            interleavedStereo[i] = (mid + side).coerceIn(-1f, 1f)
            interleavedStereo[i + 1] = (mid - side).coerceIn(-1f, 1f)
            i += 2
        }
    }
}

enum class AudioOutputPath { BIT_PERFECT_USB_BYPASS, HARDWARE_OFFLOAD, PCM_DSP_PIPELINE }

data class AudioPipelineContext(
    val route: AudioOutputRoute,
    val sampleRateHz: Int = 48_000,
    val bitDepth: Int = 16,
    val dspEffectsActive: Boolean = false,
    val eqActive: Boolean = false,
    val karaokeMode: KaraokeMode = KaraokeMode.OFF,
    val crossfadeActive: Boolean = false,
    val bitPerfectRequested: Boolean = false,
    val offloadRequested: Boolean = false,
)

data class AudioPipelineDecision(
    val path: AudioOutputPath,
    val bypassDsp: Boolean,
    val enableAudioOffload: Boolean,
    val reason: String,
)

object AudioOutputPolicy {
    fun decide(ctx: AudioPipelineContext): AudioPipelineDecision {
        val needsPcmDsp = ctx.dspEffectsActive || ctx.eqActive || ctx.karaokeMode != KaraokeMode.OFF || ctx.crossfadeActive
        if (ctx.route == AudioOutputRoute.USB_DAC && ctx.bitPerfectRequested) {
            return AudioPipelineDecision(AudioOutputPath.BIT_PERFECT_USB_BYPASS, bypassDsp = true, enableAudioOffload = false, reason = "usb_bit_perfect")
        }
        if (ctx.bitDepth >= 24 && !needsPcmDsp && ctx.route == AudioOutputRoute.USB_DAC) {
            return AudioPipelineDecision(AudioOutputPath.BIT_PERFECT_USB_BYPASS, bypassDsp = true, enableAudioOffload = false, reason = "hi_res_usb_direct")
        }
        if (ctx.offloadRequested && !needsPcmDsp) {
            return AudioPipelineDecision(AudioOutputPath.HARDWARE_OFFLOAD, bypassDsp = true, enableAudioOffload = true, reason = "hardware_audio_offload")
        }
        return AudioPipelineDecision(
            path = AudioOutputPath.PCM_DSP_PIPELINE,
            bypassDsp = !needsPcmDsp && ctx.bitDepth >= 24,
            enableAudioOffload = false,
            reason = if (needsPcmDsp) "active_dsp_chain" else "standard_pcm_pipeline",
        )
    }
}

enum class LoudnessNormalizationMode { OFF, TRACK, ALBUM, AUTO }

data class TrackLoudnessEntry(
    val trackId: String,
    val albumId: String? = null,
    val trackLufs: Double? = null,
    val albumLufs: Double? = null,
    val truePeakLinear: Double? = null,
)

enum class PauseWhenMutedAction { NONE, SCHEDULE_PAUSE, PAUSE_NOW, RESUME_ON_UNMUTE }

class PauseWhenMutedPolicy(
    var enabled: Boolean = true,
    private val debounceMs: Long = 1_500L,
    private val muteThreshold: Float = 0.001f,
) {
    private var mutedSinceMs: Long? = null
    private var pausedByMutePolicy: Boolean = false

    fun evaluate(volume: Float, isPlaying: Boolean, nowMs: Long): PauseWhenMutedAction {
        if (!enabled) {
            reset()
            return PauseWhenMutedAction.NONE
        }
        val muted = volume <= muteThreshold
        if (muted) {
            if (!isPlaying) return PauseWhenMutedAction.NONE
            val started = mutedSinceMs
            if (started == null) {
                mutedSinceMs = nowMs
                return if (debounceMs <= 0L) {
                    pausedByMutePolicy = true
                    PauseWhenMutedAction.PAUSE_NOW
                } else {
                    PauseWhenMutedAction.SCHEDULE_PAUSE
                }
            }
            return if (nowMs - started >= debounceMs) {
                pausedByMutePolicy = true
                PauseWhenMutedAction.PAUSE_NOW
            } else {
                PauseWhenMutedAction.SCHEDULE_PAUSE
            }
        }
        mutedSinceMs = null
        if (pausedByMutePolicy && !isPlaying) {
            pausedByMutePolicy = false
            return PauseWhenMutedAction.RESUME_ON_UNMUTE
        }
        pausedByMutePolicy = false
        return PauseWhenMutedAction.NONE
    }

    fun reset() {
        mutedSinceMs = null
        pausedByMutePolicy = false
    }
}

/**
 * Tracks learned per-track/album LUFS loudness targets and per-track intro start-time offsets.
 */
class LearnedPlaybackPreferences {
    private val loudnessByTrack = LinkedHashMap<String, TrackLoudnessEntry>()
    private val albumLufsMap = LinkedHashMap<String, Double>()
    private val introOffsetsMs = LinkedHashMap<String, Long>()

    fun recordLoudness(entry: TrackLoudnessEntry) {
        val key = entry.trackId.trim()
        if (key.isEmpty()) return
        loudnessByTrack[key] = entry
        if (!entry.albumId.isNullOrBlank() && entry.albumLufs != null && !entry.albumLufs.isNaN()) {
            albumLufsMap[entry.albumId.trim()] = entry.albumLufs
        }
    }

    fun computeLinearGain(
        trackId: String,
        albumId: String? = null,
        mode: LoudnessNormalizationMode = LoudnessNormalizationMode.AUTO,
        isAlbumPlayback: Boolean = false,
        targetLufs: Double = -14.0,
        peakCeilingLinear: Double = 0.8913,
    ): Double {
        if (mode == LoudnessNormalizationMode.OFF) return 1.0
        val entry = loudnessByTrack[trackId.trim()]
        val albumKey = (albumId ?: entry?.albumId)?.trim().orEmpty()
        val albumLufs = entry?.albumLufs ?: albumLufsMap[albumKey]
        val measured = when (mode) {
            LoudnessNormalizationMode.OFF -> null
            LoudnessNormalizationMode.TRACK -> entry?.trackLufs ?: albumLufs
            LoudnessNormalizationMode.ALBUM -> albumLufs ?: entry?.trackLufs
            LoudnessNormalizationMode.AUTO -> if (isAlbumPlayback) (albumLufs ?: entry?.trackLufs) else (entry?.trackLufs ?: albumLufs)
        }
        val rawGain = BiquadFilterMath.lufsTargetLinearGain(measured, targetLufs)
        val peak = entry?.truePeakLinear?.takeIf { it > 1e-4 } ?: return rawGain
        return min(rawGain, peakCeilingLinear / peak)
    }

    fun setIntroStartOffsetMs(trackId: String, offsetMs: Long) {
        val key = trackId.trim()
        if (key.isEmpty()) return
        val clamped = offsetMs.coerceIn(0L, 180_000L)
        if (clamped == 0L) introOffsetsMs.remove(key) else introOffsetsMs[key] = clamped
    }

    fun getIntroStartOffsetMs(trackId: String): Long = introOffsetsMs[trackId.trim()] ?: 0L
}
