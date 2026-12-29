// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optLongOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList

/**
 * Music streaming bitrate presets for Jellyfin & Emby audio playback.
 */
enum class MusicBitratePreset(
    val wireName: String,
    val label: String,
    val bitrateBps: Long?,
) {
    ORIGINAL("original", "Original", null),
    KBPS_320("320", "320 kbps", 320_000L),
    KBPS_192("192", "192 kbps", 192_000L),
    KBPS_128("128", "128 kbps", 128_000L),
    ;

    companion object {
        fun fromWire(value: String?): MusicBitratePreset =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: ORIGINAL
    }
}

/**
 * Single lyric line; [startMs] is non-null when synchronized LRC timestamps are present.
 */
data class LyricLine(
    val text: String,
    val startMs: Long? = null,
)

/**
 * Synced or plain lyrics payload returned by `/Audio/{id}/Lyrics`.
 */
data class LyricsResult(
    val itemId: String,
    val lines: List<LyricLine>,
    val isSynced: Boolean,
)

/**
 * Music browsing (Artists, Albums, Tracks), Instant Mix, Lyrics, and audio stream URL builder.
 */
class MusicApi(
    private val transport: MediaServerHttpTransport,
) {
    private val serverId get() = transport.config.id
    private val serverKind get() = transport.config.kind

    suspend fun getArtists(parentId: String? = null, startIndex: Int = 0, limit: Int = 100): PagedResult<MediaItem> {
        val query = buildMap<String, String?> {
            put("UserId", transport.userId)
            put("StartIndex", startIndex.toString())
            put("Limit", limit.toString())
            put("ParentId", parentId)
            put("Fields", "Overview,Genres,ProviderIds")
        }
        val json = transport.getJsonObject("/Artists/AlbumArtists", query)
        val items = parseItems(json)
        return PagedResult(items, json.optIntOrNull("TotalRecordCount") ?: items.size, startIndex)
    }

    suspend fun getAlbums(
        parentId: String? = null,
        artistId: String? = null,
        startIndex: Int = 0,
        limit: Int = 100,
    ): PagedResult<MediaItem> {
        val query = buildMap<String, String?> {
            put("ParentId", parentId)
            put("ArtistIds", artistId)
            put("Recursive", "true")
            put("IncludeItemTypes", "MusicAlbum")
            put("StartIndex", startIndex.toString())
            put("Limit", limit.toString())
            put("SortBy", MediaSortBy.SORT_NAME.wireValue)
            put("Fields", "Overview,Genres,ProviderIds,DateCreated")
        }
        val json = transport.getJsonObject("/Users/${transport.userId}/Items", query)
        val items = parseItems(json)
        return PagedResult(items, json.optIntOrNull("TotalRecordCount") ?: items.size, startIndex)
    }

    suspend fun getTracks(
        albumId: String? = null,
        artistId: String? = null,
        parentId: String? = null,
        startIndex: Int = 0,
        limit: Int = 200,
    ): PagedResult<MediaItem> {
        val query = buildMap<String, String?> {
            put("ParentId", albumId ?: parentId)
            put("ArtistIds", artistId)
            put("Recursive", "true")
            put("IncludeItemTypes", "Audio")
            put("StartIndex", startIndex.toString())
            put("Limit", limit.toString())
            put("SortBy", if (albumId != null) "ParentIndexNumber,IndexNumber,SortName" else "SortName")
            put("Fields", "MediaSources,ProviderIds,Genres")
        }
        val json = transport.getJsonObject("/Users/${transport.userId}/Items", query)
        val items = parseItems(json)
        return PagedResult(items, json.optIntOrNull("TotalRecordCount") ?: items.size, startIndex)
    }

    suspend fun getInstantMix(seedItemId: String, limit: Int = 50): List<MediaItem> {
        val json = transport.getJsonObject(
            "/Items/$seedItemId/InstantMix",
            mapOf("UserId" to transport.userId, "Limit" to limit.toString()),
        )
        return parseItems(json)
    }

    suspend fun getLyrics(trackId: String): LyricsResult? {
        val json = try {
            transport.getJsonObject("/Audio/$trackId/Lyrics")
        } catch (ex: CinemaHttpException) {
            if (ex.statusCode == 404 || ex.statusCode == 501) return null else throw ex
        }
        val rawLines = json.optJSONArray("Lyrics").toObjectList()
        if (rawLines.isEmpty()) return null
        val lines = rawLines.map { line ->
            val startTicks = line.optLongOrNull("Start")
            LyricLine(
                text = line.optNonBlankString("Text").orEmpty(),
                startMs = MediaItemParser.ticksToMs(startTicks),
            )
        }
        val synced = lines.any { it.startMs != null }
        return LyricsResult(itemId = trackId, lines = lines, isSynced = synced)
    }

    fun buildAudioStreamUrl(
        trackId: String,
        preset: MusicBitratePreset = MusicBitratePreset.ORIGINAL,
        container: String = "aac",
    ): String {
        val authKey = transport.apiKeyQueryParam
        val tok = transport.config.token?.trim().orEmpty()
        if (preset == MusicBitratePreset.ORIGINAL || preset.bitrateBps == null) {
            return transport.buildUrl(
                "/Audio/$trackId/stream",
                buildMap {
                    put("Static", "true")
                    if (tok.isNotBlank()) put(authKey, tok)
                },
            )
        }
        return transport.buildUrl(
            "/Audio/$trackId/universal",
            buildMap {
                val uid = transport.userId.trim()
                if (uid.isNotBlank() && !uid.equals("me", ignoreCase = true)) put("UserId", uid)
                put("DeviceId", transport.config.deviceId)
                put("MaxStreamingBitrate", preset.bitrateBps.toString())
                put("AudioBitRate", preset.bitrateBps.toString())
                put("Container", "opus,webm|opus,mp3,aac,m4a|aac,flac,wav")
                put("TranscodingContainer", container)
                put("TranscodingProtocol", "http")
                put("AudioCodec", container)
                if (tok.isNotBlank()) put(authKey, tok)
            },
        )
    }

    private fun parseItems(json: org.json.JSONObject): List<MediaItem> =
        json.optJSONArray("Items").toObjectList().mapNotNull {
            MediaItemParser.parseItem(it, serverId, serverKind, transport.currentBaseUrl)
        }
}
