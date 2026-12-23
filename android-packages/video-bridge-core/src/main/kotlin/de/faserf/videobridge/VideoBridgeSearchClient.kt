package de.faserf.videobridge

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.BaseColumns
import android.util.Log
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Raw column snapshot representing one suggestion row from a VideoContentProvider cursor.
 * Decoupled from Android [Cursor] so parsing rules can be unit-tested cleanly on the JVM.
 */
data class SearchCursorRow(
    val id: String? = null,
    val title: String? = null,
    val description: String? = null,
    val cardImage: String? = null,
    val videoWidth: Int? = null,
    val videoHeight: Int? = null,
    val isLive: Boolean = false,
    val productionYear: Int? = null,
    val durationMillis: Long? = null,
    val intentDataId: String? = null,
    val intentData: String? = null,
)

/**
 * Queries signed-in on-device YouTube search exposed via Tier 1 SmartTube's exported
 * VideoContentProvider off the main thread with a timeout guard.
 */
object VideoBridgeSearchClient {
    private const val TAG = "VideoBridgeSearchClient"

    private val TITLE_COLUMNS = listOf("suggest_text_1", "title")
    private val DESC_COLUMNS = listOf("suggest_text_2", "description")
    private val IMAGE_COLUMNS = listOf("suggest_result_card_image", "card_image")
    private val WIDTH_COLUMNS = listOf("video_width", "suggest_video_width")
    private val HEIGHT_COLUMNS = listOf("video_height", "suggest_video_height")
    private val LIVE_COLUMNS = listOf("is_live", "suggest_is_live")
    private val YEAR_COLUMNS = listOf("production_year", "suggest_production_year")
    private val DURATION_COLUMNS = listOf("duration", "suggest_duration")
    private val DATA_ID_COLUMNS = listOf("suggest_intent_data_id")
    private val DATA_COLUMNS = listOf("suggest_intent_data")

    fun buildSearchUriString(authority: String, query: String): String {
        val cleanAuthority = authority.trim().removePrefix("content://").trim('/')
        val encoded = URLEncoder.encode(query.trim(), Charsets.UTF_8.name()).replace("+", "%20")
        return "content://$cleanAuthority/search/search_suggest_query/$encoded"
    }

    fun mapRowToSearchResult(
        row: SearchCursorRow,
        sourcePackage: String,
    ): VideoSearchResult? {
        val title = row.title?.trim().orEmpty()
        if (title.isEmpty()) return null
        val rawTarget = row.intentDataId?.trim().takeUnless { it.isNullOrEmpty() }
            ?: row.intentData?.trim().takeUnless { it.isNullOrEmpty() }
            ?: row.id?.trim().takeUnless { it.isNullOrEmpty() }
            ?: return null
        val videoId = VideoBridgeResolver.extractYouTubeVideoId(rawTarget)
        val playbackUrl = when {
            videoId != null -> "https://www.youtube.com/watch?v=$videoId"
            rawTarget.startsWith("http://") || rawTarget.startsWith("https://") -> rawTarget
            else -> rawTarget
        }
        val stableId = row.id?.trim().takeUnless { it.isNullOrEmpty() } ?: videoId ?: rawTarget
        return VideoSearchResult(
            id = stableId,
            videoId = videoId,
            title = title,
            description = row.description?.trim()?.ifEmpty { null },
            thumbnailUrl = row.cardImage?.trim()?.ifEmpty { null },
            width = row.videoWidth?.takeIf { it > 0 },
            height = row.videoHeight?.takeIf { it > 0 },
            isLive = row.isLive,
            productionYear = row.productionYear?.takeIf { it > 1900 },
            durationMillis = row.durationMillis?.takeIf { it > 0L },
            sourcePackage = sourcePackage,
            playbackUrl = playbackUrl,
        )
    }

