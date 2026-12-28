// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optLongOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import de.faserf.cinemaproto.common.toStringList
import de.faserf.cinemaproto.vault.MediaServerKind
import org.json.JSONObject

/**
 * Shared MediaBrowser JSON parser and cross-server deduplication engine.
 */
object MediaItemParser {
    private const val TICKS_PER_MS = 10_000L

    fun ticksToMs(ticks: Long?): Long? = ticks?.let { (it / TICKS_PER_MS).coerceAtLeast(0L) }
    fun msToTicks(ms: Long): Long = (ms.coerceAtLeast(0L)) * TICKS_PER_MS

    fun buildImageUrl(
        baseUrl: String,
        itemId: String,
        imageType: String,
        maxWidth: Int? = null,
        tag: String? = null,
    ): String {
        val clean = normalizeBaseUrl(baseUrl)
        val params = buildList {
            if (maxWidth != null && maxWidth > 0) add("maxWidth=$maxWidth")
            if (!tag.isNullOrBlank()) add("tag=$tag")
        }
        val query = if (params.isEmpty()) "" else "?${params.joinToString("&")}"
        return "$clean/Items/$itemId/Images/$imageType$query"
    }

    fun parseLibraryView(obj: JSONObject, serverId: String, baseUrl: String): LibraryView? {
        val id = obj.optNonBlankString("Id") ?: return null
        val name = obj.optNonBlankString("Name") ?: id
        val tags = obj.optJSONObject("ImageTags")
        val primaryTag = tags?.optNonBlankString("Primary")
        return LibraryView(
            id = id,
            serverId = serverId,
            name = name,
            collectionType = obj.optNonBlankString("CollectionType"),
            itemCount = obj.optIntOrNull("ChildCount"),
            primaryImageUrl = primaryTag?.let { buildImageUrl(baseUrl, id, "Primary", 600, it) },
        )
    }

    fun parseItem(
        obj: JSONObject,
        serverId: String,
        serverKind: MediaServerKind,
        baseUrl: String,
    ): MediaItem? {
        val id = obj.optNonBlankString("Id") ?: return null
        val name = obj.optNonBlankString("Name") ?: id
        val type = obj.optNonBlankString("Type") ?: "Unknown"
        val userData = obj.optJSONObject("UserData")
        val imageTags = obj.optJSONObject("ImageTags")
        val backdropTags = obj.optJSONArray("BackdropImageTags").toStringList()
        val providerIds = obj.optJSONObject("ProviderIds")

        val sources = obj.optJSONArray("MediaSources").toObjectList().map(::parseMediaSource)
        val primarySource = sources.firstOrNull()
        val chapters = obj.optJSONArray("Chapters").toObjectList().mapIndexed { idx, ch ->
            MediaChapter(
                name = ch.optNonBlankString("Name") ?: "Chapter ${idx + 1}",
                startPositionMs = ticksToMs(ch.optLongOrNull("StartPositionTicks")) ?: 0L,
                imageTag = ch.optNonBlankString("ImageTag"),
            )
        }
        val people = obj.optJSONArray("People").toObjectList().mapNotNull { p ->
            parsePerson(p, serverId, baseUrl)
        }
        val remoteTrailers = obj.optJSONArray("RemoteTrailers").toObjectList().mapNotNull { tr ->
            tr.optNonBlankString("Url")
        }
        val trickplay = obj.optJSONObject("Trickplay")?.let { parseTrickplayManifests(id, it) } ?: emptyList()

        val primaryTag = imageTags?.optNonBlankString("Primary")
        val logoTag = imageTags?.optNonBlankString("Logo")
        val thumbTag = imageTags?.optNonBlankString("Thumb")
        val backdropTag = backdropTags.firstOrNull()
        val seriesId = obj.optNonBlankString("SeriesId")
        val seriesPrimaryTag = obj.optNonBlankString("SeriesPrimaryImageTag")
        val parentThumbItemId = obj.optNonBlankString("ParentThumbItemId") ?: seriesId
        val parentThumbTag = obj.optNonBlankString("ParentThumbImageTag")
        val parentBackdropItemId = obj.optNonBlankString("ParentBackdropItemId") ?: seriesId
        val parentBackdropTag = obj.optJSONArray("ParentBackdropImageTags").toStringList().firstOrNull()

        return MediaItem(
            id = id,
            serverId = serverId,
            serverKind = serverKind,
            name = name,
            type = type,
            overview = obj.optNonBlankString("Overview"),
            productionYear = obj.optIntOrNull("ProductionYear"),
            premiereDate = obj.optNonBlankString("PremiereDate"),
            officialRating = obj.optNonBlankString("OfficialRating"),
            communityRating = obj.optDoubleOrNull("CommunityRating"),
            criticRating = obj.optDoubleOrNull("CriticRating"),
            runTimeMs = ticksToMs(obj.optLongOrNull("RunTimeTicks")),
            playbackPositionMs = ticksToMs(userData?.optLongOrNull("PlaybackPositionTicks")) ?: 0L,
            played = userData?.optBoolOrNull("Played") ?: false,
            isFavorite = userData?.optBoolOrNull("IsFavorite") ?: false,
            playedPercentage = userData?.optDoubleOrNull("PlayedPercentage"),
            seriesId = seriesId,
            seriesName = obj.optNonBlankString("SeriesName"),
            seasonId = obj.optNonBlankString("SeasonId"),
            seasonName = obj.optNonBlankString("SeasonName"),
            indexNumber = obj.optIntOrNull("IndexNumber"),
            parentIndexNumber = obj.optIntOrNull("ParentIndexNumber"),
            albumId = obj.optNonBlankString("AlbumId"),
            albumName = obj.optNonBlankString("Album"),
            artists = obj.optJSONArray("Artists").toStringList(),
            genres = obj.optJSONArray("Genres").toStringList(),
            isFolder = obj.optBoolOrNull("IsFolder") ?: false,
            externalIds = parseExternalIds(providerIds),
            mediaSources = sources,
            chapters = chapters,
            people = people,
            remoteTrailers = remoteTrailers,
            trickplay = trickplay,
            primaryImageUrl = primaryTag?.let { buildImageUrl(baseUrl, id, "Primary", 600, it) },
            backdropImageUrl = backdropTag?.let { buildImageUrl(baseUrl, id, "Backdrop", 1280, it) },
            logoImageUrl = logoTag?.let { buildImageUrl(baseUrl, id, "Logo", 600, it) },
            thumbImageUrl = thumbTag?.let { buildImageUrl(baseUrl, id, "Thumb", 640, it) },
            seriesPrimaryImageUrl = if (seriesId != null && seriesPrimaryTag != null) {
                buildImageUrl(baseUrl, seriesId, "Primary", 600, seriesPrimaryTag)
            } else {
                null
            },
            parentThumbImageUrl = if (parentThumbItemId != null && parentThumbTag != null) {
                buildImageUrl(baseUrl, parentThumbItemId, "Thumb", 640, parentThumbTag)
            } else {
                null
            },
            parentBackdropImageUrl = if (parentBackdropItemId != null && parentBackdropTag != null) {
                buildImageUrl(baseUrl, parentBackdropItemId, "Backdrop", 1280, parentBackdropTag)
            } else {
                null
            },
            badges = MediaBadgeParser.parse(primarySource),
            lastPlayedDate = userData?.optNonBlankString("LastPlayedDate"),
            dateCreated = obj.optNonBlankString("DateCreated"),
            parentId = obj.optNonBlankString("ParentId"),
        )
    }

