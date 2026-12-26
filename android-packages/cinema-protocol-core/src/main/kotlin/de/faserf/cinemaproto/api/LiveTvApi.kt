// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import org.json.JSONObject

/**
 * Live TV channel descriptor from `/LiveTv/Channels`.
 */
data class LiveTvChannel(
    val id: String,
    val serverId: String,
    val name: String,
    val number: String?,
    val channelType: String?,
    val isFavorite: Boolean,
    val logoUrl: String?,
    val currentProgram: LiveTvProgram? = null,
)

/**
 * Electronic Program Guide (EPG) slot returned by `/LiveTv/Programs`.
 */
data class LiveTvProgram(
    val id: String,
    val channelId: String,
    val name: String,
    val overview: String?,
    val startDateIso: String?,
    val endDateIso: String?,
    val isLive: Boolean,
    val isSeries: Boolean,
    val episodeTitle: String?,
    val primaryImageUrl: String?,
)

/**
 * Windowed EPG grid slice aligned to a `[minStartDateIso, maxEndDateIso]` time range.
 */
data class EpgGridWindow(
    val minStartDateIso: String,
    val maxEndDateIso: String,
    val channels: List<LiveTvChannel>,
    val programsByChannel: Map<String, List<LiveTvProgram>>,
    val totalProgramCount: Int,
    val startIndex: Int,
)

/**
 * Opened Live TV tuner stream session returned by [LiveTvApi.openLiveStream].
 */
data class LiveStreamSession(
    val channelId: String,
    val liveStreamId: String?,
    val playSessionId: String?,
    val mediaSourceId: String?,
    val streamUrl: String,
    val container: String?,
)

/**
 * Live TV channel listing, paginated EPG grid windowing, open/close tuner streams, and heartbeat reporting.
 */
