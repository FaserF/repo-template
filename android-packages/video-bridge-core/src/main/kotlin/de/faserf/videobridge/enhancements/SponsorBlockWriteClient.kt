// SPDX-License-Identifier: MIT
package de.faserf.videobridge.enhancements

import de.faserf.network.FaserfHttpPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Valid SponsorBlock segment categories.
 */
enum class SponsorBlockCategory(
    val apiValue: String,
    val allowedActions: Set<SponsorBlockActionType>,
) {
    SPONSOR("sponsor", setOf(SponsorBlockActionType.SKIP, SponsorBlockActionType.MUTE, SponsorBlockActionType.FULL)),
    SELF_PROMO("selfpromo", setOf(SponsorBlockActionType.SKIP, SponsorBlockActionType.MUTE, SponsorBlockActionType.FULL)),
    INTERACTION("interaction", setOf(SponsorBlockActionType.SKIP, SponsorBlockActionType.MUTE)),
    INTRO("intro", setOf(SponsorBlockActionType.SKIP, SponsorBlockActionType.MUTE)),
    OUTRO("outro", setOf(SponsorBlockActionType.SKIP)),
    PREVIEW("preview", setOf(SponsorBlockActionType.SKIP)),
    MUSIC_OFFTOPIC("music_offtopic", setOf(SponsorBlockActionType.SKIP)),
    FILLER("filler", setOf(SponsorBlockActionType.SKIP)),
    POI_HIGHLIGHT("poi_highlight", setOf(SponsorBlockActionType.POI)),
    EXCLUSIVE_ACCESS("exclusive_access", setOf(SponsorBlockActionType.FULL)),
    CHAPTER("chapter", setOf(SponsorBlockActionType.CHAPTER));

    companion object {
        private val byApiValue = entries.associateBy { it.apiValue }
        fun fromApiValue(value: String): SponsorBlockCategory? =
            byApiValue[value.trim().lowercase(Locale.US)]
    }
}

/**
 * Valid SponsorBlock segment action types.
 */
enum class SponsorBlockActionType(val apiValue: String) {
    SKIP("skip"),
    MUTE("mute"),
    FULL("full"),
    POI("poi"),
    CHAPTER("chapter"),
}

/**
 * Vote types supported by `/api/voteOnSponsorTime`.
 */
enum class SponsorBlockVoteType(val apiCode: Int) {
    DOWNVOTE(0),
    UPVOTE(1),
    UNDO(20),
}

data class SponsorBlockSegmentSubmission(
    val startTimeSec: Double,
    val endTimeSec: Double,
    val category: SponsorBlockCategory,
    val actionType: SponsorBlockActionType = SponsorBlockActionType.SKIP,
    val description: String = "",
)

data class SponsorBlockHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String? = null,
)

data class SponsorBlockHttpResponse(
    val statusCode: Int,
    val body: String,
)

sealed interface SponsorBlockWriteResult {
    data class Success(val statusCode: Int, val responseBody: String) : SponsorBlockWriteResult
    data class Rejected(val statusCode: Int, val reason: String) : SponsorBlockWriteResult
    data class ValidationError(val message: String) : SponsorBlockWriteResult
    data class NetworkError(val message: String) : SponsorBlockWriteResult
}

/**
 * Injectable HTTP transport for deterministic unit testing and custom HTTP stacks.
 */
fun interface SponsorBlockHttpTransport {
    fun execute(request: SponsorBlockHttpRequest): SponsorBlockHttpResponse
}

class DefaultSponsorBlockHttpTransport(
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 10_000,
) : SponsorBlockHttpTransport {
    private val httpClient = FaserfHttpPool.client(
        connectTimeoutMs = connectTimeoutMs.toLong(),
        readTimeoutMs = readTimeoutMs.toLong(),
    )

    override fun execute(request: SponsorBlockHttpRequest): SponsorBlockHttpResponse {
        val contentType = request.headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
            ?: "application/json; charset=utf-8"
        val reqBody = request.body?.toRequestBody(contentType.toMediaType())
        val req = Request.Builder().url(request.url).apply {
            for ((k, v) in request.headers) header(k, v)
            when (request.method.uppercase()) {
                "GET" -> get()
                "HEAD" -> head()
                else -> method(request.method.uppercase(), reqBody ?: ByteArray(0).toRequestBody(null))
            }
        }.build()
        return httpClient.newCall(req).execute().use { resp ->
            SponsorBlockHttpResponse(statusCode = resp.code, body = resp.body?.string().orEmpty())
        }
    }
}

/**
 * Clean-room SponsorBlock write client supporting segment voting (`POST /api/voteOnSponsorTime`),
 * new segment submission (`POST /api/skipSegments`), local user ID hashing, and category validation.
 */
class SponsorBlockWriteClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val userAgent: String = "VideoBridgeCore/1.0",
    private val transport: SponsorBlockHttpTransport = DefaultSponsorBlockHttpTransport(),
) {
    private val normalizedBase = baseUrl.trim().trimEnd('/')

    /**
     * Submits an upvote, downvote, or undo vote for an existing segment UUID.
     */
    fun voteOnSegment(
        segmentUuid: String,
        localUserId: String,
        voteType: SponsorBlockVoteType,
    ): SponsorBlockWriteResult {
        val cleanUuid = segmentUuid.trim()
        if (cleanUuid.length < 8) {
            return SponsorBlockWriteResult.ValidationError("Invalid segment UUID")
        }
        val cleanUserId = localUserId.trim()
        if (cleanUserId.length < MIN_USER_ID_LENGTH) {
            return SponsorBlockWriteResult.ValidationError("User ID must be at least $MIN_USER_ID_LENGTH characters")
        }
        val query = buildString {
            append("UUID=").append(urlEncode(cleanUuid))
            append("&userID=").append(urlEncode(cleanUserId))
            append("&type=").append(voteType.apiCode)
        }
        val req = SponsorBlockHttpRequest(
            method = "POST",
            url = "$normalizedBase/api/voteOnSponsorTime?$query",
            headers = mapOf(
                "User-Agent" to userAgent,
                "Accept" to "application/json",
            ),
            body = "",
        )
        return dispatch(req)
    }

    /**
     * Submits a category correction vote on an existing segment UUID.
     */
    fun voteCategoryOnSegment(
        segmentUuid: String,
        localUserId: String,
        newCategory: SponsorBlockCategory,
    ): SponsorBlockWriteResult {
        val cleanUuid = segmentUuid.trim()
        if (cleanUuid.length < 8) {
            return SponsorBlockWriteResult.ValidationError("Invalid segment UUID")
        }
        val cleanUserId = localUserId.trim()
        if (cleanUserId.length < MIN_USER_ID_LENGTH) {
            return SponsorBlockWriteResult.ValidationError("User ID must be at least $MIN_USER_ID_LENGTH characters")
        }
        val query = buildString {
            append("UUID=").append(urlEncode(cleanUuid))
            append("&userID=").append(urlEncode(cleanUserId))
            append("&category=").append(urlEncode(newCategory.apiValue))
        }
        val req = SponsorBlockHttpRequest(
            method = "POST",
            url = "$normalizedBase/api/voteOnSponsorTime?$query",
            headers = mapOf(
                "User-Agent" to userAgent,
                "Accept" to "application/json",
            ),
            body = "",
        )
        return dispatch(req)
    }

    /**
     * Validates and submits one or more segments via `POST /api/skipSegments`.
     */
    fun submitSegments(
        videoId: String,
        localUserId: String,
        segments: List<SponsorBlockSegmentSubmission>,
        videoDurationSec: Double? = null,
    ): SponsorBlockWriteResult {
        val validationError = validateSubmission(videoId, localUserId, segments, videoDurationSec)
        if (validationError != null) {
            return SponsorBlockWriteResult.ValidationError(validationError)
        }
        val cleanVideoId = videoId.trim()
        val cleanUserId = localUserId.trim()
        val payload = buildSubmitJson(cleanVideoId, cleanUserId, segments, videoDurationSec)
        val req = SponsorBlockHttpRequest(
            method = "POST",
            url = "$normalizedBase/api/skipSegments",
            headers = mapOf(
                "User-Agent" to userAgent,
                "Content-Type" to "application/json; charset=UTF-8",
                "Accept" to "application/json",
            ),
            body = payload,
        )
        return dispatch(req)
    }

    fun validateSubmission(
        videoId: String,
        localUserId: String,
        segments: List<SponsorBlockSegmentSubmission>,
        videoDurationSec: Double? = null,
    ): String? {
        if (!YOUTUBE_VIDEO_ID_REGEX.matches(videoId.trim())) {
            return "Invalid YouTube video ID: '$videoId'"
        }
        if (localUserId.trim().length < MIN_USER_ID_LENGTH) {
            return "User ID must be at least $MIN_USER_ID_LENGTH characters"
        }
        if (segments.isEmpty()) {
            return "At least one segment is required"
        }
        for ((index, seg) in segments.withIndex()) {
            if (seg.actionType !in seg.category.allowedActions) {
                return "Segment #$index: action '${seg.actionType.apiValue}' is not allowed for category '${seg.category.apiValue}'"
            }
            if (seg.startTimeSec.isNaN() || seg.endTimeSec.isNaN() || seg.startTimeSec < 0.0 || seg.endTimeSec < 0.0) {
                return "Segment #$index: timestamps must be non-negative finite numbers"
            }
            when (seg.actionType) {
                SponsorBlockActionType.POI -> {
                    if (seg.startTimeSec != seg.endTimeSec) {
                        return "Segment #$index: POI highlight requires startTimeSec == endTimeSec"
                    }
                }
                SponsorBlockActionType.FULL -> {
                    if (seg.startTimeSec != 0.0 || seg.endTimeSec != 0.0) {
                        return "Segment #$index: full-video label requires startTimeSec == 0.0 and endTimeSec == 0.0"
                    }
                }
                SponsorBlockActionType.CHAPTER -> {
                    if (seg.endTimeSec <= seg.startTimeSec) {
                        return "Segment #$index: endTimeSec must be greater than startTimeSec"
                    }
                    if (seg.description.trim().isEmpty()) {
                        return "Segment #$index: chapter submissions require a non-empty description"
                    }
                }
                SponsorBlockActionType.SKIP, SponsorBlockActionType.MUTE -> {
                    if (seg.endTimeSec <= seg.startTimeSec) {
                        return "Segment #$index: endTimeSec must be greater than startTimeSec"
                    }
                }
            }
            if (videoDurationSec != null && videoDurationSec > 0.0 && seg.endTimeSec > videoDurationSec + 1.0) {
                return "Segment #$index: endTimeSec (${seg.endTimeSec}) exceeds videoDurationSec ($videoDurationSec)"
            }
        }
        return null
    }

    private fun dispatch(request: SponsorBlockHttpRequest): SponsorBlockWriteResult = try {
        val resp = transport.execute(request)
        if (resp.statusCode in 200..299) {
            SponsorBlockWriteResult.Success(resp.statusCode, resp.body)
        } else {
            val detail = resp.body.trim().ifEmpty { "HTTP ${resp.statusCode}" }
            SponsorBlockWriteResult.Rejected(resp.statusCode, detail)
        }
    } catch (e: IOException) {
        SponsorBlockWriteResult.NetworkError(e.message ?: "Network I/O failure")
    }

    private fun buildSubmitJson(
        videoId: String,
        userId: String,
        segments: List<SponsorBlockSegmentSubmission>,
        videoDurationSec: Double?,
    ): String {
        val segmentsJson = segments.joinToString(",") { seg ->
            val startStr = String.format(Locale.US, "%.3f", seg.startTimeSec)
            val endStr = String.format(Locale.US, "%.3f", seg.endTimeSec)
            buildString {
                append("""{"segment":[""").append(startStr).append(",").append(endStr).append("],")
                append(""""category":"${seg.category.apiValue}",""")
                append(""""actionType":"${seg.actionType.apiValue}"""")
                if (seg.description.isNotBlank()) {
                    append(""","description":"${escapeJson(seg.description.trim())}"""")
                }
                append("}")
            }
        }
        return buildString {
            append("""{"videoID":"${escapeJson(videoId)}",""")
            append(""""userID":"${escapeJson(userId)}",""")
            append(""""userAgent":"${escapeJson(userAgent)}",""")
            if (videoDurationSec != null && videoDurationSec > 0.0) {
                append(""""videoDuration":${String.format(Locale.US, "%.3f", videoDurationSec)},""")
            }
            append(""""segments":[""").append(segmentsJson).append("]}")
        }
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun escapeJson(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://sponsor.ajay.app"
        const val MIN_USER_ID_LENGTH = 16
        private val YOUTUBE_VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val RANDOM = SecureRandom()
        private const val HEX_CHARS = "0123456789abcdef"

        /**
         * Computes the public SponsorBlock hashed user ID using iterative SHA-256
         * (default 5000 rounds per SponsorBlock privacy specification).
         */
        fun hashUserId(rawUserId: String, iterations: Int = 5000): String {
            require(rawUserId.isNotBlank()) { "rawUserId must not be blank" }
            require(iterations >= 1) { "iterations must be >= 1" }
            val digest = MessageDigest.getInstance("SHA-256")
            var current = rawUserId.trim()
            repeat(iterations) {
                val hashBytes = digest.digest(current.toByteArray(StandardCharsets.UTF_8))
                current = bytesToHex(hashBytes)
            }
            return current
        }

        /**
         * Computes the SHA-256 hash prefix for privacy-preserving video ID lookups.
         */
        fun hashVideoIdPrefix(videoId: String, prefixLength: Int = 4): String {
            require(prefixLength in 4..64) { "prefixLength must be in 4..64" }
            val digest = MessageDigest.getInstance("SHA-256")
            val hex = bytesToHex(digest.digest(videoId.trim().toByteArray(StandardCharsets.UTF_8)))
            return hex.substring(0, prefixLength)
        }

        /**
         * Generates a cryptographically random 36-character hex local user ID.
         */
        fun generateLocalUserId(length: Int = 36): String {
            require(length >= MIN_USER_ID_LENGTH) { "length must be >= $MIN_USER_ID_LENGTH" }
            val bytes = ByteArray(length)
            RANDOM.nextBytes(bytes)
            return buildString(length) {
                for (b in bytes) {
                    append(HEX_CHARS[(b.toInt() and 0x0F)])
                }
            }
        }

        private fun bytesToHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                append(HEX_CHARS[v ushr 4])
                append(HEX_CHARS[v and 0x0F])
            }
        }
    }
}