    fun parsePerson(obj: JSONObject, serverId: String, baseUrl: String): MediaPerson? {
        val id = obj.optNonBlankString("Id") ?: return null
        val name = obj.optNonBlankString("Name") ?: id
        val tag = obj.optNonBlankString("PrimaryImageTag")
            ?: obj.optJSONObject("ImageTags")?.optNonBlankString("Primary")
        return MediaPerson(
            id = id,
            serverId = serverId,
            name = name,
            role = obj.optNonBlankString("Role"),
            type = obj.optNonBlankString("Type"),
            primaryImageUrl = tag?.let { buildImageUrl(baseUrl, id, "Primary", 400, it) },
        )
    }

    fun parseMediaSource(obj: JSONObject): MediaSource {
        val streams = obj.optJSONArray("MediaStreams").toObjectList().map(::parseMediaStream)
        return MediaSource(
            id = obj.optNonBlankString("Id") ?: "",
            name = obj.optNonBlankString("Name"),
            container = obj.optNonBlankString("Container"),
            path = obj.optNonBlankString("Path"),
            sizeBytes = obj.optLongOrNull("Size"),
            bitRate = obj.optLongOrNull("Bitrate"),
            runTimeTicks = obj.optLongOrNull("RunTimeTicks"),
            supportsDirectPlay = obj.optBoolOrNull("SupportsDirectPlay") ?: true,
            supportsDirectStream = obj.optBoolOrNull("SupportsDirectStream") ?: true,
            supportsTranscoding = obj.optBoolOrNull("SupportsTranscoding") ?: true,
            protocol = obj.optNonBlankString("Protocol"),
            directStreamUrl = obj.optNonBlankString("DirectStreamUrl"),
            streams = streams,
        )
    }