    fun mapCursorToResults(
        cursor: Cursor,
        sourcePackage: String,
        maxResults: Int = 25,
    ): List<VideoSearchResult> {
        val results = mutableListOf<VideoSearchResult>()
        val idIdx = cursor.getColumnIndex(BaseColumns._ID)
        val titleIdx = findFirstColumnIndex(cursor, TITLE_COLUMNS)
        val descIdx = findFirstColumnIndex(cursor, DESC_COLUMNS)
        val imgIdx = findFirstColumnIndex(cursor, IMAGE_COLUMNS)
        val widthIdx = findFirstColumnIndex(cursor, WIDTH_COLUMNS)
        val heightIdx = findFirstColumnIndex(cursor, HEIGHT_COLUMNS)
        val liveIdx = findFirstColumnIndex(cursor, LIVE_COLUMNS)
        val yearIdx = findFirstColumnIndex(cursor, YEAR_COLUMNS)
        val durationIdx = findFirstColumnIndex(cursor, DURATION_COLUMNS)
        val dataIdIdx = findFirstColumnIndex(cursor, DATA_ID_COLUMNS)
        val dataIdx = findFirstColumnIndex(cursor, DATA_COLUMNS)

        while (cursor.moveToNext() && results.size < maxResults.coerceAtLeast(1)) {
            val row = SearchCursorRow(
                id = readString(cursor, idIdx),
                title = readString(cursor, titleIdx),
                description = readString(cursor, descIdx),
                cardImage = readString(cursor, imgIdx),
                videoWidth = readInt(cursor, widthIdx),
                videoHeight = readInt(cursor, heightIdx),
                isLive = readBoolean(cursor, liveIdx),
                productionYear = readInt(cursor, yearIdx),
                durationMillis = readLong(cursor, durationIdx),
                intentDataId = readString(cursor, dataIdIdx),
                intentData = readString(cursor, dataIdx),
            )
            mapRowToSearchResult(row, sourcePackage)?.let(results::add)
        }
        return results
    }

    suspend fun search(
        context: Context,
        backend: InstalledVideoBackend,
        query: String,
        timeoutMs: Long = 5_000L,
        maxResults: Int = 25,
    ): List<VideoSearchResult> {
        val trimmedQuery = query.trim()
        val authority = backend.searchAuthority?.trim()
        if (trimmedQuery.isEmpty() || authority.isNullOrEmpty()) return emptyList()

        return withTimeoutOrNull(timeoutMs.coerceAtLeast(250L)) {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(buildSearchUriString(authority, trimmedQuery))
                val cursor: Cursor? = try {
                    context.contentResolver.query(uri, null, null, null, null)
                } catch (e: SecurityException) {
                    Log.w(TAG, "Search provider access denied for $authority", e)
                    null
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Invalid search provider URI $uri", e)
                    null
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Search provider query failed for $authority", e)
                    null
                }
                cursor?.use { mapCursorToResults(it, backend.packageName, maxResults) }.orEmpty()
            }
        }.orEmpty()
    }

    private fun findFirstColumnIndex(cursor: Cursor, candidates: List<String>): Int {
        for (name in candidates) {
            val idx = cursor.getColumnIndex(name)
            if (idx >= 0) return idx
        }
        return -1
    }

    private fun readString(cursor: Cursor, index: Int): String? {
        if (index < 0 || cursor.isNull(index)) return null
        return cursor.getString(index)
    }

    private fun readInt(cursor: Cursor, index: Int): Int? {
        if (index < 0 || cursor.isNull(index)) return null
        return try {
            cursor.getInt(index)
        } catch (e: NumberFormatException) {
            cursor.getString(index)?.trim()?.toIntOrNull()
        } catch (e: RuntimeException) {
            Log.d(TAG, "Failed reading int column at $index", e)
            null
        }
    }

    private fun readLong(cursor: Cursor, index: Int): Long? {
        if (index < 0 || cursor.isNull(index)) return null
        return try {
            cursor.getLong(index)
        } catch (e: NumberFormatException) {
            cursor.getString(index)?.trim()?.toLongOrNull()
        } catch (e: RuntimeException) {
            Log.d(TAG, "Failed reading long column at $index", e)
            null
        }
    }

    private fun readBoolean(cursor: Cursor, index: Int): Boolean {
        if (index < 0 || cursor.isNull(index)) return false
        val str = try {
            cursor.getString(index)?.trim()?.lowercase()
        } catch (e: RuntimeException) {
            Log.d(TAG, "Failed reading boolean column at $index", e)
            return false
        }
        return str == "1" || str == "true" || str == "yes"
    }
}
