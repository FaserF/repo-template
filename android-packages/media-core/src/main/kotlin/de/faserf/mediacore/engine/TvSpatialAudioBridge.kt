// SPDX-License-Identifier: MIT
package de.faserf.mediacore.engine

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaCodecList
import android.media.Spatializer
import android.os.Build
import androidx.annotation.RequiresApi
import java.util.Locale

/** Ordered spatial audio playback tiers from Google TV 16 IAMF/Eclipsa down to pure DSP fallback. */
enum class SpatialAudioTier {
    /** Google TV 16+ native IAMF / Eclipsa Audio codec & output support. */
    IAMF_ECLIPSA_NATIVE,

    /** Android 12L+ (API 32+) `AudioManager.getSpatializer()` active & available. */
    PLATFORM_SPATIALIZER,

    /** HDMI / ARC / eARC device advertising `ENCODING_E_AC3_JOC` (Dolby Atmos). */
    HDMI_PASSTHROUGH_ATMOS,

    /** HDMI / ARC / eARC device advertising `ENCODING_DTS_HD`. */
    HDMI_PASSTHROUGH_DTS_HD,

    /** Universal fallback using [DspScenePresets] virtual spatializer scene. */
    DSP_VIRTUAL_FALLBACK,
}

/** Snapshot of probed TV spatial audio capabilities and selected playback tier. */
data class SpatialAudioProbeResult(
    val sdkInt: Int,
    val tier: SpatialAudioTier,
    val hasIamfEclipsaCodec: Boolean,
    val hasIamfAudioEncoding: Boolean,
    val hasPlatformSpatializer: Boolean,
    val hasHdmiAtmos: Boolean,
    val hasHdmiDtsHd: Boolean,
    val fallbackDspPreset: DspScenePreset = DspScenePresets.byId("wide_stereo") ?: DspScenePresets.ALL.first(),
)

const val TV_IAMF_MIN_SDK: Int = 36

/** Pure-JVM priority selector returning the best available [SpatialAudioTier]. */
fun selectSpatialAudioTier(
    hasIamfEclipsa: Boolean,
    hasPlatformSpatializer: Boolean,
    hasHdmiAtmos: Boolean,
    hasHdmiDtsHd: Boolean,
): SpatialAudioTier = when {
    hasIamfEclipsa -> SpatialAudioTier.IAMF_ECLIPSA_NATIVE
    hasPlatformSpatializer -> SpatialAudioTier.PLATFORM_SPATIALIZER
    hasHdmiAtmos -> SpatialAudioTier.HDMI_PASSTHROUGH_ATMOS
    hasHdmiDtsHd -> SpatialAudioTier.HDMI_PASSTHROUGH_DTS_HD
    else -> SpatialAudioTier.DSP_VIRTUAL_FALLBACK
}

/** Pure-JVM check matching codec MIME types or decoder names for IAMF / Eclipsa Audio. */
fun isIamfOrEclipsaCodecDescriptor(mimeTypes: Iterable<String>, codecName: String): Boolean {
    val lowerName = codecName.lowercase(Locale.ROOT)
    if (lowerName.contains("iamf") || lowerName.contains("eclipsa")) return true
    return mimeTypes.any { mime ->
        val lower = mime.lowercase(Locale.ROOT)
        lower == "audio/iamf" || lower.contains("iamf") || lower.contains("eclipsa")
    }
}

/** Pure-JVM helper inspecting an audio encoding array for HDMI Atmos (`E_AC3_JOC`) or `DTS_HD`. */
fun detectHdmiEncodings(
    encodings: IntArray,
    atmosEncoding: Int = AudioFormat.ENCODING_E_AC3_JOC,
    dtsHdEncoding: Int = AudioFormat.ENCODING_DTS_HD,
): Pair<Boolean, Boolean> {
    var hasAtmos = false
    var hasDtsHd = false
    for (enc in encodings) {
        if (enc == atmosEncoding) hasAtmos = true
        if (enc == dtsHdEncoding) hasDtsHd = true
    }
    return hasAtmos to hasDtsHd
}

