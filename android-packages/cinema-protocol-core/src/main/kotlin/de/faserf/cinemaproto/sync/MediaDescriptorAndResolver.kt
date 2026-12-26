// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.sync

import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaSource
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optLongOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import org.json.JSONObject
import kotlin.math.abs

/**
 * Cross-server media descriptor carried inside Watch Party v2 `broadcast` payloads
 * so Jellyfin and Emby peers can locate and sync their own local copies.
 */
data class MediaDescriptor(
    val imdb: String? = null,
    val tmdb: String? = null,
    val tvdb: String? = null,
    val type: String,
    val title: String,
    val seriesTitle: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val durationMs: Long,
    val sourceServerId: String? = null,
    val sourceItemId: String? = null,
    val sourceMediaSourceId: String? = null,
    val fileName: String? = null,
    val sizeBytes: Long? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        imdb?.let { put("imdb", it) }
        tmdb?.let { put("tmdb", it) }
        tvdb?.let { put("tvdb", it) }
        put("type", type)
        put("title", title)
        seriesTitle?.let { put("seriesTitle", it) }
        seasonNumber?.let { put("seasonNumber", it) }
        episodeNumber?.let { put("episodeNumber", it) }
        put("durationMs", durationMs)
        sourceServerId?.let { put("sourceServerId", it) }
        sourceItemId?.let { put("sourceItemId", it) }
        sourceMediaSourceId?.let { put("sourceMediaSourceId", it) }
        fileName?.let { put("fileName", it) }
        sizeBytes?.let { put("sizeBytes", it) }
    }

    companion object {
        fun fromMediaItem(item: MediaItem, source: MediaSource? = item.mediaSources.firstOrNull()): MediaDescriptor {
            val rawPath = source?.path
            val baseName = rawPath?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() }
            val durationMs = ((source?.runTimeTicks ?: 0L) / 10_000L).takeIf { it > 0L } ?: item.runTimeMs ?: 0L
            return MediaDescriptor(
                imdb = item.externalIds.imdbId?.lowercase(),
                tmdb = item.externalIds.tmdbId,
                tvdb = item.externalIds.tvdbId,
                type = item.type.lowercase(),
                title = item.name,
                seriesTitle = item.seriesName,
                seasonNumber = item.parentIndexNumber,
                episodeNumber = item.indexNumber,
                durationMs = durationMs,
                sourceServerId = item.serverId,
                sourceItemId = item.id,
                sourceMediaSourceId = source?.id,
                fileName = baseName,
                sizeBytes = source?.sizeBytes,
            )
        }

        fun fromJson(obj: JSONObject?): MediaDescriptor? {
            if (obj == null) return null
            val title = obj.optNonBlankString("title") ?: return null
            val type = obj.optNonBlankString("type")?.lowercase() ?: "movie"
            return MediaDescriptor(
                imdb = obj.optNonBlankString("imdb")?.lowercase(),
                tmdb = obj.optNonBlankString("tmdb"),
                tvdb = obj.optNonBlankString("tvdb"),
                type = type,
                title = title,
                seriesTitle = obj.optNonBlankString("seriesTitle"),
                seasonNumber = obj.optIntOrNull("seasonNumber"),
                episodeNumber = obj.optIntOrNull("episodeNumber"),
                durationMs = obj.optLongOrNull("durationMs") ?: 0L,
                sourceServerId = obj.optNonBlankString("sourceServerId"),
                sourceItemId = obj.optNonBlankString("sourceItemId"),
                sourceMediaSourceId = obj.optNonBlankString("sourceMediaSourceId"),
                fileName = obj.optNonBlankString("fileName"),
                sizeBytes = obj.optLongOrNull("sizeBytes"),
            )
        }
    }
}

/**
 * Ranked playable candidate resolved for a peer on its connected Jellyfin/Emby servers.
 */
data class ResolvedRoomCopy(
    val item: MediaItem,
    val mediaSource: MediaSource?,
    val score: Int,
    val matchReason: String,
    val durationDeltaMs: Long,
)

/**
 * Deterministic cross-server Jellyfin/Emby copy matcher for Watch Party v2 rooms.
 * Precedence: exact server+item shortcut > external IDs (imdb/tmdb/tvdb) > file size+name > normalized title+episode.
 */
