// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.requests

import de.faserf.network.FaserfHttpPool

import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.PagedResult
import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.encodeQueryParam
import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Seerr issue category codes (`/api/v1/issue`).
 */
enum class SeerrIssueType(val code: Int, val label: String) {
    VIDEO(1, "Video"),
    AUDIO(2, "Audio"),
    SUBTITLE(3, "Subtitle"),
    OTHER(4, "Other"),
    ;

    companion object {
        fun fromCode(code: Int?): SeerrIssueType =
            entries.firstOrNull { it.code == code } ?: OTHER
    }
}

/**
 * Seerr issue lifecycle state.
 */
enum class SeerrIssueStatus(val code: Int, val wireAction: String, val label: String) {
    OPEN(1, "open", "Open"),
    RESOLVED(2, "resolved", "Resolved"),
    ;

    companion object {
        fun fromCode(code: Int?): SeerrIssueStatus =
            entries.firstOrNull { it.code == code } ?: OPEN
    }
}

data class SeerrIssueComment(
    val id: Int,
    val message: String,
    val userId: Int?,
    val userName: String?,
    val createdAt: String?,
)

data class SeerrIssue(
    val id: Int,
    val issueType: SeerrIssueType,
    val status: SeerrIssueStatus,
    val mediaId: Int?,
    val tmdbId: Int?,
    val mediaType: SeerrMediaType,
    val problemSeason: Int,
    val problemEpisode: Int,
    val createdByName: String?,
    val createdAt: String?,
    val comments: List<SeerrIssueComment>,
)

data class SeerrUser(
    val id: Int,
    val email: String?,
    val username: String?,
    val displayName: String,
    val permissions: Int,
    val userType: Int,
    val requestCount: Int,
    val movieQuotaLimit: Int?,
    val tvQuotaLimit: Int?,
)

data class SeerrUserQuotaUpdate(
    val movieQuotaLimit: Int? = null,
    val movieQuotaDays: Int? = null,
    val tvQuotaLimit: Int? = null,
    val tvQuotaDays: Int? = null,
    val permissions: Int? = null,
)

/**
 * Scoring result compatible with `emby-jellyfin` duplicate/quality assessment.
 */
data class EmbyJellyfinDuplicateScore(
    val mediaId: Int,
    val mediaType: SeerrMediaType,
    val score: Double,
    val existingCopies: Int,
    val bestQualityLabel: String? = null,
    val matchedServerIds: List<String> = emptyList(),
    val reason: String? = null,
)

enum class DuplicateGuardDecision {
    ALLOW,
    WARN_DUPLICATE,
    BLOCK_DUPLICATE,
}

data class DuplicateGuardEvaluation(
    val decision: DuplicateGuardDecision,
    val score: Double,
    val existingCopies: Int,
    val matchedServerIds: List<String>,
    val bestQualityLabel: String?,
    val message: String,
)

/**
 * Hook interface for plugging `emby-jellyfin` scoring into [SeerrDuplicateGuard].
 */
fun interface EmbyJellyfinScorer {
    suspend fun scoreCandidate(
        mediaType: SeerrMediaType,
        tmdbId: Int,
        tvdbId: Int?,
        imdbId: String?,
        is4k: Boolean,
    ): EmbyJellyfinDuplicateScore?
}

/**
 * Pre-request duplicate guard compatible with `emby-jellyfin` scoring and local multi-server libraries.
 */
class SeerrDuplicateGuard(
    val warnThreshold: Double = 60.0,
    val blockThreshold: Double = 85.0,
    private val scorer: EmbyJellyfinScorer? = null,
) {
    suspend fun evaluate(
        payload: SeerrRequestPayload,
        libraryItems: List<MediaItem> = emptyList(),
        tvdbId: Int? = null,
        imdbId: String? = null,
    ): DuplicateGuardEvaluation {
        val remoteScore = scorer?.scoreCandidate(
            mediaType = payload.mediaType,
            tmdbId = payload.mediaId,
            tvdbId = tvdbId,
            imdbId = imdbId,
            is4k = payload.is4k,
        )
        val localMatches = libraryItems.filter { item ->
            item.externalIds.tmdbId == payload.mediaId.toString() ||
                (tvdbId != null && item.externalIds.tvdbId == tvdbId.toString()) ||
                (!imdbId.isNullOrBlank() && item.externalIds.imdbId.equals(imdbId, ignoreCase = true))
        }
        val localHas4k = localMatches.any { it.badges.resolutionLabel == "4K" }
        val localScore = when {
            localMatches.isEmpty() -> 0.0
            payload.is4k && !localHas4k -> 45.0
            localMatches.size >= 2 -> 95.0
            else -> 90.0
        }

        val combinedScore = maxOf(remoteScore?.score ?: 0.0, localScore)
        val servers = ((remoteScore?.matchedServerIds.orEmpty()) + localMatches.map { it.serverId }).distinct()
        val copies = maxOf(remoteScore?.existingCopies ?: 0, localMatches.size)
        val bestQuality = remoteScore?.bestQualityLabel
            ?: localMatches.firstOrNull { it.badges.resolutionLabel != null }?.badges?.resolutionLabel

        val decision = when {
            combinedScore >= blockThreshold -> DuplicateGuardDecision.BLOCK_DUPLICATE
            combinedScore >= warnThreshold -> DuplicateGuardDecision.WARN_DUPLICATE
            else -> DuplicateGuardDecision.ALLOW
        }
        val msg = remoteScore?.reason ?: when (decision) {
            DuplicateGuardDecision.BLOCK_DUPLICATE ->
                "Blocked duplicate request: $copies copy/copies already available (${bestQuality ?: "standard"})."
            DuplicateGuardDecision.WARN_DUPLICATE ->
                "Potential duplicate detected ($copies copy/copies, score=${combinedScore.toInt()})."
            DuplicateGuardDecision.ALLOW ->
                "No blocking duplicate found."
        }
        return DuplicateGuardEvaluation(
            decision = decision,
            score = combinedScore,
            existingCopies = copies,
            matchedServerIds = servers,
            bestQualityLabel = bestQuality,
            message = msg,
        )
    }
}