@RequiresApi(32)
private object Api32SpatializerOps {
    fun isPlatformSpatializerReady(audioManager: AudioManager): Boolean = runCatching {
        val sp = audioManager.spatializer
        sp.immersiveAudioLevel != Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE &&
            sp.isAvailable &&
            sp.isEnabled
    }.getOrDefault(false)
}

/**
 * Spatial audio capability probe for Google TV 11–16+:
 * - TV 16 (API 36+): IAMF & Eclipsa Audio via `MediaCodecList` + `AudioFormat` reflective encoding check
 * - TV 11–15 (API 30–35): `AudioManager.getSpatializer()` (API 32+) + HDMI `E_AC3_JOC` / `DTS_HD`
 * - Fallback: [DspScenePresets] virtual spatializer preset
 */
object TvSpatialAudioBridge {
    private val IAMF_ENCODING_FIELD_NAMES = listOf(
        "ENCODING_IAMF_SIMPLE_PROFILE",
        "ENCODING_IAMF_BASE_PROFILE",
        "ENCODING_IAMF_BASE_ENHANCED_PROFILE",
    )

    private fun resolveIamfEncodingConstants(): Set<Int> = buildSet {
        for (name in IAMF_ENCODING_FIELD_NAMES) {
            runCatching {
                val field = AudioFormat::class.java.getField(name)
                add(field.getInt(null))
            }
        }
    }

    private fun probeIamfEclipsaCodec(): Boolean = runCatching {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        codecList.codecInfos.any { info ->
            !info.isEncoder && isIamfOrEclipsaCodecDescriptor(info.supportedTypes.asList(), info.name)
        }
    }.getOrDefault(false)

    private fun isHdmiOutputDevice(device: AudioDeviceInfo): Boolean {
        val type = device.type
        if (type == AudioDeviceInfo.TYPE_HDMI || type == AudioDeviceInfo.TYPE_HDMI_ARC) return true
        return Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_HDMI_EARC
    }

    fun probe(
        context: Context,
        preferredDspFallbackId: String = "wide_stereo",
    ): SpatialAudioProbeResult {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val iamfEncodings = resolveIamfEncodingConstants()
        val hasIamfCodec = probeIamfEclipsaCodec()

        var hasIamfEncoding = false
        var hasHdmiAtmos = false
        var hasHdmiDtsHd = false

        if (audioManager != null) {
            val outputs = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
                .getOrDefault(emptyArray())
            for (device in outputs) {
                val encodings = runCatching { device.encodings }.getOrDefault(IntArray(0))
                if (iamfEncodings.isNotEmpty() && encodings.any { it in iamfEncodings }) {
                    hasIamfEncoding = true
                }
                if (isHdmiOutputDevice(device)) {
                    val (atmos, dtsHd) = detectHdmiEncodings(encodings)
                    if (atmos) hasHdmiAtmos = true
                    if (dtsHd) hasHdmiDtsHd = true
                }
            }
        }

        val hasSpatializer = if (audioManager != null && Build.VERSION.SDK_INT >= 32) {
            Api32SpatializerOps.isPlatformSpatializerReady(audioManager)
        } else {
            false
        }

        val hasIamfEclipsa = (Build.VERSION.SDK_INT >= TV_IAMF_MIN_SDK || hasIamfEncoding) &&
            (hasIamfCodec || hasIamfEncoding)

        val tier = selectSpatialAudioTier(
            hasIamfEclipsa = hasIamfEclipsa,
            hasPlatformSpatializer = hasSpatializer,
            hasHdmiAtmos = hasHdmiAtmos,
            hasHdmiDtsHd = hasHdmiDtsHd,
        )

        val fallbackPreset = DspScenePresets.byId(preferredDspFallbackId)
            ?: DspScenePresets.byId("wide_stereo")
            ?: DspScenePresets.ALL.first()

        return SpatialAudioProbeResult(
            sdkInt = Build.VERSION.SDK_INT,
            tier = tier,
            hasIamfEclipsaCodec = hasIamfCodec,
            hasIamfAudioEncoding = hasIamfEncoding,
            hasPlatformSpatializer = hasSpatializer,
            hasHdmiAtmos = hasHdmiAtmos,
            hasHdmiDtsHd = hasHdmiDtsHd,
            fallbackDspPreset = fallbackPreset,
        )
    }
}
