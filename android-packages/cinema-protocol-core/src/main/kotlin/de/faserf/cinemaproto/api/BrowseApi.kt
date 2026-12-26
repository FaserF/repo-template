// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import java.util.concurrent.ConcurrentHashMap

/**
 * Jellyfin & Emby library browsing, Continue Watching, Next Up, collections,
 * playlists, folders, shuffle, filters, alphabetical index counts, extras,
 * and favorite/watched mutations.
 */
class BrowseApi(
    private val transport: MediaServerHttpTransport,
) {
    private val serverId get() = transport.config.id
    private val serverKind get() = transport.config.kind
    private val libraryNameCache = ConcurrentHashMap<String, String>()

    suspend fun getLibraries(): List<LibraryView> {
        val json = transport.getJsonObject("/Users/${transport.userId}/Views")
        return json.optJSONArray("Items").toObjectList().mapNotNull {
            MediaItemParser.parseLibraryView(it, serverId, transport.currentBaseUrl)
        }
    }

    /**
     * Resolves top-level Jellyfin/Emby library names (e.g. `Serien`, `Filme`, `Anime`) for each
     * item using `/Views`, `parentId`, and a cached `/Items/{seriesId|id}/Ancestors` fallback.
     */
    suspend fun resolveLibraryNames(items: List<MediaItem>): Map<String, String> {
        if (items.isEmpty()) return emptyMap()
        val viewNameById = runCatching { getLibraries().associate { it.id to it.name } }
            .getOrDefault(emptyMap())
        val out = LinkedHashMap<String, String>(items.size)
        for (item in items) {
            val lookupId = item.seriesId?.takeIf { it.isNotBlank() }
                ?: item.seasonId?.takeIf { it.isNotBlank() }
                ?: item.id
            val cached = libraryNameCache[lookupId]
            if (!cached.isNullOrBlank()) {
                out[item.id] = cached
                continue
            }
            val direct = item.parentId?.let { viewNameById[it] }
            if (!direct.isNullOrBlank()) {
                libraryNameCache[lookupId] = direct
                out[item.id] = direct
                continue
            }
            val resolved = runCatching {
                val ancestors = transport.getJsonArray(
                    "/Items/$lookupId/Ancestors",
                    mapOf("UserId" to transport.userId),
                ).toObjectList()
                val folder = ancestors.firstOrNull { anc ->
                    val ancId = anc.optString("Id")
                    val ancType = anc.optString("Type")
                    viewNameById.containsKey(ancId) ||
                        ancType.equals("CollectionFolder", ignoreCase = true) ||
                        ancType.equals("UserView", ignoreCase = true)
                }
                folder?.let { anc ->
                    viewNameById[anc.optString("Id")] ?: anc.optNonBlankString("Name")
                }
            }.getOrNull()
            if (!resolved.isNullOrBlank()) {
                libraryNameCache[lookupId] = resolved
                out[item.id] = resolved
            }
        }
        return out
    }

    suspend fun enrichWithLibraryNames(items: List<MediaItem>): List<MediaItem> {
        if (items.isEmpty()) return items
        val resolved = runCatching { resolveLibraryNames(items) }.getOrDefault(emptyMap())
        if (resolved.isEmpty()) return items
        return items.map { item ->
            val lib = resolved[item.id]
            if (lib.isNullOrBlank()) item else item.copy(libraryName = lib)
        }
    }

    suspend fun getContinueWatching(limit: Int = 24, parentId: String? = null): List<MediaItem> {
        val query = mapOf(
            "Limit" to limit.toString(),
            "Recursive" to "true",
            "MediaTypes" to "Video",
            "ParentId" to parentId,
            "Fields" to BrowseQueryOptions.DEFAULT_FIELDS.joinToString(","),
        )
        val json = transport.getJsonObject("/Users/${transport.userId}/Items/Resume", query)
        return enrichWithLibraryNames(parseItems(json))
    }

    suspend fun getNextUp(limit: Int = 24, seriesId: String? = null): List<MediaItem> {
        val query = mapOf(
            "UserId" to transport.userId,
            "Limit" to limit.toString(),
            "SeriesId" to seriesId,
            "Fields" to BrowseQueryOptions.DEFAULT_FIELDS.joinToString(","),
        )
        val json = transport.getJsonObject("/Shows/NextUp", query)
        return enrichWithLibraryNames(parseItems(json))
    }

    suspend fun getLibraryItems(
        parentId: String,
        options: BrowseQueryOptions = BrowseQueryOptions(),
    ): PagedResult<MediaItem> {
        val query = buildMap<String, String?> {
            put("ParentId", parentId)
            put("StartIndex", options.startIndex.toString())
            put("Limit", options.limit.toString())
            put("Recursive", options.recursive.toString())
            put("SortBy", options.sortBy.wireValue)
            put("SortOrder", options.sortOrder.wireValue)
            if (options.genres.isNotEmpty()) put("Genres", options.genres.joinToString("|"))
            if (options.years.isNotEmpty()) put("Years", options.years.joinToString(","))
            if (options.filters.isNotEmpty()) put("Filters", options.filters.joinToString(","))
            if (!options.nameStartsWith.isNullOrBlank()) put("NameStartsWith", options.nameStartsWith)
            if (options.includeItemTypes.isNotEmpty()) {
                put("IncludeItemTypes", options.includeItemTypes.joinToString(","))
            }
            if (options.fields.isNotEmpty()) put("Fields", options.fields.joinToString(","))
        }
        val json = transport.getJsonObject("/Users/${transport.userId}/Items", query)
        val items = enrichWithLibraryNames(parseItems(json))
        return PagedResult(
            items = items,
            totalRecordCount = json.optIntOrNull("TotalRecordCount") ?: items.size,
            startIndex = options.startIndex,
        )
    }

    suspend fun getFolderItems(parentId: String, startIndex: Int = 0, limit: Int = 100): PagedResult<MediaItem> =
        getLibraryItems(
            parentId = parentId,
            options = BrowseQueryOptions(
                startIndex = startIndex,
                limit = limit,
                recursive = false,
                sortBy = MediaSortBy.SORT_NAME,
            ),
        )

    suspend fun getCollections(limit: Int = 100): List<MediaItem> =
        queryByTypes(listOf("BoxSet"), limit)

    suspend fun getPlaylists(limit: Int = 100): List<MediaItem> =
        queryByTypes(listOf("Playlist"), limit)

    suspend fun getMovies(parentId: String? = null, options: BrowseQueryOptions = BrowseQueryOptions()): PagedResult<MediaItem> =
        queryTypedItems(parentId, listOf("Movie"), options)

    suspend fun getSeries(parentId: String? = null, options: BrowseQueryOptions = BrowseQueryOptions()): PagedResult<MediaItem> =
        queryTypedItems(parentId, listOf("Series"), options)

    suspend fun getSeasons(seriesId: String): List<MediaItem> {
        val json = transport.getJsonObject(
            "/Shows/$seriesId/Seasons",
            mapOf("UserId" to transport.userId, "Fields" to "Overview,ProviderIds,DateCreated"),
        )
        return parseItems(json)
    }

    suspend fun getEpisodes(seriesId: String, seasonId: String? = null): List<MediaItem> {
        val json = transport.getJsonObject(
            "/Shows/$seriesId/Episodes",
            mapOf(
                "UserId" to transport.userId,
                "SeasonId" to seasonId,
                "Fields" to BrowseQueryOptions.DEFAULT_FIELDS.joinToString(","),
            ),
        )
        return parseItems(json)
    }

    suspend fun getItemDetails(itemId: String): MediaItem {
        val json = transport.getJsonObject("/Users/${transport.userId}/Items/$itemId")
        return MediaItemParser.parseItem(json, serverId, serverKind, transport.currentBaseUrl)
            ?: throw IllegalStateException("Failed to parse media item $itemId")
    }

    suspend fun getSpecialFeatures(itemId: String): List<MediaItem> {
        val arr = transport.getJsonArray("/Users/${transport.userId}/Items/$itemId/SpecialFeatures")
        return arr.toObjectList().mapNotNull {
            MediaItemParser.parseItem(it, serverId, serverKind, transport.currentBaseUrl)
        }
    }

    suspend fun shuffleLibrary(
        parentId: String,
        includeItemTypes: List<String> = listOf("Movie", "Episode"),
        limit: Int = 25,
    ): List<MediaItem> = getLibraryItems(
        parentId = parentId,
        options = BrowseQueryOptions(
            startIndex = 0,
            limit = limit,
            sortBy = MediaSortBy.RANDOM,
            recursive = true,
            includeItemTypes = includeItemTypes,
        ),
    ).items

    suspend fun getAlphabeticalIndexCounts(
        parentId: String,
        includeItemTypes: List<String> = emptyList(),
    ): List<AlphaIndexCount> {
        val query = buildMap<String, String?> {
            put("ParentId", parentId)
            put("Recursive", "true")
            put("Fields", "SortName")
            if (includeItemTypes.isNotEmpty()) put("IncludeItemTypes", includeItemTypes.joinToString(","))
        }
        val json = transport.getJsonObject("/Users/${transport.userId}/Items", query)
        val counts = LinkedHashMap<String, Int>()
        for (obj in json.optJSONArray("Items").toObjectList()) {
            val raw = obj.optString("SortName", obj.optString("Name", "")).trim()
            val first = raw.firstOrNull()?.uppercaseChar() ?: continue
            val bucket = if (first in 'A'..'Z') first.toString() else "#"
            counts[bucket] = (counts[bucket] ?: 0) + 1
        }
        return counts.entries
            .sortedWith(compareBy { if (it.key == "#") "{" else it.key })
            .map { AlphaIndexCount(letter = it.key, count = it.value) }
    }

    suspend fun setFavorite(itemId: String, favorite: Boolean): Boolean {
        val path = "/Users/${transport.userId}/FavoriteItems/$itemId"
        if (favorite) transport.postJson(path) else transport.delete(path)
        return favorite
    }

    suspend fun setPlayed(itemId: String, played: Boolean): Boolean {
        val path = "/Users/${transport.userId}/PlayedItems/$itemId"
        if (played) transport.postJson(path) else transport.delete(path)
        return played
    }

    private suspend fun queryByTypes(types: List<String>, limit: Int): List<MediaItem> {
        val json = transport.getJsonObject(
            "/Users/${transport.userId}/Items",
            mapOf(
                "Recursive" to "true",
                "IncludeItemTypes" to types.joinToString(","),
                "Limit" to limit.toString(),
                "SortBy" to MediaSortBy.SORT_NAME.wireValue,
                "Fields" to BrowseQueryOptions.DEFAULT_FIELDS.joinToString(","),
            ),
        )
        return parseItems(json)
    }

    private suspend fun queryTypedItems(
        parentId: String?,
        types: List<String>,
        options: BrowseQueryOptions,
    ): PagedResult<MediaItem> {
        val merged = options.copy(includeItemTypes = types)
        if (parentId != null) return getLibraryItems(parentId, merged)
        val query = buildMap<String, String?> {
            put("StartIndex", merged.startIndex.toString())
            put("Limit", merged.limit.toString())
            put("Recursive", "true")
            put("SortBy", merged.sortBy.wireValue)
            put("SortOrder", merged.sortOrder.wireValue)
            put("IncludeItemTypes", types.joinToString(","))
            if (merged.genres.isNotEmpty()) put("Genres", merged.genres.joinToString("|"))
            if (merged.years.isNotEmpty()) put("Years", merged.years.joinToString(","))
            if (merged.filters.isNotEmpty()) put("Filters", merged.filters.joinToString(","))
            if (!merged.nameStartsWith.isNullOrBlank()) put("NameStartsWith", merged.nameStartsWith)
            if (merged.fields.isNotEmpty()) put("Fields", merged.fields.joinToString(","))
        }
        val json = transport.getJsonObject("/Users/${transport.userId}/Items", query)
        val items = enrichWithLibraryNames(parseItems(json))
        return PagedResult(
            items = items,
            totalRecordCount = json.optIntOrNull("TotalRecordCount") ?: items.size,
            startIndex = merged.startIndex,
        )
    }

    private fun parseItems(json: org.json.JSONObject): List<MediaItem> =
        json.optJSONArray("Items").toObjectList().mapNotNull {
            MediaItemParser.parseItem(it, serverId, serverKind, transport.currentBaseUrl)
        }
}
