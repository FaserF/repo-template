// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import org.json.JSONArray
import org.json.JSONObject

/**
 * Hardware/software video decoder resolution limit for a single codec.
 */
data class CodecResolutionCap(
    val codec: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBitDepth: Int = 10,
    val enabled: Boolean = true,
)

/**
 * Client video codec capabilities used to build accurate Jellyfin/Emby `DeviceProfile` JSON.
 */
data class VideoCodecCapabilities(
    val h264: CodecResolutionCap = CodecResolutionCap("h264", maxWidth = 3840, maxHeight = 2160, maxBitDepth = 8),
    val hevc: CodecResolutionCap = CodecResolutionCap("hevc", maxWidth = 3840, maxHeight = 2160, maxBitDepth = 10),
    val av1: CodecResolutionCap = CodecResolutionCap("av1", maxWidth = 3840, maxHeight = 2160, maxBitDepth = 10),
    val excludeAv1ForEmby: Boolean = false,
    val audioCodecs: List<String> = DEFAULT_AUDIO_CODECS,
    val directPlayContainers: List<String> = DEFAULT_VIDEO_CONTAINERS,
) {
    fun activeVideoCaps(isEmby: Boolean = false): List<CodecResolutionCap> = buildList {
        if (h264.enabled) add(h264)
        if (hevc.enabled) add(hevc)
        val allowAv1 = av1.enabled && !(isEmby && excludeAv1ForEmby)
        if (allowAv1) add(av1)
    }

    fun activeVideoCodecNames(isEmby: Boolean = false): List<String> =
        activeVideoCaps(isEmby).map { it.codec }

    companion object {
        val DEFAULT_AUDIO_CODECS = listOf("aac", "mp3", "ac3", "eac3", "flac", "opus", "vorbis", "dca", "truehd", "pcm")
        val DEFAULT_VIDEO_CONTAINERS = listOf("mp4", "mkv", "mov", "webm", "ts", "m2ts")
        val DEFAULT = VideoCodecCapabilities()
    }
}

/**
 * Clean-room builder for Jellyfin & Emby `DeviceProfile` payloads covering codec caps,
 * fMP4 vs TS HLS transcoding rules (including Live TV TS-only), Embed + External
 * subtitle profiles, and progressive MPEG-TS offline download profiles.
 */
object JellyfinDeviceProfile {
    val EMBED_SUBTITLE_FORMATS = listOf("srt", "ass", "ssa", "vtt", "subrip", "pgssub", "dvdsub")
    val EXTERNAL_SUBTITLE_FORMATS = listOf("srt", "ass", "ssa", "vtt", "subrip", "pgssub", "dvdsub")
    private const val DEFAULT_MAX_BITRATE_BPS = 120_000_000L

    fun build(
        quality: StreamQualityPreset = StreamQualityPreset.ORIGINAL,
        codecCaps: VideoCodecCapabilities = VideoCodecCapabilities.DEFAULT,
        isLiveTv: Boolean = false,
        isEmby: Boolean = false,
        preferFmp4Hls: Boolean = true,
    ): JSONObject {
        val maxBitrate = quality.maxBitrateBps ?: DEFAULT_MAX_BITRATE_BPS
        val activeCodecs = codecCaps.activeVideoCodecNames(isEmby = isEmby)
        val videoCodecCsv = activeCodecs.joinToString(",")
        val audioCodecCsv = codecCaps.audioCodecs.joinToString(",")

        val directPlayProfiles = JSONArray().apply {
            if (!isLiveTv) {
                put(
                    JSONObject().apply {
                        put("Container", codecCaps.directPlayContainers.joinToString(","))
                        put("Type", "Video")
                        if (videoCodecCsv.isNotEmpty()) put("VideoCodec", videoCodecCsv)
                        put("AudioCodec", audioCodecCsv)
                    },
                )
            }
            put(
                JSONObject().apply {
                    put("Container", "mp3,flac,aac,m4a,ogg,opus,wav")
                    put("Type", "Audio")
                },
            )
        }

        val transcodingProfiles = buildTranscodingProfiles(
            activeCodecs = activeCodecs,
            audioCodecs = codecCaps.audioCodecs,
            isLiveTv = isLiveTv,
            preferFmp4Hls = preferFmp4Hls,
        )

        val codecProfiles = buildCodecProfiles(
            codecCaps = codecCaps,
            quality = quality,
            isEmby = isEmby,
        )

        return JSONObject().apply {
            put("Name", if (isLiveTv) "FaserF Cinema LiveTV" else "FaserF Cinema")
            put("MaxStreamingBitrate", maxBitrate)
            put("MaxStaticBitrate", maxBitrate)
            put("MusicStreamingTranscodingBitrate", 320_000)
            put("DirectPlayProfiles", directPlayProfiles)
            put("TranscodingProfiles", transcodingProfiles)
            put("CodecProfiles", codecProfiles)
            put("SubtitleProfiles", buildSubtitleProfiles())
        }
    }

