// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.encodeQueryParam
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toIntList
import de.faserf.cinemaproto.common.toObjectList
import de.faserf.cinemaproto.common.toStringList
import org.json.JSONArray
import org.json.JSONObject

/**
 * Full biography & metadata record for a person (actor, director, writer) from `/Persons/{id}`.
 */
data class PersonDetail(
    val id: String,
    val serverId: String,
    val name: String,
    val overview: String? = null,
    val birthDateIso: String? = null,
    val deathDateIso: String? = null,
    val productionLocations: List<String> = emptyList(),
    val externalIds: ExternalIds = ExternalIds(),
    val primaryImageUrl: String? = null,
    val backdropImageUrl: String? = null,
    val isFavorite: Boolean = false,
    val tags: List<String> = emptyList(),
)

/**
 * Facet values returned by `/Items/Filters` for multi-facet library browsing.
 */
data class LibraryFilters(
    val genres: List<String> = emptyList(),
    val officialRatings: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val years: List<Int> = emptyList(),
    val studios: List<String> = emptyList(),
)

/**
 * Multi-facet query specification combining genres, tags, years, ratings, studios, people,
 * resolution/HDR flags, and sort criteria.
 */
data class MultiFacetFilterQuery(
    val parentId: String? = null,
    val includeItemTypes: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val officialRatings: List<String> = emptyList(),
    val years: List<Int> = emptyList(),
    val studios: List<String> = emptyList(),
    val personIds: List<String> = emptyList(),
    val filters: List<String> = emptyList(),
    val minCommunityRating: Double? = null,
    val is4k: Boolean? = null,
    val isHd: Boolean? = null,
    val sortBy: MediaSortBy = MediaSortBy.SORT_NAME,
    val sortOrder: MediaSortOrder = MediaSortOrder.ASCENDING,
    val startIndex: Int = 0,
    val limit: Int = 60,
    val recursive: Boolean = true,
    val fields: List<String> = BrowseQueryOptions.DEFAULT_FIELDS,
) {
    fun toQueryMap(): Map<String, String?> = buildMap {
        put("ParentId", parentId)
        put("StartIndex", startIndex.toString())
        put("Limit", limit.toString())
        put("Recursive", recursive.toString())
        put("SortBy", sortBy.wireValue)
        put("SortOrder", sortOrder.wireValue)
        if (includeItemTypes.isNotEmpty()) put("IncludeItemTypes", includeItemTypes.joinToString(","))
        if (genres.isNotEmpty()) put("Genres", genres.joinToString("|"))
        if (tags.isNotEmpty()) put("Tags", tags.joinToString("|"))
        if (officialRatings.isNotEmpty()) put("OfficialRatings", officialRatings.joinToString("|"))
        if (years.isNotEmpty()) put("Years", years.joinToString(","))
        if (studios.isNotEmpty()) put("Studios", studios.joinToString("|"))
        if (personIds.isNotEmpty()) put("PersonIds", personIds.joinToString(","))
        if (filters.isNotEmpty()) put("Filters", filters.joinToString(","))
        minCommunityRating?.let { put("MinCommunityRating", it.toString()) }
        is4k?.let { put("Is4K", it.toString()) }
        isHd?.let { put("IsHD", it.toString()) }
        if (fields.isNotEmpty()) put("Fields", fields.joinToString(","))
    }
}

/**
 * Person detail (`/Persons/{id}`) and multi-facet `/Items/Filters` client.
 */
