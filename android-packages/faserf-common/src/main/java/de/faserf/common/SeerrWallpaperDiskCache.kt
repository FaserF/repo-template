// SPDX-License-Identifier: MIT
package de.faserf.common

import android.content.Context
import de.faserf.common.startup.ColdStartSnapshotStore
import de.faserf.recommendation.RecommendationGenreHelpers
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

internal fun parseSeerrResults(arr: JSONArray?, user: String, tmdbBackdropBase: String): List<SeerrWallpaperItem> {
    if (arr == null) return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val mediaType = o.optString("mediaType", o.optString("media_type", "movie"))
            if (mediaType == "person") continue
            val title = o.optString("title")
                .ifBlank { o.optString("name") }
                .ifBlank { o.optString("originalTitle") }
                .trim()
            if (title.isBlank()) continue
            val rawBackdrop = o.optString("backdropPath")
                .ifBlank { o.optString("backdrop_url") }
                .ifBlank { o.optString("posterPath") }
                .ifBlank { o.optString("poster_url") }
            val backdropUrl = when {
                rawBackdrop.startsWith("http") -> rawBackdrop
                rawBackdrop.startsWith("/") -> "$tmdbBackdropBase$rawBackdrop"
                else -> continue
            }
            val date = o.optString("releaseDate").ifBlank { o.optString("firstAirDate") }
            val year = date.take(4).takeIf { it.length == 4 }.orEmpty()
            val vote = o.optDouble("voteAverage", o.optDouble("rating", 0.0))
            val rating = if (vote > 0.0) String.format(Locale.US, "%.1f", vote) else ""
            val gIds = o.optJSONArray("genreIds") ?: JSONArray()
            val genreIntIds = (0 until gIds.length()).map { gIds.optInt(it) }
            val genres = RecommendationGenreHelpers.mapTmdbGenreIds(genreIntIds).take(2)
            val tmdbId = o.optInt("id", 0).takeIf { it > 0 }
            val mediaInfo = o.optJSONObject("mediaInfo")
            val status = mediaInfo?.optInt("status", 0) ?: 0
            val jfMediaId = mediaInfo?.optString("jellyfinMediaId").orEmpty()
                .ifBlank { mediaInfo?.optString("jellyfinMediaId4k").orEmpty() }
                .trim()
            val isOwnedInJellyfin = status == 5 || status == 4 || jfMediaId.isNotBlank()
            add(
                SeerrWallpaperItem(
                    id = if (isOwnedInJellyfin && jfMediaId.isNotBlank()) "jf_$jfMediaId" else "${mediaType}_${tmdbId ?: i}",
                    title = title,
                    year = year,
                    rating = rating,
                    genres = genres,
                    overview = o.optString("overview").trim(),
                    backdropUrl = backdropUrl,
                    recommendedFor = user,
                    mediaType = mediaType,
                    tmdbId = tmdbId,
                    source = if (isOwnedInJellyfin) "jellyfin" else "seerr",
                    jellyfinItemId = jfMediaId,
                ),
            )
        }
    }.take(20)
}

/**
 * Persistent disk snapshot codec and store for [SeerrWallpaperEngine] hero carousel items.
 */
internal object SeerrWallpaperDiskCache {
    private const val SNAPSHOT_KEY = "seerr_hero_v1"
    private const val SCHEMA_VERSION = 1
    private const val MAX_AGE_MS = 24L * 60L * 60L * 1000L

    @Volatile private var attachedStore: ColdStartSnapshotStore<List<SeerrWallpaperItem>>? = null

    fun storeFor(context: Context): ColdStartSnapshotStore<List<SeerrWallpaperItem>> =
        attachedStore ?: synchronized(this) {
            attachedStore ?: ColdStartSnapshotStore(
                context = context.applicationContext,
                key = SNAPSHOT_KEY,
                schemaVersion = SCHEMA_VERSION,
                maxAgeMs = MAX_AGE_MS,
                encode = ::encodeList,
                decode = ::decodeList,
            ).also { attachedStore = it }
        }

    fun storeForDir(dir: File): ColdStartSnapshotStore<List<SeerrWallpaperItem>> =
        ColdStartSnapshotStore(
            dir = dir,
            key = SNAPSHOT_KEY,
            schemaVersion = SCHEMA_VERSION,
            maxAgeMs = MAX_AGE_MS,
            encode = ::encodeList,
            decode = ::decodeList,
        )

    fun attached(): ColdStartSnapshotStore<List<SeerrWallpaperItem>>? = attachedStore

    fun encodeList(items: List<SeerrWallpaperItem>): String {
        val arr = JSONArray()
        items.forEach { item ->
            val genres = JSONArray().apply { item.genres.forEach(::put) }
            val obj = JSONObject()
                .put("id", item.id)
                .put("title", item.title)
                .put("year", item.year)
                .put("rating", item.rating)
                .put("genres", genres)
                .put("overview", item.overview)
                .put("backdropUrl", item.backdropUrl)
                .put("recommendedFor", item.recommendedFor)
                .put("mediaType", item.mediaType)
                .put("reason", item.reason)
                .put("source", item.source)
                .put("libraryName", item.libraryName)
                .put("jellyfinItemId", item.jellyfinItemId)
                .put("logoUrl", item.logoUrl)
                .put("trailerUrl", item.trailerUrl)
                .put("previewStreamUrl", item.previewStreamUrl)
            if (item.tmdbId != null) obj.put("tmdbId", item.tmdbId)
            arr.put(obj)
        }
        return arr.toString()
    }

    fun decodeList(raw: String): List<SeerrWallpaperItem>? = runCatching {
        if (raw.isBlank()) return@runCatching emptyList()
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("backdropUrl").trim()
                val title = o.optString("title").trim()
                if (url.isBlank() || title.isBlank()) continue
                val gArr = o.optJSONArray("genres")
                val genres = if (gArr == null) emptyList() else (0 until gArr.length()).mapNotNull { idx ->
                    gArr.optString(idx).takeIf { it.isNotBlank() }
                }
                add(
                    SeerrWallpaperItem(
                        id = o.optString("id"),
                        title = title,
                        year = o.optString("year"),
                        rating = o.optString("rating"),
                        genres = genres,
                        overview = o.optString("overview"),
                        backdropUrl = url,
                        recommendedFor = o.optString("recommendedFor", "You"),
                        mediaType = o.optString("mediaType", "movie"),
                        tmdbId = if (o.has("tmdbId") && !o.isNull("tmdbId")) o.optInt("tmdbId") else null,
                        reason = o.optString("reason"),
                        source = o.optString("source", "seerr"),
                        libraryName = o.optString("libraryName"),
                        jellyfinItemId = o.optString("jellyfinItemId"),
                        logoUrl = o.optString("logoUrl"),
                        trailerUrl = o.optString("trailerUrl"),
                        previewStreamUrl = o.optString("previewStreamUrl"),
                    ),
                )
            }
        }
    }.getOrNull()
}
