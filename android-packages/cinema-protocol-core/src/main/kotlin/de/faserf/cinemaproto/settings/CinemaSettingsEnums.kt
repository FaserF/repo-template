// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.settings

/**
 * Playback rendering engine backend.
 */
enum class PlaybackEngine(val wireName: String) {
    MPV("mpv"),
    PLATFORM_NATIVE("platform_native"),
    EXTERNAL("external"),
    ;

    companion object {
        fun fromWire(value: String?): PlaybackEngine =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: MPV
    }
}

/**
 * Built-in GLSL shader preset options.
 */
enum class ShaderPreset(val wireName: String, val label: String) {
    NONE("none", "Off"),
    ANIME4K_FAST("anime4k_fast", "Anime4K Fast"),
    ANIME4K_HQ("anime4k_hq", "Anime4K HQ"),
    ARTCNN_C4F16("artcnn_c4f16", "ArtCNN C4F16"),
    NVSCALER("nvscaler", "NVScaler"),
    CUSTOM("custom", "Custom"),
    ;

    companion object {
        fun fromWire(value: String?): ShaderPreset =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: NONE
    }
}

/**
 * Hardware decoding mode for video playback.
 */
enum class HwDecodeMode(val wireName: String) {
    AUTO_SAFE("auto-safe"),
    AUTO_COPY("auto-copy"),
    MEDIACODEC("mediacodec"),
    MEDIACODEC_COPY("mediacodec-copy"),
    NONE("no"),
    ;

    companion object {
        fun fromWire(value: String?): HwDecodeMode =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: AUTO_SAFE
    }
}

/**
 * Dolby Vision Profile 7 conversion handling.
 */
enum class DolbyVisionP7Mode(val wireName: String) {
    AUTO("auto"),
    CONVERT_TO_P81("convert_p81"),
    FORCE_HDR10("force_hdr10"),
    PASSTHROUGH("passthrough"),
    ;

    companion object {
        fun fromWire(value: String?): DolbyVisionP7Mode =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: AUTO
    }
}

/**
 * Video deinterlacing strategy.
 */
enum class DeinterlaceMode(val wireName: String) {
    AUTO("auto"),
    ON("yes"),
    OFF("no"),
    ;

    companion object {
        fun fromWire(value: String?): DeinterlaceMode =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: AUTO
    }
}

/**
 * Maximum output channel limit for audio downmixing.
 */
enum class AudioChannelLimit(val wireName: String, val maxChannels: Int?) {
    AUTO("auto", null),
    SURROUND_5_1("5.1", 6),
    STEREO("stereo", 2),
    ;

    companion object {
        fun fromWire(value: String?): AudioChannelLimit =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: AUTO
    }
}

/**
 * ASS/SSA subtitle style override policy.
 */
enum class SubtitleAssOverride(val wireName: String) {
    OFF("no"),
    FORCE("force"),
    STRIP("strip"),
    SCALE("scale"),
    ;

    companion object {
        fun fromWire(value: String?): SubtitleAssOverride =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: OFF
    }
}

/**
 * Vertical anchor position for rendered subtitles.
 */
enum class SubtitleAnchor(val wireName: String) {
    BOTTOM("bottom"),
    CENTER("center"),
    TOP("top"),
    ;

    companion object {
        fun fromWire(value: String?): SubtitleAnchor =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: BOTTOM
    }
}

/**
 * Intro / Credits segment skip behavior.
 */
enum class SkipSegmentMode(val wireName: String) {
    OFF("off"),
    PROMPT("prompt"),
    AUTO_SKIP("auto_skip"),
    ;

    companion object {
        fun fromWire(value: String?): SkipSegmentMode =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: PROMPT
    }
}

/**
 * Track memory scoping level for persisting audio/subtitle/speed/zoom/shader choices.
 */
enum class TrackMemoryScope(val wireName: String) {
    OFF("off"),
    PER_ITEM("item"),
    PER_SERIES("series"),
    ;

    companion object {
        fun fromWire(value: String?): TrackMemoryScope =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: PER_SERIES
    }
}