class LiveTvApi(
    private val transport: MediaServerHttpTransport,
) {
    private val serverId get() = transport.config.id

    suspend fun getChannels(
        startIndex: Int = 0,
        limit: Int = 100,
        isFavorite: Boolean? = null,
        enableImageTypes: String = "Primary",
    ): PagedResult<LiveTvChannel> {
        val query = buildMap<String, String?> {
            put("UserId", transport.userId)
            put("StartIndex", startIndex.toString())
            put("Limit", limit.toString())
            put("EnableFavoriteSorting", "true")
            put("AddCurrentProgram", "true")
            put("EnableImageTypes", enableImageTypes)
            isFavorite?.let { put("IsFavorite", it.toString()) }
        }
        val json = transport.getJsonObject("/LiveTv/Channels", query)
        val items = json.optJSONArray("Items").toObjectList().mapNotNull(::parseChannel)
        return PagedResult(
            items = items,
            totalRecordCount = json.optIntOrNull("TotalRecordCount") ?: items.size,
            startIndex = startIndex,
        )
    }

    suspend fun getPrograms(
        minStartDateIso: String,
        maxEndDateIso: String,
        channelIds: List<String> = emptyList(),
        startIndex: Int = 0,
        limit: Int = 200,
    ): PagedResult<LiveTvProgram> {
        val query = buildMap<String, String?> {
            put("UserId", transport.userId)
            put("MinStartDate", minStartDateIso)
            put("MaxEndDate", maxEndDateIso)
            put("StartIndex", startIndex.toString())
            put("Limit", limit.toString())
            put("Fields", "Overview,PrimaryImageAspectRatio")
            if (channelIds.isNotEmpty()) put("ChannelIds", channelIds.joinToString(","))
        }
        val json = transport.getJsonObject("/LiveTv/Programs", query)
        val items = json.optJSONArray("Items").toObjectList().mapNotNull(::parseProgram)
        return PagedResult(
            items = items,
            totalRecordCount = json.optIntOrNull("TotalRecordCount") ?: items.size,
            startIndex = startIndex,
        )
    }

    suspend fun getEpgGridWindow(
        minStartDateIso: String,
        maxEndDateIso: String,
        channels: List<LiveTvChannel>,
        startIndex: Int = 0,
        limit: Int = 250,
    ): EpgGridWindow {
        val page = getPrograms(
            minStartDateIso = minStartDateIso,
            maxEndDateIso = maxEndDateIso,
            channelIds = channels.map { it.id },
            startIndex = startIndex,
            limit = limit,
        )
        val grouped = LinkedHashMap<String, MutableList<LiveTvProgram>>()
        for (channel in channels) grouped[channel.id] = mutableListOf()
        for (program in page.items) {
            grouped.getOrPut(program.channelId) { mutableListOf() }.add(program)
        }
        for (list in grouped.values) list.sortBy { it.startDateIso.orEmpty() }
        return EpgGridWindow(
            minStartDateIso = minStartDateIso,
            maxEndDateIso = maxEndDateIso,
            channels = channels,
            programsByChannel = grouped,
            totalProgramCount = page.totalRecordCount,
            startIndex = startIndex,
        )
    }

    suspend fun setChannelFavorite(channelId: String, favorite: Boolean): Boolean {
        val path = "/Users/${transport.userId}/FavoriteItems/$channelId"
        if (favorite) transport.postJson(path) else transport.delete(path)
        return favorite
    }

    /**
     * Opens a managed Live TV stream via `POST /Items/{channelId}/PlaybackInfo` with `AutoOpenLiveStream=true`.
     */
    suspend fun openLiveStream(
        channelId: String,
        deviceProfile: JSONObject = JellyfinDeviceProfile.build(isLiveTv = true, isEmby = transport.isEmby),
        maxStreamingBitrateBps: Long? = null,
    ): LiveStreamSession {
        val query = buildMap<String, String?> {
            put("UserId", transport.userId)
            put("AutoOpenLiveStream", "true")
            put("EnableDirectPlay", "true")
            put("EnableDirectStream", "true")
            put("EnableTranscoding", "true")
            maxStreamingBitrateBps?.let { put("MaxStreamingBitrate", it.toString()) }
        }
        val body = JSONObject().apply {
            put("UserId", transport.userId)
            put("AutoOpenLiveStream", true)
            put("DeviceProfile", deviceProfile)
            maxStreamingBitrateBps?.let { put("MaxStreamingBitrate", it) }
        }
        val resp = JSONObject(transport.postJson("/Items/$channelId/PlaybackInfo", body, query))
        val playSessionId = resp.optNonBlankString("PlaySessionId")
        val source = resp.optJSONArray("MediaSources").toObjectList().firstOrNull()
        val liveStreamId = source?.optNonBlankString("LiveStreamId") ?: resp.optNonBlankString("LiveStreamId")
        val mediaSourceId = source?.optNonBlankString("Id")
        val container = source?.optNonBlankString("Container")
        val directPath = source?.optNonBlankString("Path")
        val transcodingUrl = source?.optNonBlankString("TranscodingUrl")
        val streamUrl = when {
            !transcodingUrl.isNullOrBlank() -> if (transcodingUrl.startsWith("http", true)) transcodingUrl else "${transport.currentBaseUrl.trimEnd('/')}${if (transcodingUrl.startsWith("/")) "" else "/"}$transcodingUrl"
            !directPath.isNullOrBlank() && (directPath.startsWith("http://", true) || directPath.startsWith("https://", true)) -> directPath
            else -> buildTuneUrl(channelId, liveStreamId = liveStreamId, maxBitrateBps = maxStreamingBitrateBps)
        }
        return LiveStreamSession(
            channelId = channelId,
            liveStreamId = liveStreamId,
            playSessionId = playSessionId,
            mediaSourceId = mediaSourceId,
            streamUrl = streamUrl,
            container = container,
        )
    }

    /**
     * Closes an active Live TV tuner stream via `POST /LiveStreams/Close?LiveStreamId=...`.
     */
    suspend fun closeLiveStream(liveStreamId: String): Boolean {
        if (liveStreamId.isBlank()) return false
        transport.postJson("/LiveStreams/Close", JSONObject().put("LiveStreamId", liveStreamId), mapOf("LiveStreamId" to liveStreamId))
        return true
    }

    /**
     * Sends a keep-alive playback progress heartbeat to keep the server tuner alive.
     */
    suspend fun sendLiveStreamHeartbeat(
        channelId: String,
        playSessionId: String?,
        liveStreamId: String?,
        mediaSourceId: String? = null,
    ) {
        val body = JSONObject().apply {
            put("ItemId", channelId)
            playSessionId?.let { put("PlaySessionId", it) }
            liveStreamId?.let { put("LiveStreamId", it) }
            mediaSourceId?.let { put("MediaSourceId", it) }
            put("IsPaused", false)
            put("PositionTicks", 0L)
        }
        transport.postJson("/Sessions/Playing/Progress", body)
    }

    fun buildTuneUrl(
        channelId: String,
        container: String = "m3u8",
        maxBitrateBps: Long? = null,
        liveStreamId: String? = null,
    ): String = transport.buildUrl(
        "/Videos/$channelId/master.$container",
        mapOf(
            "LiveStreamId" to (liveStreamId ?: channelId),
            "VideoBitrate" to maxBitrateBps?.toString(),
            "DeviceId" to transport.config.deviceId,
            transport.apiKeyQueryParam to transport.config.token,
        ),
    )

    private fun parseChannel(obj: JSONObject): LiveTvChannel? {
        val id = obj.optNonBlankString("Id") ?: return null
        val name = obj.optNonBlankString("Name") ?: id
        val logoTag = obj.optJSONObject("ImageTags")?.optNonBlankString("Primary")
        val current = obj.optJSONObject("CurrentProgram")?.let(::parseProgram)
        return LiveTvChannel(
            id = id,
            serverId = serverId,
            name = name,
            number = obj.optNonBlankString("Number") ?: obj.optNonBlankString("ChannelNumber"),
            channelType = obj.optNonBlankString("ChannelType"),
            isFavorite = obj.optJSONObject("UserData")?.optBoolOrNull("IsFavorite") ?: false,
            logoUrl = logoTag?.let { MediaItemParser.buildImageUrl(transport.currentBaseUrl, id, "Primary", 240, it) },
            currentProgram = current,
        )
    }

    private fun parseProgram(obj: JSONObject): LiveTvProgram? {
        val id = obj.optNonBlankString("Id") ?: return null
        val channelId = obj.optNonBlankString("ChannelId") ?: ""
        val logoTag = obj.optJSONObject("ImageTags")?.optNonBlankString("Primary")
        return LiveTvProgram(
            id = id,
            channelId = channelId,
            name = obj.optNonBlankString("Name") ?: id,
            overview = obj.optNonBlankString("Overview"),
            startDateIso = obj.optNonBlankString("StartDate"),
            endDateIso = obj.optNonBlankString("EndDate"),
            isLive = obj.optBoolOrNull("IsLive") ?: false,
            isSeries = obj.optBoolOrNull("IsSeries") ?: false,
            episodeTitle = obj.optNonBlankString("EpisodeTitle"),
            primaryImageUrl = logoTag?.let { MediaItemParser.buildImageUrl(transport.currentBaseUrl, id, "Primary", 400, it) },
        )
    }
}