    fun parseMediaStream(obj: JSONObject): MediaStream = MediaStream(
        index = obj.optIntOrNull("Index") ?: 0,
        type = obj.optNonBlankString("Type") ?: "Unknown",
        codec = obj.optNonBlankString("Codec"),
        title = obj.optNonBlankString("Title"),
        displayTitle = obj.optNonBlankString("DisplayTitle"),
        language = obj.optNonBlankString("Language"),
        width = obj.optIntOrNull("Width"),
        height = obj.optIntOrNull("Height"),
        bitRate = obj.optLongOrNull("BitRate"),
        bitDepth = obj.optIntOrNull("BitDepth"),
        frameRate = obj.optDoubleOrNull("RealFrameRate") ?: obj.optDoubleOrNull("AverageFrameRate"),
        channels = obj.optIntOrNull("Channels"),
        channelLayout = obj.optNonBlankString("ChannelLayout"),
        profile = obj.optNonBlankString("Profile"),
        videoRange = obj.optNonBlankString("VideoRange"),
        videoRangeType = obj.optNonBlankString("VideoRangeType"),
        videoDoViTitle = obj.optNonBlankString("VideoDoViTitle"),
        dvProfile = obj.optIntOrNull("DvProfile"),
        isDefault = obj.optBoolOrNull("IsDefault") ?: false,
        isForced = obj.optBoolOrNull("IsForced") ?: false,
        isExternal = obj.optBoolOrNull("IsExternal") ?: false,
        isHearingImpaired = obj.optBoolOrNull("IsHearingImpaired") ?: false,
        isTextSubtitle = obj.optBoolOrNull("IsTextSubtitleStream") ?: false,
        deliveryUrl = obj.optNonBlankString("DeliveryUrl"),
    )

    fun parseExternalIds(obj: JSONObject?): ExternalIds {
        if (obj == null) return ExternalIds()
        fun lookup(vararg names: String): String? {
            for (key in obj.keys()) {
                if (names.any { it.equals(key, ignoreCase = true) }) {
                    val v = obj.optNonBlankString(key)
                    if (v != null) return v
                }
            }
            return null
        }
        return ExternalIds(
            tmdbId = lookup("Tmdb"),
            tvdbId = lookup("Tvdb"),
            imdbId = lookup("Imdb"),
            musicBrainzId = lookup("MusicBrainzTrack", "MusicBrainzAlbum", "MusicBrainzArtist"),
        )
    }

    fun parseTrickplayManifests(itemId: String, trickplayJson: JSONObject): List<TrickplayManifest> {
        val result = mutableListOf<TrickplayManifest>()
        trickplayJson.keys().forEach { mediaSourceId ->
            val sourceObj = trickplayJson.optJSONObject(mediaSourceId) ?: return@forEach
            sourceObj.keys().forEach { widthKey ->
                val width = widthKey.toIntOrNull() ?: return@forEach
                val info = sourceObj.optJSONObject(widthKey) ?: return@forEach
                result += TrickplayManifest(
                    itemId = itemId,
                    mediaSourceId = mediaSourceId,
                    width = info.optIntOrNull("Width") ?: width,
                    height = info.optIntOrNull("Height") ?: 0,
                    tileWidth = info.optIntOrNull("TileWidth") ?: 10,
                    tileHeight = info.optIntOrNull("TileHeight") ?: 10,
                    thumbnailCount = info.optIntOrNull("ThumbnailCount") ?: 0,
                    intervalMs = info.optIntOrNull("Interval") ?: 10_000,
                    bandwidth = info.optLongOrNull("Bandwidth"),
                )
            }
        }
        return result.sortedWith(compareBy<TrickplayManifest> { it.mediaSourceId }.thenBy { it.width })
    }

    /**
     * Cross-server deduplication returning multi-copy candidates.
     * Matches items sharing any external ID (TMDb, TVDb, IMDb, MusicBrainz) for the same
     * item type and episode coordinates; falls back to `serverId:itemId` when no external ID exists.
     */
    fun dedupeByExternalId(
        items: List<MediaItem>,
        preferredServerId: String? = null,
    ): List<DeduplicatedItem<MediaItem>> {
        if (items.isEmpty()) return emptyList()
        val groups = LinkedHashMap<String, MutableList<MediaItem>>()
        val keyToCanonical = HashMap<String, String>()

        for (item in items) {
            val keys = item.externalIds.dedupeKeys(
                kind = item.type,
                seasonNumber = item.parentIndexNumber,
                episodeNumber = item.indexNumber,
            )
            val fallbackKey = "item:${item.serverId}:${item.id}"
            val matchedCanonical = keys.firstNotNullOfOrNull { keyToCanonical[it] }
                ?: keys.firstOrNull()
                ?: fallbackKey
            for (k in keys) keyToCanonical.putIfAbsent(k, matchedCanonical)
            groups.getOrPut(matchedCanonical) { mutableListOf() }.add(item)
        }

        return groups.entries.map { (key, candidates) ->
            val sorted = candidates.sortedWith(
                compareByDescending<MediaItem> { it.lastPlayedDate.orEmpty() }
                    .thenByDescending { it.serverId == preferredServerId }
                    .thenByDescending { it.playbackPositionMs }
                    .thenByDescending { it.mediaSources.firstOrNull()?.bitRate ?: 0L },
            )
            DeduplicatedItem(
                primary = sorted.first(),
                alternatives = sorted.drop(1),
                matchKey = if (key.startsWith("item:")) null else key,
            )
        }
    }
}
