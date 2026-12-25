// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toJsonArray
import de.faserf.cinemaproto.common.toObjectList
import de.faserf.cinemaproto.common.toStringList
import de.faserf.cinemaproto.common.toStringMap
import de.faserf.cinemaproto.common.toStringMapJson
import de.faserf.cinemaproto.vault.MediaServerKind
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * Editable media item DTO for `POST /Items/{id}`.
 *
 * Strips read-only `Trickplay` payloads before submission and mirrors
 * Emby-specific `GenreItems` / `TagItems` arrays alongside `Genres` / `Tags`.
 */
data class EditableItemDto(
    val id: String,
    val name: String,
    val originalTitle: String? = null,
    val forcedSortName: String? = null,
    val overview: String? = null,
    val taglines: List<String> = emptyList(),
    val productionYear: Int? = null,
    val premiereDate: String? = null,
    val officialRating: String? = null,
    val communityRating: Double? = null,
    val criticRating: Double? = null,
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val studios: List<String> = emptyList(),
    val providerIds: Map<String, String> = emptyMap(),
    val lockData: Boolean = false,
    val lockedFields: List<String> = emptyList(),
    val rawBaseJson: String? = null,
) {
    /**
     * Serializes this DTO into a Jellyfin/Emby `POST /Items/{id}` update payload.
     *
     * Always strips `Trickplay`/`trickplay` keys to prevent Jellyfin 10.10+ deserialization errors,
     * and mirrors `GenreItems`/`TagItems` for Emby servers (or when [mirrorEmbyItems] is true).
     */
    fun toUpdatePayload(
        serverKind: MediaServerKind = MediaServerKind.JELLYFIN,
        mirrorEmbyItems: Boolean = serverKind == MediaServerKind.EMBY,
    ): JSONObject {
        val obj = rawBaseJson?.takeIf { it.isNotBlank() }?.let(::JSONObject) ?: JSONObject()

        // Strip read-only Trickplay blocks that cause HTTP 400 on POST /Items/{id}.
        obj.remove("Trickplay")
        obj.remove("trickplay")

        obj.put("Id", id)
        obj.put("Name", name)
        putOrRemove(obj, "OriginalTitle", originalTitle)
        putOrRemove(obj, "ForcedSortName", forcedSortName)
        putOrRemove(obj, "Overview", overview)
        obj.put("Taglines", taglines.toJsonArray())
        if (productionYear != null) obj.put("ProductionYear", productionYear) else obj.remove("ProductionYear")
        putOrRemove(obj, "PremiereDate", premiereDate)
        putOrRemove(obj, "OfficialRating", officialRating)
        if (communityRating != null) obj.put("CommunityRating", communityRating) else obj.remove("CommunityRating")
        if (criticRating != null) obj.put("CriticRating", criticRating) else obj.remove("CriticRating")

        val cleanGenres = genres.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cleanTags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cleanStudios = studios.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        obj.put("Genres", cleanGenres.toJsonArray())
        obj.put("Tags", cleanTags.toJsonArray())
        obj.put("Studios", toNamedObjectArray(cleanStudios))
        obj.put("ProviderIds", providerIds.toStringMapJson())
        obj.put("LockData", lockData)
        obj.put("LockedFields", lockedFields.toJsonArray())

        if (mirrorEmbyItems) {
            obj.put("GenreItems", toNamedObjectArrayPreservingIds(cleanGenres, obj.optJSONArray("GenreItems")))
            obj.put("TagItems", toNamedObjectArrayPreservingIds(cleanTags, obj.optJSONArray("TagItems")))
        }
        return obj
    }

    private fun putOrRemove(obj: JSONObject, key: String, value: String?) {
        if (value != null) obj.put(key, value) else obj.remove(key)
    }

    private fun toNamedObjectArray(names: List<String>): JSONArray = JSONArray().apply {
        for (n in names) put(JSONObject().put("Name", n))
    }

    private fun toNamedObjectArrayPreservingIds(names: List<String>, existing: JSONArray?): JSONArray {
        val existingIds = HashMap<String, String>()
        for (item in existing.toObjectList()) {
            val name = item.optNonBlankString("Name") ?: continue
            val itemId = item.optNonBlankString("Id") ?: continue
            existingIds[name.lowercase()] = itemId
        }
        return JSONArray().apply {
            for (n in names) {
                val entry = JSONObject().put("Name", n)
                existingIds[n.lowercase()]?.let { entry.put("Id", it) }
                put(entry)
            }
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): EditableItemDto {
            val id = obj.optNonBlankString("Id")
                ?: throw IllegalArgumentException("Editable item JSON is missing Id")
            val genres = obj.optJSONArray("Genres").toStringList().ifEmpty {
                obj.optJSONArray("GenreItems").toObjectList().mapNotNull { it.optNonBlankString("Name") }
            }
            val tags = obj.optJSONArray("Tags").toStringList().ifEmpty {
                obj.optJSONArray("TagItems").toObjectList().mapNotNull { it.optNonBlankString("Name") }
            }
            val studios = obj.optJSONArray("Studios").toObjectList().mapNotNull { it.optNonBlankString("Name") }
                .ifEmpty { obj.optJSONArray("Studios").toStringList() }

            // Preserve raw copy with Trickplay already stripped so accidental reuse stays safe.
            val cleanBase = JSONObject(obj.toString()).apply {
                remove("Trickplay")
                remove("trickplay")
            }

            return EditableItemDto(
                id = id,
                name = obj.optNonBlankString("Name") ?: id,
                originalTitle = obj.optNonBlankString("OriginalTitle"),
                forcedSortName = obj.optNonBlankString("ForcedSortName"),
                overview = obj.optNonBlankString("Overview"),
                taglines = obj.optJSONArray("Taglines").toStringList(),
                productionYear = obj.optIntOrNull("ProductionYear"),
                premiereDate = obj.optNonBlankString("PremiereDate"),
                officialRating = obj.optNonBlankString("OfficialRating"),
                communityRating = obj.optDoubleOrNull("CommunityRating"),
                criticRating = obj.optDoubleOrNull("CriticRating"),
                genres = genres,
                tags = tags,
                studios = studios,
                providerIds = obj.optJSONObject("ProviderIds").toStringMap(),
                lockData = obj.optBoolOrNull("LockData") ?: false,
                lockedFields = obj.optJSONArray("LockedFields").toStringList(),
                rawBaseJson = cleanBase.toString(),
            )
        }
    }
}

