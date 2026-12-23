// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList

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
 * Live TV channel listing, paginated EPG grid windowing, favorites, and tune URL builder.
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

    /**
     * Loads a paginated EPG grid window grouped by channel ID.
     */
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
        for (list in grouped.values) {
            list.sortBy { it.startDateIso.orEmpty() }
        }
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

    fun buildTuneUrl(
        channelId: String,
        container: String = "m3u8",
        maxBitrateBps: Long? = null,
    ): String = transport.buildUrl(
        "/Videos/$channelId/master.$container",
        mapOf(
            "LiveStreamId" to channelId,
            "VideoBitrate" to maxBitrateBps?.toString(),
            "DeviceId" to transport.config.deviceId,
            "api_key" to transport.config.token,
        ),
    )

    private fun parseChannel(obj: org.json.JSONObject): LiveTvChannel? {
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

    private fun parseProgram(obj: org.json.JSONObject): LiveTvProgram? {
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
