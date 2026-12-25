// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.ratings

import de.faserf.network.FaserfHttpPool

import de.faserf.cinemaproto.common.encodeQueryParam
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/**
 * Supported external rating providers.
 */
enum class RatingSource(val wireName: String, val displayName: String, val scale: Double) {
    MDBLIST("mdblist", "MDBList", 100.0),
    IMDB("imdb", "IMDb", 10.0),
    ROTTEN_TOMATOES_CRITIC("tomatoes", "Rotten Tomatoes", 100.0),
    ROTTEN_TOMATOES_AUDIENCE("tomatoesaudience", "RT Audience", 100.0),
    METACRITIC("metacritic", "Metacritic", 100.0),
    LETTERBOXD("letterboxd", "Letterboxd", 5.0),
    TMDB("tmdb", "TMDb", 10.0),
    TRAKT("trakt", "Trakt", 100.0),
    ;

    companion object {
        fun fromWire(value: String?): RatingSource? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Single normalized score entry from an external rating source.
 */
data class MediaRating(
    val source: RatingSource,
    val value: Double,
    val normalizedScore100: Double,
    val votes: Int? = null,
)

/**
 * Aggregated multi-provider rating bundle for a movie or series.
 */
data class AggregatedRatings(
    val ratings: List<MediaRating> = emptyList(),
    val errors: List<String> = emptyList(),
) {
    val compositeScore100: Double?
        get() = if (ratings.isEmpty()) null else ratings.map { it.normalizedScore100 }.average()

    fun bySource(source: RatingSource): MediaRating? =
        ratings.firstOrNull { it.source == source }
}

/**
 * Optional API keys and base URLs for ratings lookup.
 * Missing keys are silently skipped without throwing errors.
 */
data class RatingsConfig(
    val mdbListApiKey: String? = null,
    val tmdbApiKey: String? = null,
    val mdbListBaseUrl: String = "https://api.mdblist.com",
    val tmdbBaseUrl: String = "https://api.themoviedb.org/3",
)

/**
 * Aggregates ratings from MDBList (IMDb, Rotten Tomatoes, Metacritic, Letterboxd, TMDb, Trakt)
 * and optional direct TMDb fallback. Gracefully skips missing keys and network failures.
 */
class RatingsAggregator(
    private val config: RatingsConfig = RatingsConfig(),
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
) {
    suspend fun fetchRatings(
        mediaType: String,
        imdbId: String? = null,
        tmdbId: String? = null,
        tvdbId: String? = null,
    ): AggregatedRatings = withContext(Dispatchers.IO) {
        val collected = LinkedHashMap<RatingSource, MediaRating>()
        val errors = mutableListOf<String>()

        if (!config.mdbListApiKey.isNullOrBlank() && (!imdbId.isNullOrBlank() || !tmdbId.isNullOrBlank() || !tvdbId.isNullOrBlank())) {
            val url = buildMdbListUrl(mediaType, imdbId, tmdbId, tvdbId)
            val body = safeGet(url, "mdblist", errors)
            if (body != null) {
                parseMdbListRatings(body).forEach { collected.putIfAbsent(it.source, it) }
            }
        }

        if (!config.tmdbApiKey.isNullOrBlank() && !tmdbId.isNullOrBlank() && !collected.containsKey(RatingSource.TMDB)) {
            val kind = if (mediaType.equals("tv", ignoreCase = true) || mediaType.equals("series", ignoreCase = true)) "tv" else "movie"
            val url = "${config.tmdbBaseUrl.trimEnd('/')}/$kind/${encodeQueryParam(tmdbId)}?api_key=${encodeQueryParam(config.tmdbApiKey)}"
            val body = safeGet(url, "tmdb", errors)
            if (body != null) {
                parseTmdbRating(body)?.let { collected[it.source] = it }
            }
        }

        AggregatedRatings(ratings = collected.values.toList(), errors = errors)
    }

    private fun buildMdbListUrl(mediaType: String, imdbId: String?, tmdbId: String?, tvdbId: String?): String {
        val base = config.mdbListBaseUrl.trimEnd('/')
        val key = encodeQueryParam(config.mdbListApiKey.orEmpty())
        val isTv = mediaType.equals("tv", ignoreCase = true) || mediaType.equals("series", ignoreCase = true)
        return when {
            !imdbId.isNullOrBlank() -> "$base/?i=${encodeQueryParam(imdbId)}&apikey=$key"
            !tmdbId.isNullOrBlank() -> "$base/?tm=${encodeQueryParam(tmdbId)}&m=${if (isTv) "show" else "movie"}&apikey=$key"
            else -> "$base/?tv=${encodeQueryParam(tvdbId.orEmpty())}&apikey=$key"
        }
    }

    private fun safeGet(url: String, provider: String, errors: MutableList<String>): String? = try {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                errors.add("$provider: HTTP ${resp.code}")
                null
            } else {
                resp.body?.string()
            }
        }
    } catch (ex: IOException) {
        errors.add("$provider: ${ex.message ?: ex::class.simpleName}")
        null
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: RuntimeException) {
        errors.add("$provider: ${ex.message ?: ex::class.simpleName}")
        null
    }

    companion object {
        fun parseMdbListRatings(rawJson: String): List<MediaRating> {
            val obj = try {
                JSONObject(rawJson)
            } catch (_: JSONException) {
                return emptyList()
            }
            val results = mutableListOf<MediaRating>()
            obj.optIntOrNull("score")?.takeIf { it > 0 }?.let { score ->
                results.add(MediaRating(RatingSource.MDBLIST, score.toDouble(), score.toDouble().coerceIn(0.0, 100.0)))
            }
            for (entry in obj.optJSONArray("ratings").toObjectList()) {
                val source = RatingSource.fromWire(entry.optNonBlankString("source")) ?: continue
                val value = entry.optDoubleOrNull("value") ?: continue
                val score100 = entry.optDoubleOrNull("score")?.coerceIn(0.0, 100.0)
                    ?: ((value / source.scale) * 100.0).coerceIn(0.0, 100.0)
                results.add(
                    MediaRating(
                        source = source,
                        value = value,
                        normalizedScore100 = score100,
                        votes = entry.optIntOrNull("votes"),
                    ),
                )
            }
            return results
        }

        fun parseTmdbRating(rawJson: String): MediaRating? {
            val obj = try {
                JSONObject(rawJson)
            } catch (_: JSONException) {
                return null
            }
            val voteAvg = obj.optDoubleOrNull("vote_average") ?: return null
            if (voteAvg <= 0.0) return null
            return MediaRating(
                source = RatingSource.TMDB,
                value = voteAvg,
                normalizedScore100 = (voteAvg * 10.0).coerceIn(0.0, 100.0),
                votes = obj.optIntOrNull("vote_count"),
            )
        }
    }
}