/**
 * Single remote artwork candidate returned by `/Items/{id}/RemoteImages`.
 */
data class RemoteImageResult(
    val providerName: String,
    val url: String,
    val thumbnailUrl: String?,
    val type: String,
    val width: Int?,
    val height: Int?,
    val language: String?,
    val communityRating: Double?,
    val voteCount: Int?,
)

/**
 * Paginated remote artwork search response from `/Items/{id}/RemoteImages`.
 */
data class RemoteImagesResponse(
    val images: List<RemoteImageResult>,
    val totalRecordCount: Int,
    val providers: List<String>,
)

/**
 * Metadata editor, remote artwork search/download, and base64 artwork upload client
 * for Jellyfin and Emby servers.
 */
class MetadataEditApi(
    private val transport: MediaServerHttpTransport,
) {
    suspend fun getEditableItem(itemId: String): EditableItemDto {
        val json = transport.getJsonObject("/Users/${transport.userId}/Items/$itemId")
        return EditableItemDto.fromJson(json)
    }

    suspend fun updateItemMetadata(
        dto: EditableItemDto,
        mirrorEmbyItems: Boolean = transport.config.kind == MediaServerKind.EMBY,
    ) {
        val payload = dto.toUpdatePayload(
            serverKind = transport.config.kind,
            mirrorEmbyItems = mirrorEmbyItems,
        )
        transport.postJson("/Items/${dto.id}", payload)
    }

    suspend fun searchRemoteImages(
        itemId: String,
        type: String? = null,
        providerName: String? = null,
        includeAllLanguages: Boolean = false,
        startIndex: Int = 0,
        limit: Int = 30,
    ): RemoteImagesResponse {
        val query = buildMap<String, String?> {
            put("type", type)
            put("providerName", providerName)
            put("includeAllLanguages", includeAllLanguages.toString())
            put("startIndex", startIndex.toString())
            put("limit", limit.toString())
        }
        val json = transport.getJsonObject("/Items/$itemId/RemoteImages", query)
        val images = json.optJSONArray("Images").toObjectList().mapNotNull { obj ->
            val url = obj.optNonBlankString("Url") ?: return@mapNotNull null
            RemoteImageResult(
                providerName = obj.optNonBlankString("ProviderName") ?: "Unknown",
                url = url,
                thumbnailUrl = obj.optNonBlankString("ThumbnailUrl"),
                type = obj.optNonBlankString("Type") ?: (type ?: "Primary"),
                width = obj.optIntOrNull("Width"),
                height = obj.optIntOrNull("Height"),
                language = obj.optNonBlankString("Language"),
                communityRating = obj.optDoubleOrNull("CommunityRating"),
                voteCount = obj.optIntOrNull("VoteCount"),
            )
        }
        return RemoteImagesResponse(
            images = images,
            totalRecordCount = json.optIntOrNull("TotalRecordCount") ?: images.size,
            providers = json.optJSONArray("Providers").toStringList(),
        )
    }

    suspend fun downloadRemoteImage(
        itemId: String,
        type: String,
        imageUrl: String,
    ) {
        transport.postJson(
            path = "/Items/$itemId/RemoteImages/Download",
            body = null,
            query = mapOf(
                "type" to type,
                "imageUrl" to imageUrl,
            ),
        )
    }

    /**
     * Base64-encodes [imageBytes] and uploads them to `/Items/{itemId}/Images/{imageType}`
     * using the MediaBrowser base64-in-body upload protocol.
     */
    suspend fun uploadArtworkBytes(
        itemId: String,
        imageType: String,
        imageBytes: ByteArray,
        contentType: String = "image/jpeg",
        index: Int? = null,
    ) {
        require(imageBytes.isNotEmpty()) { "Artwork imageBytes must not be empty" }
        val encoded = Base64.getEncoder().encodeToString(imageBytes)
        uploadArtworkBase64(itemId, imageType, encoded, contentType, index)
    }

    /**
     * Uploads a base64-encoded image string (stripping any optional `data:...;base64,` prefix)
     * to `/Items/{itemId}/Images/{imageType}` (or `/{index}`).
     */
    suspend fun uploadArtworkBase64(
        itemId: String,
        imageType: String,
        base64Payload: String,
        contentType: String = "image/jpeg",
        index: Int? = null,
    ) {
        val cleaned = base64Payload.trim().substringAfter("base64,", base64Payload.trim())
            .replace("\r", "")
            .replace("\n", "")
        require(cleaned.isNotEmpty()) { "Artwork base64Payload must not be blank" }
        // Validate base64 before sending over the wire.
        Base64.getDecoder().decode(cleaned)
        val path = if (index != null) {
            "/Items/$itemId/Images/$imageType/$index"
        } else {
            "/Items/$itemId/Images/$imageType"
        }
        transport.postRaw(
            path = path,
            body = cleaned.toByteArray(Charsets.US_ASCII),
            contentType = contentType,
        )
    }

    suspend fun deleteArtwork(itemId: String, imageType: String, index: Int = 0) {
        transport.delete("/Items/$itemId/Images/$imageType/$index")
    }
}