object RoomTitleResolver {
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    fun resolve(descriptor: MediaDescriptor, libraryItems: List<MediaItem>): List<ResolvedRoomCopy> {
        val candidates = mutableListOf<ResolvedRoomCopy>()
        for (item in libraryItems) {
            if (!kindsCompatible(descriptor.type, item.type)) continue
            val sources: List<MediaSource?> = if (item.mediaSources.isEmpty()) listOf(null) else item.mediaSources
            for (src in sources) {
                val match = scoreCandidate(descriptor, item, src) ?: continue
                candidates.add(match)
            }
        }
        return candidates.sortedWith(
            compareByDescending<ResolvedRoomCopy> { it.score }
                .thenBy { it.durationDeltaMs }
                .thenBy { it.item.serverId }
                .thenBy { it.item.id },
        )
    }

    private fun scoreCandidate(desc: MediaDescriptor, item: MediaItem, source: MediaSource?): ResolvedRoomCopy? {
        val itemDur = ((source?.runTimeTicks ?: 0L) / 10_000L).takeIf { it > 0L } ?: item.runTimeMs ?: 0L
        val durDelta = if (desc.durationMs > 0L && itemDur > 0L) abs(desc.durationMs - itemDur) else Long.MAX_VALUE / 2
        val baseFile = source?.path?.substringAfterLast('/')?.substringAfterLast('\\')

        // 1. Exact shared server/item/version shortcut
        if (!desc.sourceServerId.isNullOrBlank() && desc.sourceServerId == item.serverId && desc.sourceItemId == item.id) {
            val sameVersion = desc.sourceMediaSourceId != null && desc.sourceMediaSourceId == source?.id
            return ResolvedRoomCopy(item, source, if (sameVersion) 1000 else 950, if (sameVersion) "exact_version" else "exact_item", durDelta)
        }

        // 2. External catalogue ID match (movies & episodes)
        val isEpisode = normalizeKind(desc.type) == "episode"
        val epMatches = !isEpisode || (desc.seasonNumber == item.parentIndexNumber && desc.episodeNumber == item.indexNumber)
        if (epMatches) {
            if (!desc.imdb.isNullOrBlank() && desc.imdb.equals(item.externalIds.imdbId, ignoreCase = true)) {
                return ResolvedRoomCopy(item, source, 850 + durBonus(durDelta), "imdb", durDelta)
            }
            if (!desc.tmdb.isNullOrBlank() && desc.tmdb == item.externalIds.tmdbId) {
                return ResolvedRoomCopy(item, source, 820 + durBonus(durDelta), "tmdb", durDelta)
            }
            if (!desc.tvdb.isNullOrBlank() && desc.tvdb == item.externalIds.tvdbId) {
                return ResolvedRoomCopy(item, source, 800 + durBonus(durDelta), "tvdb", durDelta)
            }
        }

        // 3. Exact file size & basename match (useful for unindexed videos/clips)
        if (desc.sizeBytes != null && desc.sizeBytes > 0L && source?.sizeBytes == desc.sizeBytes &&
            !desc.fileName.isNullOrBlank() && desc.fileName.equals(baseFile, ignoreCase = true)
        ) {
            return ResolvedRoomCopy(item, source, 750, "file_match", durDelta)
        }

        // 4. Fallback normalized title (+ series/season/episode for episodes)
        if (epMatches && normalizeTitle(desc.title) == normalizeTitle(item.name)) {
            if (isEpisode && !desc.seriesTitle.isNullOrBlank() &&
                normalizeTitle(desc.seriesTitle) != normalizeTitle(item.seriesName.orEmpty())
            ) {
                return null
            }
            return ResolvedRoomCopy(item, source, 500 + durBonus(durDelta), "title", durDelta)
        }
        return null
    }

    private fun durBonus(deltaMs: Long): Int = when {
        deltaMs <= 2_000L -> 40
        deltaMs <= 10_000L -> 25
        deltaMs <= 60_000L -> 10
        else -> 0
    }

    private fun kindsCompatible(a: String, b: String): Boolean = normalizeKind(a) == normalizeKind(b)

    private fun normalizeKind(raw: String): String = when (raw.trim().lowercase()) {
        "movie" -> "movie"
        "episode" -> "episode"
        else -> "video"
    }

    private fun normalizeTitle(raw: String): String =
        raw.trim().lowercase().replace(NON_ALNUM, " ").trim()
}