    /**
     * Builds a progressive MPEG-TS download transcode profile for reliable offline caching.
     */
    fun buildDownloadTranscodeProfile(
        quality: StreamQualityPreset = StreamQualityPreset.Q_1080P_10M,
        codecCaps: VideoCodecCapabilities = VideoCodecCapabilities.DEFAULT,
        isEmby: Boolean = false,
    ): JSONObject {
        val maxBitrate = quality.maxBitrateBps ?: 10_000_000L
        val allowedCodecs = codecCaps.activeVideoCodecNames(isEmby = isEmby)
        val videoCodec = when {
            "h264" in allowedCodecs -> "h264"
            allowedCodecs.isNotEmpty() -> allowedCodecs.first()
            else -> "h264"
        }
        val profile = JSONObject().apply {
            put("Container", "ts")
            put("Type", "Video")
            put("Protocol", "http")
            put("VideoCodec", videoCodec)
            put("AudioCodec", "aac")
            put("Context", "Static")
            put("MaxAudioChannels", "2")
            put("CopyTimestamps", true)
            put("BreakOnNonKeyFrames", false)
            put("EnableMpegtsM2TsMode", false)
            put("EstimateContentLength", true)
            put("TranscodeSeekInfo", "Bytes")
        }
        return JSONObject().apply {
            put("Name", "FaserF Cinema Offline Download")
            put("MaxStreamingBitrate", maxBitrate)
            put("MaxStaticBitrate", maxBitrate)
            put("DirectPlayProfiles", JSONArray())
            put("TranscodingProfiles", JSONArray().put(profile))
            put("CodecProfiles", buildCodecProfiles(codecCaps, quality, isEmby))
            put("SubtitleProfiles", buildSubtitleProfiles())
        }
    }

    fun buildSubtitleProfiles(): JSONArray = JSONArray().apply {
        for (format in EMBED_SUBTITLE_FORMATS) {
            put(JSONObject().put("Format", format).put("Method", "Embed"))
        }
        for (format in EXTERNAL_SUBTITLE_FORMATS) {
            put(JSONObject().put("Format", format).put("Method", "External"))
        }
    }

    private fun buildTranscodingProfiles(
        activeCodecs: List<String>,
        audioCodecs: List<String>,
        isLiveTv: Boolean,
        preferFmp4Hls: Boolean,
    ): JSONArray = JSONArray().apply {
        val hlsAudio = audioCodecs.filter { it in setOf("aac", "mp3", "ac3", "eac3") }
            .ifEmpty { listOf("aac") }
            .joinToString(",")
        if (isLiveTv) {
            // Live TV HLS streams must use MPEG-TS segments for broad server/tuner compatibility.
            put(
                JSONObject().apply {
                    put("Container", "ts")
                    put("Type", "Video")
                    put("Protocol", "hls")
                    put("VideoCodec", "h264")
                    put("AudioCodec", hlsAudio)
                    put("Context", "Streaming")
                    put("MinSegments", 2)
                    put("SegmentLength", 4)
                    put("BreakOnNonKeyFrames", false)
                },
            )
            return@apply
        }

        val hlsVideo = if (preferFmp4Hls) {
            activeCodecs.filter { it in setOf("hevc", "h264", "av1") }.ifEmpty { listOf("h264") }
        } else {
            listOf("h264")
        }
        put(
            JSONObject().apply {
                put("Container", if (preferFmp4Hls) "mp4" else "ts")
                put("Type", "Video")
                put("Protocol", "hls")
                put("VideoCodec", hlsVideo.joinToString(","))
                put("AudioCodec", hlsAudio)
                put("Context", "Streaming")
                put("MinSegments", 1)
                put("SegmentLength", 6)
                put("BreakOnNonKeyFrames", preferFmp4Hls)
                if (preferFmp4Hls) put("EnableSubtitlesInManifest", true)
            },
        )
        // Secondary MPEG-TS HLS fallback for clients/servers that cannot mux fMP4.
        if (preferFmp4Hls) {
            put(
                JSONObject().apply {
                    put("Container", "ts")
                    put("Type", "Video")
                    put("Protocol", "hls")
                    put("VideoCodec", "h264")
                    put("AudioCodec", "aac,mp3")
                    put("Context", "Streaming")
                    put("MinSegments", 1)
                    put("SegmentLength", 6)
                    put("BreakOnNonKeyFrames", false)
                },
            )
        }
        put(
            JSONObject().apply {
                put("Container", "aac")
                put("Type", "Audio")
                put("Protocol", "hls")
                put("AudioCodec", "aac")
                put("Context", "Streaming")
            },
        )
    }

    private fun buildCodecProfiles(
        codecCaps: VideoCodecCapabilities,
        quality: StreamQualityPreset,
        isEmby: Boolean,
    ): JSONArray = JSONArray().apply {
        val presetWidth = quality.maxWidth
        for (cap in codecCaps.activeVideoCaps(isEmby = isEmby)) {
            val effectiveWidth = if (presetWidth != null) minOf(cap.maxWidth, presetWidth) else cap.maxWidth
            val conditions = JSONArray().apply {
                put(condition("LessThanEqual", "Width", effectiveWidth.toString()))
                put(condition("LessThanEqual", "Height", cap.maxHeight.toString()))
                put(condition("LessThanEqual", "VideoBitDepth", cap.maxBitDepth.toString()))
            }
            put(
                JSONObject().apply {
                    put("Type", "Video")
                    put("Codec", cap.codec)
                    put("Conditions", conditions)
                },
            )
        }
    }

    private fun condition(comparison: String, property: String, value: String, isRequired: Boolean = false): JSONObject =
        JSONObject().apply {
            put("Condition", comparison)
            put("Property", property)
            put("Value", value)
            put("IsRequired", isRequired)
        }
}
