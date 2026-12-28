// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.encodeQueryParam
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optLongOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import de.faserf.cinemaproto.vault.MediaServerKind
import org.json.JSONObject

/**
 * Video streaming quality presets used for Direct Play vs HLS transcoding negotiation.
 */
enum class StreamQualityPreset(
    val wireName: String,
    val label: String,
    val maxBitrateBps: Long?,
    val maxWidth: Int?,
) {
    ORIGINAL("original", "Original (Direct Play)", null, null),
    Q_4K_40M("4k_40m", "4K 40 Mbps", 40_000_000L, 3840),
    Q_1080P_20M("1080p_20m", "1080p 20 Mbps", 20_000_000L, 1920),
    Q_1080P_10M("1080p_10m", "1080p 10 Mbps", 10_000_000L, 1920),
    Q_720P_4M("720p_4m", "720p 4 Mbps", 4_000_000L, 1280),
    Q_480P_1_5M("480p_1_5m", "480p 1.5 Mbps", 1_500_000L, 854),
    ;

    companion object {
        fun fromWire(value: String?): StreamQualityPreset =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: ORIGINAL
    }
}

/**
 * Resolved playable URL and session metadata returned by `/PlaybackInfo`.
 */
data class PlaybackResolution(
    val itemId: String,
    val mediaSourceId: String,
    val playSessionId: String?,
    val streamUrl: String,
    val isDirectPlay: Boolean,
    val isHlsTranscode: Boolean,
    val container: String?,
    val mediaSource: MediaSource,
)

/**
 * Computed sprite-sheet tile URL and sub-rectangle crop coordinates for a single scrub frame.
 */
data class TrickplayTileCrop(
    val tileUrl: String,
    val tileIndexInSheet: Int,
    val gridWidth: Int,
    val gridHeight: Int,
    val tileWidthPx: Int,
    val tileHeightPx: Int,
) {
    private val safeGridW: Int get() = gridWidth.coerceAtLeast(1)
    private val safeGridH: Int get() = gridHeight.coerceAtLeast(1)
    val col: Int get() = tileIndexInSheet % safeGridW
    val row: Int get() = tileIndexInSheet / safeGridW
    val offsetXPx: Int get() = col * tileWidthPx.coerceAtLeast(0)
    val offsetYPx: Int get() = row * tileHeightPx.coerceAtLeast(0)
    val normalizedU: Float get() = col.toFloat() / safeGridW.toFloat()
    val normalizedV: Float get() = row.toFloat() / safeGridH.toFloat()
}

/**
 * Trickplay thumbnail sprite sheet manifest & tile URL builder.
 */
data class TrickplayManifest(
    val itemId: String,
    val mediaSourceId: String,
    val width: Int,
    val height: Int,
    val tileWidth: Int,
    val tileHeight: Int,
    val thumbnailCount: Int,
    val intervalMs: Int,
    val bandwidth: Long?,
) {
    val thumbnailsPerTile: Int get() = (tileWidth * tileHeight).coerceAtLeast(1)

    fun thumbnailIndexForPositionMs(positionMs: Long): Int {
        if (intervalMs <= 0) return 0
        return (positionMs.coerceAtLeast(0L) / intervalMs).toInt()
            .coerceIn(0, (thumbnailCount - 1).coerceAtLeast(0))
    }

    fun tileIndexForPositionMs(positionMs: Long): Int =
        thumbnailIndexForPositionMs(positionMs) / thumbnailsPerTile

    fun tileUrl(baseUrl: String, tileIndex: Int, apiKey: String? = null): String {
        val clean = baseUrl.trimEnd('/')
        val keyParam = if (!apiKey.isNullOrBlank()) "&api_key=${encodeQueryParam(apiKey)}" else ""
        return "$clean/Videos/$itemId/Trickplay/$width/$tileIndex.jpg?MediaSourceId=${encodeQueryParam(mediaSourceId)}$keyParam"
    }

    fun tileCropForPositionMs(baseUrl: String, positionMs: Long, apiKey: String? = null): TrickplayTileCrop {
        val thumbIdx = thumbnailIndexForPositionMs(positionMs)
        val sheetIdx = thumbIdx / thumbnailsPerTile
        val indexInSheet = thumbIdx % thumbnailsPerTile
        return TrickplayTileCrop(
            tileUrl = tileUrl(baseUrl, sheetIdx, apiKey),
            tileIndexInSheet = indexInSheet,
            gridWidth = tileWidth,
            gridHeight = tileHeight,
            tileWidthPx = width,
            tileHeightPx = height,
        )
    }
}