/**
 * Clean-room Seerr administrative client for issue triage, user management,
 * and `emby-jellyfin`-compatible duplicate request guarding.
 */
class SeerrAdminAndIssuesClient(
    baseUrl: String,
    private val apiKey: String? = null,
    private val sessionCookie: String? = null,
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
    val duplicateGuard: SeerrDuplicateGuard? = null,
) {
    private val cleanBase = normalizeBaseUrl(baseUrl)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun listIssues(filter: String = "open", take: Int = 20, skip: Int = 0): PagedResult<SeerrIssue> {
        val json = getJsonObject("/api/v1/issue?filter=${encodeQueryParam(filter)}&take=$take&skip=$skip")
        val items = json.optJSONArray("results").toObjectList().mapNotNull(::parseIssue)
        val total = json.optJSONObject("pageInfo")?.optIntOrNull("results") ?: items.size
        return PagedResult(items = items, totalRecordCount = total, startIndex = skip)
    }

    suspend fun getIssue(issueId: Int): SeerrIssue =
        parseIssue(getJsonObject("/api/v1/issue/$issueId"))
            ?: throw IllegalStateException("Failed to parse Seerr issue $issueId")

    suspend fun createIssue(
        mediaId: Int,
        issueType: SeerrIssueType,
        message: String,
        problemSeason: Int = 0,
        problemEpisode: Int = 0,
    ): SeerrIssue {
        val body = JSONObject().apply {
            put("mediaId", mediaId)
            put("issueType", issueType.code)
            put("message", message)
            put("problemSeason", problemSeason)
            put("problemEpisode", problemEpisode)
        }
        return parseIssue(postJsonObject("/api/v1/issue", body))
            ?: throw IllegalStateException("Failed to parse created Seerr issue")
    }

    suspend fun addIssueComment(issueId: Int, message: String): SeerrIssue {
        val body = JSONObject().put("message", message)
        return parseIssue(postJsonObject("/api/v1/issue/$issueId/comment", body))
            ?: throw IllegalStateException("Failed to parse updated Seerr issue $issueId")
    }

    suspend fun updateIssueStatus(issueId: Int, status: SeerrIssueStatus): SeerrIssue =
        parseIssue(postJsonObject("/api/v1/issue/$issueId/${status.wireAction}", JSONObject()))
            ?: throw IllegalStateException("Failed to parse Seerr issue $issueId after status update")

    suspend fun deleteIssue(issueId: Int) = withContext(Dispatchers.IO) {
        val req = requestBuilder("/api/v1/issue/$issueId").delete().build()
        executeForBody(req)
        Unit
    }

    suspend fun listUsers(take: Int = 50, skip: Int = 0): PagedResult<SeerrUser> {
        val json = getJsonObject("/api/v1/user?take=$take&skip=$skip")
        val users = json.optJSONArray("results").toObjectList().mapNotNull(::parseUser)
        val total = json.optJSONObject("pageInfo")?.optIntOrNull("results") ?: users.size
        return PagedResult(items = users, totalRecordCount = total, startIndex = skip)
    }

    suspend fun getUser(userId: Int): SeerrUser =
        parseUser(getJsonObject("/api/v1/user/$userId"))
            ?: throw IllegalStateException("Failed to parse Seerr user $userId")

    suspend fun updateUserQuotas(userId: Int, update: SeerrUserQuotaUpdate): SeerrUser {
        val body = JSONObject().apply {
            update.movieQuotaLimit?.let { put("movieQuotaLimit", it) }
            update.movieQuotaDays?.let { put("movieQuotaDays", it) }
            update.tvQuotaLimit?.let { put("tvQuotaLimit", it) }
            update.tvQuotaDays?.let { put("tvQuotaDays", it) }
            update.permissions?.let { put("permissions", it) }
        }
        return parseUser(postJsonObject("/api/v1/user/$userId/settings/main", body))
            ?: throw IllegalStateException("Failed to parse Seerr user $userId quota update")
    }

    suspend fun updateUserPermissions(userId: Int, permissions: Int): SeerrUser {
        val body = JSONObject().put("permissions", permissions)
        return parseUser(putJsonObject("/api/v1/user/$userId", body))
            ?: throw IllegalStateException("Failed to parse Seerr user $userId permissions update")
    }

    suspend fun deleteUser(userId: Int) = withContext(Dispatchers.IO) {
        val req = requestBuilder("/api/v1/user/$userId").delete().build()
        executeForBody(req)
        Unit
    }

    suspend fun evaluateDuplicate(
        payload: SeerrRequestPayload,
        libraryItems: List<MediaItem> = emptyList(),
        tvdbId: Int? = null,
        imdbId: String? = null,
    ): DuplicateGuardEvaluation {
        val guard = duplicateGuard ?: SeerrDuplicateGuard()
        return guard.evaluate(payload, libraryItems, tvdbId, imdbId)
    }

    private suspend fun getJsonObject(path: String): JSONObject = withContext(Dispatchers.IO) {
        JSONObject(executeForBody(requestBuilder(path).get().build()))
    }

    private suspend fun postJsonObject(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val req = requestBuilder(path)
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        JSONObject(executeForBody(req))
    }

    private suspend fun putJsonObject(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val req = requestBuilder(path)
            .put(body.toString().toRequestBody(jsonMediaType))
            .build()
        JSONObject(executeForBody(req))
    }

    private fun requestBuilder(path: String): Request.Builder {
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val builder = Request.Builder().url("$cleanBase$cleanPath")
        if (!apiKey.isNullOrBlank()) builder.header("X-Api-Key", apiKey)
        if (!sessionCookie.isNullOrBlank()) builder.header("Cookie", sessionCookie)
        return builder
    }

    private fun executeForBody(request: Request): String {
        httpClient.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CinemaHttpException(statusCode = resp.code, url = request.url.toString(), responseBody = text)
            }
            return text
        }
    }

    private fun parseIssue(obj: JSONObject): SeerrIssue? {
        val id = obj.optIntOrNull("id") ?: return null
        val media = obj.optJSONObject("media")
        val createdBy = obj.optJSONObject("createdBy")
        val comments = obj.optJSONArray("comments").toObjectList().mapNotNull { c ->
            val cid = c.optIntOrNull("id") ?: return@mapNotNull null
            val u = c.optJSONObject("user")
            SeerrIssueComment(
                id = cid,
                message = c.optNonBlankString("message").orEmpty(),
                userId = u?.optIntOrNull("id"),
                userName = u?.optNonBlankString("displayName") ?: u?.optNonBlankString("username"),
                createdAt = c.optNonBlankString("createdAt"),
            )
        }
        return SeerrIssue(
            id = id,
            issueType = SeerrIssueType.fromCode(obj.optIntOrNull("issueType")),
            status = SeerrIssueStatus.fromCode(obj.optIntOrNull("status")),
            mediaId = media?.optIntOrNull("id") ?: obj.optIntOrNull("mediaId"),
            tmdbId = media?.optIntOrNull("tmdbId"),
            mediaType = SeerrMediaType.fromWire(media?.optNonBlankString("mediaType")),
            problemSeason = obj.optIntOrNull("problemSeason") ?: 0,
            problemEpisode = obj.optIntOrNull("problemEpisode") ?: 0,
            createdByName = createdBy?.optNonBlankString("displayName") ?: createdBy?.optNonBlankString("username"),
            createdAt = obj.optNonBlankString("createdAt"),
            comments = comments,
        )
    }

    private fun parseUser(obj: JSONObject): SeerrUser? {
        val id = obj.optIntOrNull("id") ?: return null
        val display = obj.optNonBlankString("displayName")
            ?: obj.optNonBlankString("username")
            ?: obj.optNonBlankString("email")
            ?: "User $id"
        return SeerrUser(
            id = id,
            email = obj.optNonBlankString("email"),
            username = obj.optNonBlankString("username"),
            displayName = display,
            permissions = obj.optIntOrNull("permissions") ?: 0,
            userType = obj.optIntOrNull("userType") ?: 1,
            requestCount = obj.optIntOrNull("requestCount") ?: 0,
            movieQuotaLimit = obj.optIntOrNull("movieQuotaLimit"),
            tvQuotaLimit = obj.optIntOrNull("tvQuotaLimit"),
        )
    }
}