class PersonAndFiltersApi(
    private val transport: MediaServerHttpTransport,
) {
    private val serverId get() = transport.config.id
    private val serverKind get() = transport.config.kind

    /**
     * Fetches a person's biography and metadata via `/Persons/{personIdOrName}`,
     * falling back to `/Users/{userId}/Items/{personIdOrName}` if the server only exposes items by ID.
     */
    suspend fun getPersonDetail(personIdOrName: String): PersonDetail {
        val encoded = encodeQueryParam(personIdOrName.trim())
        val json = try {
            transport.getJsonObject("/Persons/$encoded", mapOf("userId" to transport.userId))
        } catch (ex: CinemaHttpException) {
            if (ex.statusCode == 400 || ex.statusCode == 404) {
                transport.getJsonObject("/Users/${transport.userId}/Items/$encoded")
            } else {
                throw ex
            }
        }
        return parsePersonDetail(json)
    }

    /**
     * Lists movies, series, or episodes featuring [personId].
     */
    suspend fun getPersonFilmography(
        personId: String,
        includeItemTypes: List<String> = listOf("Movie", "Series", "Episode"),
        limit: Int = 100,
    ): List<MediaItem> = queryItemsByFacets(
        MultiFacetFilterQuery(
            personIds = listOf(personId),
            includeItemTypes = includeItemTypes,
            sortBy = MediaSortBy.PREMIERE_DATE,
            sortOrder = MediaSortOrder.DESCENDING,
            limit = limit,
        ),
    ).items

    /**
     * Retrieves available filter facets from `/Items/Filters`.
     */
    suspend fun getFilters(
        parentId: String? = null,
        includeItemTypes: List<String> = emptyList(),
        mediaTypes: List<String> = emptyList(),
        recursive: Boolean = true,
    ): LibraryFilters {
        val query = buildMap<String, String?> {
            put("UserId", transport.userId)
            put("ParentId", parentId)
            put("Recursive", recursive.toString())
            if (includeItemTypes.isNotEmpty()) put("IncludeItemTypes", includeItemTypes.joinToString(","))
            if (mediaTypes.isNotEmpty()) put("MediaTypes", mediaTypes.joinToString(","))
        }
        val json = transport.getJsonObject("/Items/Filters", query)
        return LibraryFilters(
            genres = parseNamedOrStringArray(json.optJSONArray("Genres")),
            officialRatings = parseNamedOrStringArray(json.optJSONArray("OfficialRatings")),
            tags = parseNamedOrStringArray(json.optJSONArray("Tags")),
            years = json.optJSONArray("Years").toIntList().distinct(),
            studios = parseNamedOrStringArray(json.optJSONArray("Studios")),
        )
    }

    /**
     * Executes a multi-facet item query against `/Users/{userId}/Items`.
     */
    suspend fun queryItemsByFacets(query: MultiFacetFilterQuery): PagedResult<MediaItem> {
        val json = transport.getJsonObject("/Users/${transport.userId}/Items", query.toQueryMap())
        val items = json.optJSONArray("Items").toObjectList().mapNotNull {
            MediaItemParser.parseItem(it, serverId, serverKind, transport.currentBaseUrl)
        }
        return PagedResult(
            items = items,
            totalRecordCount = json.optIntOrNull("TotalRecordCount") ?: items.size,
            startIndex = query.startIndex,
        )
    }

    private fun parsePersonDetail(obj: JSONObject): PersonDetail {
        val id = obj.optNonBlankString("Id") ?: obj.optNonBlankString("Name") ?: ""
        val imageTags = obj.optJSONObject("ImageTags")
        val primaryTag = imageTags?.optNonBlankString("Primary") ?: obj.optNonBlankString("PrimaryImageTag")
        val backdropTag = obj.optJSONArray("BackdropImageTags").toStringList().firstOrNull()
        val userData = obj.optJSONObject("UserData")
        return PersonDetail(
            id = id,
            serverId = serverId,
            name = obj.optNonBlankString("Name") ?: id,
            overview = obj.optNonBlankString("Overview"),
            birthDateIso = obj.optNonBlankString("PremiereDate"),
            deathDateIso = obj.optNonBlankString("EndDate"),
            productionLocations = obj.optJSONArray("ProductionLocations").toStringList(),
            externalIds = MediaItemParser.parseExternalIds(obj.optJSONObject("ProviderIds")),
            primaryImageUrl = primaryTag?.let {
                MediaItemParser.buildImageUrl(transport.currentBaseUrl, id, "Primary", 600, it)
            },
            backdropImageUrl = backdropTag?.let {
                MediaItemParser.buildImageUrl(transport.currentBaseUrl, id, "Backdrop", 1280, it)
            },
            isFavorite = userData?.optBoolOrNull("IsFavorite") ?: false,
            tags = obj.optJSONArray("Tags").toStringList(),
        )
    }

    private fun parseNamedOrStringArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                if (array.isNull(i)) continue
                when (val elem = array.opt(i)) {
                    is JSONObject -> elem.optNonBlankString("Name")?.let(::add)
                    else -> elem?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
        }.distinct()
    }
}