/**
 * Remote subtitle search result returned by `/Items/{id}/RemoteSearch/Subtitles/{language}`.
 */
data class RemoteSubtitleResult(
    val id: String,
    val name: String,
    val providerName: String?,
    val format: String?,
    val language: String?,
    val communityRating: Double?,
    val downloadCount: Int?,
    val isHashMatch: Boolean,
)

/**
 * Playback negotiation, MediaSegments (Jellyfin + Emby), Trickplay, remote subtitles,
 * and session playstate reporting (`/Sessions/Playing*`).
 */
class PlaybackApi(
    private val transport: MediaServerHttpTransport,
) {
    suspend fun resolvePlayback(
        itemId: String,
        mediaSourceId: String? = null,
        quality: StreamQualityPreset = StreamQualityPreset.ORIGINAL,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
        startPositionMs: Long = 0L,
        codecCaps: VideoCodecCapabilities = VideoCodecCapabilities.DEFAULT,
        isLiveTv: Boolean = false,
        preferFmp4Hls: Boolean = true,
    ): PlaybackResolution {
        val query = buildMap<String, String?> {
            put("UserId", transport.userId)
            put("MediaSourceId", mediaSourceId)
            put("StartTimeTicks", MediaItemParser.msToTicks(startPositionMs).toString())
            put("AudioStreamIndex", audioStreamIndex?.toString())
            put("SubtitleStreamIndex", subtitleStreamIndex?.toString())
            put("MaxStreamingBitrate", quality.maxBitrateBps?.toString())
            put("AutoOpenLiveStream", "true")
        }
        val body = JSONObject().apply {
            put("UserId", transport.userId)
            quality.maxBitrateBps?.let { put("MaxStreamingBitrate", it) }
            put(
                "DeviceProfile",
                buildDeviceProfile(
                    quality = quality,
                    codecCaps = codecCaps,
                    isLiveTv = isLiveTv,
                    preferFmp4Hls = preferFmp4Hls,
                ),
            )
        }
        val json = transport.getJsonObjectOrPost("/Items/$itemId/PlaybackInfo", body, query)
        val playSessionId = json.optNonBlankString("PlaySessionId")
        val sources = json.optJSONArray("MediaSources").toObjectList()
        val chosenJson = sources.firstOrNull { mediaSourceId == null || it.optString("Id") == mediaSourceId }
            ?: sources.firstOrNull()
            ?: throw IllegalStateException("No MediaSources returned by PlaybackInfo for $itemId")
        val chosen = MediaItemParser.parseMediaSource(chosenJson)
        val resolvedId = chosen.id.ifEmpty { itemId }
        val forceTranscode = quality != StreamQualityPreset.ORIGINAL &&
            quality.maxBitrateBps != null &&
            (chosen.bitRate ?: Long.MAX_VALUE) > quality.maxBitrateBps
        val transcodingUrl = chosenJson.optNonBlankString("TranscodingUrl")
        val directStreamUrl = chosen.directStreamUrl?.takeIf { it.isNotBlank() }
            ?: chosenJson.optNonBlankString("DirectStreamUrl")
        val isStrmOrHttp = chosen.container.equals("strm", ignoreCase = true) ||
            chosen.path.orEmpty().endsWith(".strm", ignoreCase = true) ||
            chosen.protocol.equals("Http", ignoreCase = true)
        val rawPathHttp = chosen.path?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
        val useDirect = !forceTranscode && (chosen.supportsDirectPlay || directStreamUrl != null || rawPathHttp != null)

        val streamUrl = when {
            !forceTranscode && !directStreamUrl.isNullOrBlank() ->
                resolveAbsoluteUrl(directStreamUrl)
            useDirect && !isStrmOrHttp ->
                buildDirectStreamUrl(itemId, resolvedId, chosen.container, playSessionId)
            !transcodingUrl.isNullOrBlank() ->
                resolveAbsoluteUrl(transcodingUrl)
            !forceTranscode && !rawPathHttp.isNullOrBlank() ->
                rawPathHttp
            isStrmOrHttp ->
                buildDirectStreamUrl(itemId, resolvedId, container = null, playSessionId = playSessionId, staticFlag = false)
            else ->
                buildHlsTranscodeUrl(itemId, resolvedId, playSessionId, quality, audioStreamIndex, subtitleStreamIndex)
        }
        val isHls = streamUrl.contains(".m3u8", ignoreCase = true) || (!useDirect && transcodingUrl != null)
        return PlaybackResolution(
            itemId = itemId,
            mediaSourceId = resolvedId,
            playSessionId = playSessionId,
            streamUrl = streamUrl,
            isDirectPlay = !isHls,
            isHlsTranscode = isHls,
            container = if (isHls) "hls" else chosen.container?.takeUnless { it.equals("strm", ignoreCase = true) },
            mediaSource = chosen,
        )
    }

    private fun resolveAbsoluteUrl(raw: String): String =
        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) raw
        else "${transport.currentBaseUrl.trimEnd('/')}/${raw.trimStart('/')}"

    fun buildDirectStreamUrl(
        itemId: String,
        mediaSourceId: String,
        container: String? = null,
        playSessionId: String? = null,
        staticFlag: Boolean = true,
    ): String {
        val ext = container?.trim()?.lowercase()
            ?.takeIf { it.isNotEmpty() && it != "strm" }
            ?.let { ".$it" }.orEmpty()
        return transport.buildUrl(
            "/Videos/$itemId/stream$ext",
            buildMap {
                put("Static", if (staticFlag) "true" else "false")
                put("MediaSourceId", mediaSourceId)
                put("DeviceId", transport.config.deviceId)
                playSessionId?.takeIf { it.isNotBlank() }?.let { put("PlaySessionId", it) }
                put("api_key", transport.config.token)
            },
        )
    }

    fun buildHlsTranscodeUrl(
        itemId: String,
        mediaSourceId: String,
        playSessionId: String?,
        quality: StreamQualityPreset,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
    ): String = transport.buildUrl(
        "/Videos/$itemId/master.m3u8",
        mapOf(
            "MediaSourceId" to mediaSourceId,
            "PlaySessionId" to playSessionId,
            "VideoBitrate" to quality.maxBitrateBps?.toString(),
            "MaxWidth" to quality.maxWidth?.toString(),
            "AudioStreamIndex" to audioStreamIndex?.toString(),
            "SubtitleStreamIndex" to subtitleStreamIndex?.toString(),
            "DeviceId" to transport.config.deviceId,
            "api_key" to transport.config.token,
        ),
    )

    suspend fun getMediaSegments(itemId: String, fallbackChapters: List<MediaChapter> = emptyList()): List<MediaSegment> {
        // 1. Official Jellyfin 10.10+ / Emby MediaSegments API
        try {
            val json = transport.getJsonObject("/MediaSegments/$itemId")
            val parsed = json.optJSONArray("Items").toObjectList().mapNotNull { obj ->
                val start = MediaItemParser.ticksToMs(obj.optLongOrNull("StartTicks")) ?: return@mapNotNull null
                val end = MediaItemParser.ticksToMs(obj.optLongOrNull("EndTicks")) ?: return@mapNotNull null
                MediaSegment(
                    id = obj.optNonBlankString("Id") ?: "$itemId-$start",
                    type = MediaSegmentType.fromWire(obj.optNonBlankString("Type")),
                    startPositionMs = start,
                    endPositionMs = end,
                    source = "native",
                )
            }
            if (parsed.isNotEmpty()) return parsed.sortedBy { it.startPositionMs }
        } catch (ex: CinemaHttpException) {
            if (ex.statusCode !in listOf(400, 404, 501)) throw ex
        }
        // 2. Fallback to Emby / legacy Intro Skipper plugin endpoint
        try {
            val raw = transport.getString("/Episode/$itemId/IntroTimestamps")
            val obj = JSONObject(raw)
            val start = obj.optDoubleOrNull("IntroStart")?.let { (it * 1000).toLong() }
            val end = obj.optDoubleOrNull("IntroEnd")?.let { (it * 1000).toLong() }
            if (start != null && end != null && end > start) {
                return listOf(MediaSegment("$itemId-intro", MediaSegmentType.INTRO, start, end, source = "intro_timestamps"))
            }
        } catch (ex: CinemaHttpException) {
            if (ex.statusCode !in listOf(400, 404, 501)) throw ex
        }
        // 3. Last-resort chapter marker inference (Intro / Credits)
        return inferSegmentsFromChapters(itemId, fallbackChapters)
    }

    fun buildTrickplayTileUrl(manifest: TrickplayManifest, positionMs: Long): String =
        manifest.tileUrl(
            baseUrl = transport.currentBaseUrl,
            tileIndex = manifest.tileIndexForPositionMs(positionMs),
            apiKey = transport.config.token,
        )

    fun buildTrickplayTileCrop(manifest: TrickplayManifest, positionMs: Long): TrickplayTileCrop =
        manifest.tileCropForPositionMs(
            baseUrl = transport.currentBaseUrl,
            positionMs = positionMs,
            apiKey = transport.config.token,
        )

    fun parseTrickplayManifest(itemId: String, mediaSourceId: String, trickplayJson: JSONObject): List<TrickplayManifest> =
        MediaItemParser.parseTrickplayManifests(itemId, trickplayJson).filter { it.mediaSourceId == mediaSourceId }

    suspend fun searchRemoteSubtitles(itemId: String, language: String): List<RemoteSubtitleResult> {
        val arr = transport.getJsonArray("/Items/$itemId/RemoteSearch/Subtitles/${encodeQueryParam(language)}")
        return arr.toObjectList().mapNotNull { obj ->
            val id = obj.optNonBlankString("Id") ?: return@mapNotNull null
            RemoteSubtitleResult(
                id = id,
                name = obj.optNonBlankString("Name") ?: id,
                providerName = obj.optNonBlankString("ProviderName"),
                format = obj.optNonBlankString("Format"),
                language = obj.optNonBlankString("ThreeLetterISOLanguageName") ?: language,
                communityRating = obj.optDoubleOrNull("CommunityRating"),
                downloadCount = obj.optIntOrNull("DownloadCount"),
                isHashMatch = obj.optBoolOrNull("IsHashMatch") ?: false,
            )
        }
    }

    suspend fun downloadRemoteSubtitle(itemId: String, subtitleId: String) {
        transport.postJson("/Items/$itemId/RemoteSearch/Subtitles/${encodeQueryParam(subtitleId)}")
    }

    fun buildSubtitleStreamUrl(itemId: String, mediaSourceId: String, streamIndex: Int, format: String = "vtt"): String =
        transport.buildUrl(
            "/Videos/$itemId/$mediaSourceId/Subtitles/$streamIndex/Stream.$format",
            mapOf("api_key" to transport.config.token),
        )

    suspend fun reportPlaying(
        itemId: String,
        mediaSourceId: String,
        playSessionId: String?,
        positionMs: Long = 0L,
        isPaused: Boolean = false,
    ) {
        transport.postJson("/Sessions/Playing", sessionPayload(itemId, mediaSourceId, playSessionId, positionMs, isPaused))
    }

    suspend fun reportProgress(
        itemId: String,
        mediaSourceId: String,
        playSessionId: String?,
        positionMs: Long,
        isPaused: Boolean = false,
    ) {
        transport.postJson("/Sessions/Playing/Progress", sessionPayload(itemId, mediaSourceId, playSessionId, positionMs, isPaused))
    }

    suspend fun reportStopped(
        itemId: String,
        mediaSourceId: String,
        playSessionId: String?,
        positionMs: Long,
    ) {
        transport.postJson("/Sessions/Playing/Stopped", sessionPayload(itemId, mediaSourceId, playSessionId, positionMs, isPaused = false))
    }

    private fun sessionPayload(
        itemId: String,
        mediaSourceId: String,
        playSessionId: String?,
        positionMs: Long,
        isPaused: Boolean,
    ): JSONObject = JSONObject().apply {
        put("ItemId", itemId)
        put("MediaSourceId", mediaSourceId)
        put("PlaySessionId", playSessionId)
        put("PositionTicks", MediaItemParser.msToTicks(positionMs))
        put("IsPaused", isPaused)
        put("CanSeek", true)
    }

    fun buildDeviceProfile(
        quality: StreamQualityPreset = StreamQualityPreset.ORIGINAL,
        codecCaps: VideoCodecCapabilities = VideoCodecCapabilities.DEFAULT,
        isLiveTv: Boolean = false,
        preferFmp4Hls: Boolean = true,
        isEmby: Boolean = transport.config.kind == MediaServerKind.EMBY,
    ): JSONObject = JellyfinDeviceProfile.build(
        quality = quality,
        codecCaps = codecCaps,
        isLiveTv = isLiveTv,
        isEmby = isEmby,
        preferFmp4Hls = preferFmp4Hls,
    )

    fun buildDownloadDeviceProfile(
        quality: StreamQualityPreset = StreamQualityPreset.Q_1080P_10M,
        codecCaps: VideoCodecCapabilities = VideoCodecCapabilities.DEFAULT,
        isEmby: Boolean = transport.config.kind == MediaServerKind.EMBY,
    ): JSONObject = buildDownloadTranscodeProfile(
        quality = quality,
        codecCaps = codecCaps,
        isEmby = isEmby,
    )

    fun buildDownloadTranscodeProfile(
        quality: StreamQualityPreset = StreamQualityPreset.Q_1080P_10M,
        codecCaps: VideoCodecCapabilities = VideoCodecCapabilities.DEFAULT,
        isEmby: Boolean = transport.config.kind == MediaServerKind.EMBY,
    ): JSONObject = JellyfinDeviceProfile.buildDownloadTranscodeProfile(
        quality = quality,
        codecCaps = codecCaps,
        isEmby = isEmby,
    )

    private fun inferSegmentsFromChapters(itemId: String, chapters: List<MediaChapter>): List<MediaSegment> {
        if (chapters.size < 2) return emptyList()
        val result = mutableListOf<MediaSegment>()
        for (i in chapters.indices) {
            val ch = chapters[i]
            val lower = ch.name.lowercase()
            val type = when {
                lower.contains("intro") || lower.contains("opening") -> MediaSegmentType.INTRO
                lower.contains("credit") || lower.contains("outro") || lower.contains("ending") -> MediaSegmentType.OUTRO
                lower.contains("recap") -> MediaSegmentType.RECAP
                else -> continue
            }
            val nextStart = chapters.getOrNull(i + 1)?.startPositionMs ?: (ch.startPositionMs + 90_000L)
            if (nextStart > ch.startPositionMs) {
                result.add(MediaSegment("$itemId-ch-$i", type, ch.startPositionMs, nextStart, source = "chapter"))
            }
        }
        return result
    }

    private suspend fun MediaServerHttpTransport.getJsonObjectOrPost(
        path: String,
        body: JSONObject,
        query: Map<String, String?>,
    ): JSONObject = JSONObject(postJson(path, body, query))
}
