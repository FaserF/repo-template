// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.settings

import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import org.json.JSONObject

/**
 * Strongly typed, JSON-exportable Cinema & Music settings shared by Android and Desktop (~46 fields).
 * Unknown keys are safely ignored on import for forward compatibility.
 */
data class CinemaSettings(
    // Engine & Rendering
    val playbackEngine: PlaybackEngine = PlaybackEngine.MPV,
    val mpvCustomConfig: String = "",
    val shaderPreset: ShaderPreset = ShaderPreset.NONE,
    val hwDecodeMode: HwDecodeMode = HwDecodeMode.AUTO_SAFE,
    val bufferDurationSeconds: Int = 30,
    val bufferMaxSizeMb: Int = 150,
    val autoPipOnLeave: Boolean = true,
    val useExternalPlayer: Boolean = false,
    val externalPlayerPackage: String = "",

    // Display & HDR
    val autoFrameRate: Boolean = true,
    val matchDisplayResolution: Boolean = false,
    val hdmiSwitchDelayMs: Int = 1500,
    val dolbyVisionEnabled: Boolean = true,
    val dolbyVisionP7Mode: DolbyVisionP7Mode = DolbyVisionP7Mode.AUTO,
    val hdrToSdrToneMapping: Boolean = false,
    val deinterlaceMode: DeinterlaceMode = DeinterlaceMode.AUTO,
    val extendIntoDisplayCutout: Boolean = true,

    // Audio
    val audioPassthroughEnabled: Boolean = false,
    val audioChannelLimit: AudioChannelLimit = AudioChannelLimit.AUTO,
    val centerChannelBoostDb: Double = 0.0,
    val downmixNormalize: Boolean = true,
    val maxVolumePercent: Int = 150,

    // Streaming Quality
    val defaultQualityPreset: StreamQualityPreset = StreamQualityPreset.ORIGINAL,
    val cellularQualityPreset: StreamQualityPreset = StreamQualityPreset.Q_720P_4M,
    val remoteQualityPreset: StreamQualityPreset = StreamQualityPreset.Q_1080P_10M,
    val preferDirectPlay: Boolean = true,
    val musicBitratePreset: MusicBitratePreset = MusicBitratePreset.ORIGINAL,
    val musicCellularBitratePreset: MusicBitratePreset = MusicBitratePreset.KBPS_192,

    // Subtitles
    val subtitleAssOverride: SubtitleAssOverride = SubtitleAssOverride.OFF,
    val subtitleRenderScale: Double = 1.0,
    val subtitleFontSize: Int = 44,
    val subtitleTextColorHex: String = "#FFFFFFFF",
    val subtitleBackgroundColorHex: String = "#00000000",
    val subtitleBorderColorHex: String = "#FF000000",
    val subtitleBorderWidth: Double = 2.5,
    val subtitlePositionPercent: Int = 95,
    val subtitleMarginVertical: Int = 24,
    val subtitleMarginHorizontal: Int = 32,
    val subtitleAnchor: SubtitleAnchor = SubtitleAnchor.BOTTOM,
    val subtitlePreferredLanguage: String = "",

    // Playback UX & Navigation
    val skipIntroMode: SkipSegmentMode = SkipSegmentMode.PROMPT,
    val skipCreditsMode: SkipSegmentMode = SkipSegmentMode.PROMPT,
    val autoPlayNextEpisode: Boolean = true,
    val seekForwardSeconds: Int = 30,
    val seekBackwardSeconds: Int = 10,
    val doubleTapSeekEnabled: Boolean = true,
    val touchGesturesEnabled: Boolean = true,
    val trackMemoryScope: TrackMemoryScope = TrackMemoryScope.PER_SERIES,
    val audioPreferredLanguage: String = "",
) {
    /**
     * Returns a sanitized copy clamping numeric settings to safe operational ranges.
     */
    fun normalized(): CinemaSettings = copy(
        bufferDurationSeconds = bufferDurationSeconds.coerceIn(5, 300),
        bufferMaxSizeMb = bufferMaxSizeMb.coerceIn(16, 1024),
        hdmiSwitchDelayMs = hdmiSwitchDelayMs.coerceIn(0, 10_000),
        centerChannelBoostDb = centerChannelBoostDb.coerceIn(0.0, 12.0),
        maxVolumePercent = maxVolumePercent.coerceIn(100, 200),
        subtitleRenderScale = subtitleRenderScale.coerceIn(0.5, 2.0),
        subtitleFontSize = subtitleFontSize.coerceIn(12, 96),
        subtitleBorderWidth = subtitleBorderWidth.coerceIn(0.0, 8.0),
        subtitlePositionPercent = subtitlePositionPercent.coerceIn(50, 100),
        subtitleMarginVertical = subtitleMarginVertical.coerceIn(0, 200),
        subtitleMarginHorizontal = subtitleMarginHorizontal.coerceIn(0, 200),
        seekForwardSeconds = seekForwardSeconds.coerceIn(5, 120),
        seekBackwardSeconds = seekBackwardSeconds.coerceIn(5, 120),
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("playbackEngine", playbackEngine.wireName)
        put("mpvCustomConfig", mpvCustomConfig)
        put("shaderPreset", shaderPreset.wireName)
        put("hwDecodeMode", hwDecodeMode.wireName)
        put("bufferDurationSeconds", bufferDurationSeconds)
        put("bufferMaxSizeMb", bufferMaxSizeMb)
        put("autoPipOnLeave", autoPipOnLeave)
        put("useExternalPlayer", useExternalPlayer)
        put("externalPlayerPackage", externalPlayerPackage)
        put("autoFrameRate", autoFrameRate)
        put("matchDisplayResolution", matchDisplayResolution)
        put("hdmiSwitchDelayMs", hdmiSwitchDelayMs)
        put("dolbyVisionEnabled", dolbyVisionEnabled)
        put("dolbyVisionP7Mode", dolbyVisionP7Mode.wireName)
        put("hdrToSdrToneMapping", hdrToSdrToneMapping)
        put("deinterlaceMode", deinterlaceMode.wireName)
        put("extendIntoDisplayCutout", extendIntoDisplayCutout)
        put("audioPassthroughEnabled", audioPassthroughEnabled)
        put("audioChannelLimit", audioChannelLimit.wireName)
        put("centerChannelBoostDb", centerChannelBoostDb)
        put("downmixNormalize", downmixNormalize)
        put("maxVolumePercent", maxVolumePercent)
        put("defaultQualityPreset", defaultQualityPreset.wireName)
        put("cellularQualityPreset", cellularQualityPreset.wireName)
        put("remoteQualityPreset", remoteQualityPreset.wireName)
        put("preferDirectPlay", preferDirectPlay)
        put("musicBitratePreset", musicBitratePreset.wireName)
        put("musicCellularBitratePreset", musicCellularBitratePreset.wireName)
        put("subtitleAssOverride", subtitleAssOverride.wireName)
        put("subtitleRenderScale", subtitleRenderScale)
        put("subtitleFontSize", subtitleFontSize)
        put("subtitleTextColorHex", subtitleTextColorHex)
        put("subtitleBackgroundColorHex", subtitleBackgroundColorHex)
        put("subtitleBorderColorHex", subtitleBorderColorHex)
        put("subtitleBorderWidth", subtitleBorderWidth)
        put("subtitlePositionPercent", subtitlePositionPercent)
        put("subtitleMarginVertical", subtitleMarginVertical)
        put("subtitleMarginHorizontal", subtitleMarginHorizontal)
        put("subtitleAnchor", subtitleAnchor.wireName)
        put("subtitlePreferredLanguage", subtitlePreferredLanguage)
        put("skipIntroMode", skipIntroMode.wireName)
        put("skipCreditsMode", skipCreditsMode.wireName)
        put("autoPlayNextEpisode", autoPlayNextEpisode)
        put("seekForwardSeconds", seekForwardSeconds)
        put("seekBackwardSeconds", seekBackwardSeconds)
        put("doubleTapSeekEnabled", doubleTapSeekEnabled)
        put("touchGesturesEnabled", touchGesturesEnabled)
        put("trackMemoryScope", trackMemoryScope.wireName)
        put("audioPreferredLanguage", audioPreferredLanguage)
    }

    fun exportJson(indent: Int = 2): String = toJson().toString(indent)

    companion object {
        const val SCHEMA_VERSION = 1

        fun importJson(raw: String): CinemaSettings = fromJson(JSONObject(raw))

        fun fromJson(obj: JSONObject, defaults: CinemaSettings = CinemaSettings()): CinemaSettings = CinemaSettings(
            playbackEngine = obj.optNonBlankString("playbackEngine")?.let(PlaybackEngine::fromWire)
                ?: defaults.playbackEngine,
            mpvCustomConfig = if (obj.has("mpvCustomConfig") && !obj.isNull("mpvCustomConfig")) {
                obj.optString("mpvCustomConfig", defaults.mpvCustomConfig)
            } else {
                defaults.mpvCustomConfig
            },
            shaderPreset = obj.optNonBlankString("shaderPreset")?.let(ShaderPreset::fromWire) ?: defaults.shaderPreset,
            hwDecodeMode = obj.optNonBlankString("hwDecodeMode")?.let(HwDecodeMode::fromWire) ?: defaults.hwDecodeMode,
            bufferDurationSeconds = obj.optIntOrNull("bufferDurationSeconds") ?: defaults.bufferDurationSeconds,
            bufferMaxSizeMb = obj.optIntOrNull("bufferMaxSizeMb") ?: defaults.bufferMaxSizeMb,
            autoPipOnLeave = obj.optBoolOrNull("autoPipOnLeave") ?: defaults.autoPipOnLeave,
            useExternalPlayer = obj.optBoolOrNull("useExternalPlayer") ?: defaults.useExternalPlayer,
            externalPlayerPackage = obj.optNonBlankString("externalPlayerPackage") ?: defaults.externalPlayerPackage,
            autoFrameRate = obj.optBoolOrNull("autoFrameRate") ?: defaults.autoFrameRate,
            matchDisplayResolution = obj.optBoolOrNull("matchDisplayResolution") ?: defaults.matchDisplayResolution,
            hdmiSwitchDelayMs = obj.optIntOrNull("hdmiSwitchDelayMs") ?: defaults.hdmiSwitchDelayMs,
            dolbyVisionEnabled = obj.optBoolOrNull("dolbyVisionEnabled") ?: defaults.dolbyVisionEnabled,
            dolbyVisionP7Mode = obj.optNonBlankString("dolbyVisionP7Mode")?.let(DolbyVisionP7Mode::fromWire)
                ?: defaults.dolbyVisionP7Mode,
            hdrToSdrToneMapping = obj.optBoolOrNull("hdrToSdrToneMapping") ?: defaults.hdrToSdrToneMapping,
            deinterlaceMode = obj.optNonBlankString("deinterlaceMode")?.let(DeinterlaceMode::fromWire)
                ?: defaults.deinterlaceMode,
            extendIntoDisplayCutout = obj.optBoolOrNull("extendIntoDisplayCutout") ?: defaults.extendIntoDisplayCutout,
            audioPassthroughEnabled = obj.optBoolOrNull("audioPassthroughEnabled") ?: defaults.audioPassthroughEnabled,
            audioChannelLimit = obj.optNonBlankString("audioChannelLimit")?.let(AudioChannelLimit::fromWire)
                ?: defaults.audioChannelLimit,
            centerChannelBoostDb = obj.optDoubleOrNull("centerChannelBoostDb") ?: defaults.centerChannelBoostDb,
            downmixNormalize = obj.optBoolOrNull("downmixNormalize") ?: defaults.downmixNormalize,
            maxVolumePercent = obj.optIntOrNull("maxVolumePercent") ?: defaults.maxVolumePercent,
            defaultQualityPreset = obj.optNonBlankString("defaultQualityPreset")?.let(StreamQualityPreset::fromWire)
                ?: defaults.defaultQualityPreset,
            cellularQualityPreset = obj.optNonBlankString("cellularQualityPreset")?.let(StreamQualityPreset::fromWire)
                ?: defaults.cellularQualityPreset,
            remoteQualityPreset = obj.optNonBlankString("remoteQualityPreset")?.let(StreamQualityPreset::fromWire)
                ?: defaults.remoteQualityPreset,
            preferDirectPlay = obj.optBoolOrNull("preferDirectPlay") ?: defaults.preferDirectPlay,
            musicBitratePreset = obj.optNonBlankString("musicBitratePreset")?.let(MusicBitratePreset::fromWire)
                ?: defaults.musicBitratePreset,
            musicCellularBitratePreset = obj.optNonBlankString("musicCellularBitratePreset")
                ?.let(MusicBitratePreset::fromWire)
                ?: defaults.musicCellularBitratePreset,
            subtitleAssOverride = obj.optNonBlankString("subtitleAssOverride")?.let(SubtitleAssOverride::fromWire)
                ?: defaults.subtitleAssOverride,
            subtitleRenderScale = obj.optDoubleOrNull("subtitleRenderScale") ?: defaults.subtitleRenderScale,
            subtitleFontSize = obj.optIntOrNull("subtitleFontSize") ?: defaults.subtitleFontSize,
            subtitleTextColorHex = obj.optNonBlankString("subtitleTextColorHex") ?: defaults.subtitleTextColorHex,
            subtitleBackgroundColorHex = obj.optNonBlankString("subtitleBackgroundColorHex")
                ?: defaults.subtitleBackgroundColorHex,
            subtitleBorderColorHex = obj.optNonBlankString("subtitleBorderColorHex") ?: defaults.subtitleBorderColorHex,
            subtitleBorderWidth = obj.optDoubleOrNull("subtitleBorderWidth") ?: defaults.subtitleBorderWidth,
            subtitlePositionPercent = obj.optIntOrNull("subtitlePositionPercent") ?: defaults.subtitlePositionPercent,
            subtitleMarginVertical = obj.optIntOrNull("subtitleMarginVertical") ?: defaults.subtitleMarginVertical,
            subtitleMarginHorizontal = obj.optIntOrNull("subtitleMarginHorizontal") ?: defaults.subtitleMarginHorizontal,
            subtitleAnchor = obj.optNonBlankString("subtitleAnchor")?.let(SubtitleAnchor::fromWire)
                ?: defaults.subtitleAnchor,
            subtitlePreferredLanguage = obj.optNonBlankString("subtitlePreferredLanguage")
                ?: defaults.subtitlePreferredLanguage,
            skipIntroMode = obj.optNonBlankString("skipIntroMode")?.let(SkipSegmentMode::fromWire)
                ?: defaults.skipIntroMode,
            skipCreditsMode = obj.optNonBlankString("skipCreditsMode")?.let(SkipSegmentMode::fromWire)
                ?: defaults.skipCreditsMode,
            autoPlayNextEpisode = obj.optBoolOrNull("autoPlayNextEpisode") ?: defaults.autoPlayNextEpisode,
            seekForwardSeconds = obj.optIntOrNull("seekForwardSeconds") ?: defaults.seekForwardSeconds,
            seekBackwardSeconds = obj.optIntOrNull("seekBackwardSeconds") ?: defaults.seekBackwardSeconds,
            doubleTapSeekEnabled = obj.optBoolOrNull("doubleTapSeekEnabled") ?: defaults.doubleTapSeekEnabled,
            touchGesturesEnabled = obj.optBoolOrNull("touchGesturesEnabled") ?: defaults.touchGesturesEnabled,
            trackMemoryScope = obj.optNonBlankString("trackMemoryScope")?.let(TrackMemoryScope::fromWire)
                ?: defaults.trackMemoryScope,
            audioPreferredLanguage = obj.optNonBlankString("audioPreferredLanguage")
                ?: defaults.audioPreferredLanguage,
        ).normalized()
    }
}
