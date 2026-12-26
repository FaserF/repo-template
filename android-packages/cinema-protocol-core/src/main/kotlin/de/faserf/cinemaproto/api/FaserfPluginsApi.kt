// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.encodeQueryParam
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optLongOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import de.faserf.cinemaproto.common.toStringList
import de.faserf.cinemaproto.requests.EmbyJellyfinDuplicateScore
import de.faserf.cinemaproto.requests.EmbyJellyfinScorer
import de.faserf.cinemaproto.requests.SeerrMediaType
import org.json.JSONArray
import org.json.JSONObject

// --- youtube-jellyfin (/api/youtubePlugin/*) ---

data class YoutubePluginStatus(
    val enabled: Boolean,
    val version: String?,
    val activeJobs: Int,
    val subscriptionCount: Int,
    val libraryPath: String?,
)

data class YoutubeSubscription(
    val id: String,
    val channelId: String?,
    val name: String,
    val url: String,
    val autoDownload: Boolean,
    val maxVideos: Int?,
    val quality: String?,
    val lastCheckedIso: String?,
)

data class YoutubeDownloadJob(
    val jobId: String,
    val url: String,
    val title: String?,
    val status: String,
    val progressPercent: Double,
    val error: String?,
)

// --- jellyfin-streamhub (/AiSearch/* & /StreamHub/*) ---

data class AiSearchHealth(
    val healthy: Boolean,
    val provider: String?,
    val model: String?,
    val indexedItems: Int,
    val latencyMs: Long?,
    val message: String?,
)

data class AiRecommendationItem(
    val itemId: String?,
    val tmdbId: Int?,
    val title: String,
    val mediaType: String,
    val year: Int?,
    val score: Double,
    val reason: String?,
    val inLibrary: Boolean,
)

data class AiInterviewTurn(
    val sessionId: String,
    val question: String?,
    val options: List<String>,
    val isComplete: Boolean,
    val recommendations: List<AiRecommendationItem>,
)

data class AiMatchItem(
    val itemId: String,
    val title: String,
    val similarityScore: Double,
    val matchedTags: List<String>,
    val overview: String?,
)

data class AiExplanation(
    val itemId: String,
    val summary: String,
    val highlights: List<String>,
    val confidence: Double,
)

data class SuggestarrFeedItem(
    val id: String,
    val tmdbId: Int?,
    val title: String,
    val mediaType: String,
    val sourceTitle: String?,
    val score: Double,
    val status: String?,
)

data class StreamHubStatus(
    val healthy: Boolean,
    val version: String?,
    val liveTvChannelCount: Int,
    val activeStreams: Int,
    val aiSearchEnabled: Boolean,
    val suggestarrEnabled: Boolean,
)

// --- emby-jellyfin scoring & status ---

data class EmbyJellyfinBridgeStatus(
    val healthy: Boolean,
    val version: String?,
    val pairedServers: Int,
    val syncedItems: Int,
    val lastSyncIso: String?,
)

data class EmbyJellyfinScoreResult(
    val tmdbId: Int?,
    val tvdbId: Int?,
    val imdbId: String?,
    val score: Double,
    val existingCopies: Int,
    val bestQualityLabel: String?,
    val matchedServerIds: List<String>,
    val recommendDuplicateBlock: Boolean,
    val reason: String?,
)

/**
 * Typed REST client for FaserF server plugins:
 * - `youtube-jellyfin` (`/api/youtubePlugin/` endpoints)
 * - `jellyfin-streamhub` (`/AiSearch/` and `/StreamHub/` endpoints)
 * - `emby-jellyfin` scoring & bridge status (`/EmbyJellyfin/` endpoints)
 */
class FaserfPluginsApi(
    private val transport: MediaServerHttpTransport,
) {
    // --- youtube-jellyfin ---

    suspend fun getYoutubePluginStatus(): YoutubePluginStatus {
        val json = transport.getJsonObject("/api/youtubePlugin/status")
        return YoutubePluginStatus(
            enabled = json.optBoolOrNull("enabled") ?: json.optBoolOrNull("Enabled") ?: true,
            version = json.optNonBlankString("version") ?: json.optNonBlankString("Version"),
            activeJobs = json.optIntOrNull("activeJobs") ?: json.optIntOrNull("ActiveJobs") ?: 0,
            subscriptionCount = json.optIntOrNull("subscriptionCount") ?: json.optIntOrNull("SubscriptionCount") ?: 0,
            libraryPath = json.optNonBlankString("libraryPath") ?: json.optNonBlankString("LibraryPath"),
        )
    }

    suspend fun listYoutubeSubscriptions(): List<YoutubeSubscription> {
        val raw = transport.getString("/api/youtubePlugin/subscriptions")
        val arr = extractArray(raw, "subscriptions", "channels", "Items")
        return arr.toObjectList().mapNotNull(::parseYoutubeSubscription)
    }

    suspend fun addYoutubeSubscription(
        url: String,
        quality: String = "1080p",
        maxVideos: Int? = null,
        autoDownload: Boolean = true,
    ): YoutubeSubscription {
        val body = JSONObject().apply {
            put("url", url)
            put("quality", quality)
            put("autoDownload", autoDownload)
            maxVideos?.let { put("maxVideos", it) }
        }
        val resp = JSONObject(transport.postJson("/api/youtubePlugin/subscriptions", body))
        return parseYoutubeSubscription(resp)
            ?: throw IllegalStateException("Failed to parse created youtube-jellyfin subscription")
    }

    suspend fun removeYoutubeSubscription(subscriptionId: String) {
        transport.delete("/api/youtubePlugin/subscriptions/${encodeQueryParam(subscriptionId)}")
    }

    suspend fun queueYoutubeDownload(
        url: String,
        quality: String = "1080p",
        audioOnly: Boolean = false,
    ): YoutubeDownloadJob {
        val body = JSONObject().apply {
            put("url", url)
            put("quality", quality)
            put("audioOnly", audioOnly)
        }
        val resp = JSONObject(transport.postJson("/api/youtubePlugin/download", body))
        return parseYoutubeJob(resp)
            ?: throw IllegalStateException("Failed to parse youtube-jellyfin download job")
    }

    suspend fun listYoutubeJobs(): List<YoutubeDownloadJob> {
        val raw = transport.getString("/api/youtubePlugin/jobs")
        return extractArray(raw, "jobs", "Items").toObjectList().mapNotNull(::parseYoutubeJob)
    }

    // --- jellyfin-streamhub ---

    suspend fun getAiSearchHealth(): AiSearchHealth {
        val json = transport.getJsonObject("/AiSearch/Health")
        return AiSearchHealth(
            healthy = json.optBoolOrNull("healthy") ?: json.optBoolOrNull("Healthy") ?: false,
            provider = json.optNonBlankString("provider") ?: json.optNonBlankString("Provider"),
            model = json.optNonBlankString("model") ?: json.optNonBlankString("Model"),
            indexedItems = json.optIntOrNull("indexedItems") ?: json.optIntOrNull("IndexedItems") ?: 0,
            latencyMs = json.optLongOrNull("latencyMs") ?: json.optLongOrNull("LatencyMs"),
            message = json.optNonBlankString("message") ?: json.optNonBlankString("Message"),
        )
    }

    suspend fun getAiRecommendations(
        query: String,
        limit: Int = 12,
        includeUnowned: Boolean = false,
    ): List<AiRecommendationItem> {
        val body = JSONObject().apply {
            put("query", query)
            put("userId", transport.userId)
            put("limit", limit)
            put("includeUnowned", includeUnowned)
        }
        val raw = transport.postJson("/AiSearch/Recommend", body)
        return extractArray(raw, "recommendations", "items", "Items").toObjectList().mapNotNull(::parseAiRecommendation)
    }

    suspend fun submitAiInterview(
        sessionId: String? = null,
        answer: String? = null,
        mood: String? = null,
    ): AiInterviewTurn {
        val body = JSONObject().apply {
            put("userId", transport.userId)
            sessionId?.let { put("sessionId", it) }
            answer?.let { put("answer", it) }
            mood?.let { put("mood", it) }
        }
        val json = JSONObject(transport.postJson("/AiSearch/Interview", body))
        val recs = (json.optJSONArray("recommendations") ?: json.optJSONArray("Recommendations"))
            .toObjectList()
            .mapNotNull(::parseAiRecommendation)
        return AiInterviewTurn(
            sessionId = json.optNonBlankString("sessionId") ?: json.optNonBlankString("SessionId") ?: sessionId.orEmpty(),
            question = json.optNonBlankString("question") ?: json.optNonBlankString("Question"),
            options = (json.optJSONArray("options") ?: json.optJSONArray("Options")).toStringList(),
            isComplete = json.optBoolOrNull("isComplete") ?: json.optBoolOrNull("IsComplete") ?: recs.isNotEmpty(),
            recommendations = recs,
        )
    }

    suspend fun getAiMatches(itemId: String, limit: Int = 10): List<AiMatchItem> {
        val raw = transport.getString(
            "/AiSearch/Matches",
            mapOf("itemId" to itemId, "userId" to transport.userId, "limit" to limit.toString()),
        )
        return extractArray(raw, "matches", "items", "Items").toObjectList().mapNotNull { obj ->
            val id = obj.optNonBlankString("itemId") ?: obj.optNonBlankString("Id") ?: return@mapNotNull null
            AiMatchItem(
                itemId = id,
                title = obj.optNonBlankString("title") ?: obj.optNonBlankString("Name") ?: id,
                similarityScore = obj.optDoubleOrNull("similarityScore") ?: obj.optDoubleOrNull("score") ?: 0.0,
                matchedTags = (obj.optJSONArray("matchedTags") ?: obj.optJSONArray("tags")).toStringList(),
                overview = obj.optNonBlankString("overview") ?: obj.optNonBlankString("Overview"),
            )
        }
    }

    suspend fun explainAiRecommendation(itemId: String, query: String? = null): AiExplanation {
        val body = JSONObject().apply {
            put("itemId", itemId)
            put("userId", transport.userId)
            query?.let { put("query", it) }
        }
        val json = JSONObject(transport.postJson("/AiSearch/Explain", body))
        return AiExplanation(
            itemId = json.optNonBlankString("itemId") ?: itemId,
            summary = json.optNonBlankString("summary") ?: json.optNonBlankString("explanation") ?: "",
            highlights = (json.optJSONArray("highlights") ?: json.optJSONArray("reasons")).toStringList(),
            confidence = json.optDoubleOrNull("confidence") ?: 0.0,
        )
    }

    suspend fun getSuggestarrFeed(limit: Int = 25): List<SuggestarrFeedItem> {
        val raw = transport.getString(
            "/AiSearch/Suggestarr/Feed",
            mapOf("userId" to transport.userId, "limit" to limit.toString()),
        )
        return extractArray(raw, "items", "feed", "Items").toObjectList().mapNotNull { obj ->
            val id = obj.optNonBlankString("id") ?: obj.optIntOrNull("tmdbId")?.toString() ?: return@mapNotNull null
            SuggestarrFeedItem(
                id = id,
                tmdbId = obj.optIntOrNull("tmdbId"),
                title = obj.optNonBlankString("title") ?: obj.optNonBlankString("name") ?: id,
                mediaType = obj.optNonBlankString("mediaType") ?: "movie",
                sourceTitle = obj.optNonBlankString("sourceTitle"),
                score = obj.optDoubleOrNull("score") ?: 0.0,
                status = obj.optNonBlankString("status"),
            )
        }
    }

    suspend fun getStreamHubStatus(): StreamHubStatus {
        val json = transport.getJsonObject("/StreamHub/Status")
        return StreamHubStatus(
            healthy = json.optBoolOrNull("healthy") ?: json.optBoolOrNull("Healthy") ?: false,
            version = json.optNonBlankString("version") ?: json.optNonBlankString("Version"),
            liveTvChannelCount = json.optIntOrNull("liveTvChannelCount") ?: json.optIntOrNull("LiveTvChannelCount") ?: 0,
            activeStreams = json.optIntOrNull("activeStreams") ?: json.optIntOrNull("ActiveStreams") ?: 0,
            aiSearchEnabled = json.optBoolOrNull("aiSearchEnabled") ?: json.optBoolOrNull("AiSearchEnabled") ?: false,
            suggestarrEnabled = json.optBoolOrNull("suggestarrEnabled") ?: json.optBoolOrNull("SuggestarrEnabled") ?: false,
        )
    }

    fun buildStreamHubLiveTvPlaylistUrl(): String =
        transport.buildUrl("/StreamHub/LiveTv/playlist.m3u", mapOf("api_key" to transport.config.token))

    suspend fun fetchStreamHubLiveTvPlaylist(): String =
        transport.getString("/StreamHub/LiveTv/playlist.m3u")

    suspend fun getStreamHubCacheStatus(): JSONObject =
        transport.getJsonObject("/StreamHub/Cache/Status")

    suspend fun getStreamHubPlaybackEvents(sinceSeq: Long = 0L): List<StreamHubPlaybackEvent> {
        val raw = transport.getString("/StreamHub/Playback/Events", mapOf("since" to sinceSeq.toString()))
        return extractArray(raw, "events", "Events").toObjectList().mapNotNull { obj ->
            val seq = obj.optLongOrNull("seq") ?: obj.optLongOrNull("Seq") ?: return@mapNotNull null
            StreamHubPlaybackEvent(
                seq = seq,
                eventType = obj.optNonBlankString("eventType") ?: obj.optNonBlankString("EventType") ?: "",
                cacheKey = obj.optNonBlankString("cacheKey") ?: obj.optNonBlankString("CacheKey") ?: "",
                provider = obj.optNonBlankString("provider") ?: obj.optNonBlankString("Provider"),
                episodeId = obj.optNonBlankString("episodeId") ?: obj.optNonBlankString("EpisodeId"),
                sizeBytes = obj.optLongOrNull("sizeBytes") ?: obj.optLongOrNull("SizeBytes") ?: 0L,
                timestampUtc = obj.optNonBlankString("timestampUtc") ?: obj.optNonBlankString("TimestampUtc"),
            )
        }
    }

    suspend fun resolveStreamHubUrl(tmdbId: Int, mediaType: String, title: String = ""): String? {
        val params = buildMap {
            put("tmdbId", tmdbId.toString())
            put("type", mediaType)
            if (title.isNotBlank()) put("title", title)
        }
        val json = JSONObject(transport.getString("/StreamHub/resolve", params))
        return (json.optNonBlankString("streamUrl") ?: json.optNonBlankString("url"))
            ?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    // --- emby-jellyfin scoring & status ---

    suspend fun getEmbyJellyfinStatus(): EmbyJellyfinBridgeStatus {
        val json = transport.getJsonObject("/api/embyPlugin/status")
        return EmbyJellyfinBridgeStatus(
            healthy = json.optBoolOrNull("healthy") ?: json.optBoolOrNull("Healthy") ?: true,
            version = json.optNonBlankString("version") ?: json.optNonBlankString("Version"),
            pairedServers = json.optIntOrNull("pairedServers") ?: json.optIntOrNull("PairedServers") ?: json.optIntOrNull("serverCount") ?: 0,
            syncedItems = json.optIntOrNull("syncedItems") ?: json.optIntOrNull("SyncedItems") ?: 0,
            lastSyncIso = json.optNonBlankString("lastSync") ?: json.optNonBlankString("LastSync"),
        )
    }

    suspend fun scoreEmbyJellyfinCandidate(
        mediaType: String,
        tmdbId: Int? = null,
        tvdbId: Int? = null,
        imdbId: String? = null,
        prefer4k: Boolean = false,
    ): EmbyJellyfinScoreResult {
        val body = JSONObject().apply {
            put("mediaType", mediaType)
            tmdbId?.let { put("tmdbId", it) }
            tvdbId?.let { put("tvdbId", it) }
            imdbId?.let { put("imdbId", it) }
            put("prefer4k", prefer4k)
        }
        val json = JSONObject(transport.postJson("/EmbyJellyfin/Score", body))
        return EmbyJellyfinScoreResult(
            tmdbId = json.optIntOrNull("tmdbId") ?: tmdbId,
            tvdbId = json.optIntOrNull("tvdbId") ?: tvdbId,
            imdbId = json.optNonBlankString("imdbId") ?: imdbId,
            score = json.optDoubleOrNull("score") ?: 0.0,
            existingCopies = json.optIntOrNull("existingCopies") ?: 0,
            bestQualityLabel = json.optNonBlankString("bestQualityLabel"),
            matchedServerIds = json.optJSONArray("matchedServerIds").toStringList(),
            recommendDuplicateBlock = json.optBoolOrNull("recommendDuplicateBlock") ?: false,
            reason = json.optNonBlankString("reason"),
        )
    }

    // --- jellyfin-plugin-issue-reporter ---

    suspend fun getIssueReporterStatus(): JSONObject =
        transport.getJsonObject("/IssueReporter/Status")

    suspend fun reportIssue(itemId: String, category: String, message: String, source: String = "smarthome-launcher"): JSONObject {
        val body = JSONObject().apply {
            put("itemId", itemId)
            put("category", category)
            put("message", message)
            put("source", source)
        }
        return JSONObject(transport.postJson("/IssueReporter/Report", body))
    }

    suspend fun getPluginUpdateStatus(routePrefix: String): JSONObject {
        val clean = routePrefix.trim().trim('/')
        return transport.getJsonObject("/$clean/UpdateStatus")
    }

    /**
     * Adapts `emby-jellyfin` scoring directly into a [EmbyJellyfinScorer] for `SeerrDuplicateGuard`.
     */
    fun asSeerrDuplicateScorer(): EmbyJellyfinScorer = EmbyJellyfinScorer { mediaType, tmdbId, tvdbId, imdbId, is4k ->
        val scored = scoreEmbyJellyfinCandidate(
            mediaType = mediaType.wireName,
            tmdbId = tmdbId,
            tvdbId = tvdbId,
            imdbId = imdbId,
            prefer4k = is4k,
        )
        EmbyJellyfinDuplicateScore(
            mediaId = scored.tmdbId ?: tmdbId,
            mediaType = mediaType.takeIf { it != SeerrMediaType.UNKNOWN } ?: SeerrMediaType.MOVIE,
            score = scored.score,
            existingCopies = scored.existingCopies,
            bestQualityLabel = scored.bestQualityLabel,
            matchedServerIds = scored.matchedServerIds,
            reason = scored.reason,
        )
    }

    private fun extractArray(raw: String, vararg wrapperKeys: String): JSONArray {
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) return JSONArray(trimmed)
        if (!trimmed.startsWith("{")) return JSONArray()
        val obj = JSONObject(trimmed)
        for (key in wrapperKeys) {
            obj.optJSONArray(key)?.let { return it }
        }
        return JSONArray()
    }

    private fun parseYoutubeSubscription(obj: JSONObject): YoutubeSubscription? {
        val id = obj.optNonBlankString("id") ?: obj.optNonBlankString("Id") ?: return null
        val url = obj.optNonBlankString("url") ?: obj.optNonBlankString("Url") ?: ""
        return YoutubeSubscription(
            id = id,
            channelId = obj.optNonBlankString("channelId") ?: obj.optNonBlankString("ChannelId"),
            name = obj.optNonBlankString("name") ?: obj.optNonBlankString("Name") ?: id,
            url = url,
            autoDownload = obj.optBoolOrNull("autoDownload") ?: obj.optBoolOrNull("AutoDownload") ?: true,
            maxVideos = obj.optIntOrNull("maxVideos") ?: obj.optIntOrNull("MaxVideos"),
            quality = obj.optNonBlankString("quality") ?: obj.optNonBlankString("Quality"),
            lastCheckedIso = obj.optNonBlankString("lastChecked") ?: obj.optNonBlankString("LastChecked"),
        )
    }

    private fun parseYoutubeJob(obj: JSONObject): YoutubeDownloadJob? {
        val id = obj.optNonBlankString("jobId") ?: obj.optNonBlankString("id") ?: return null
        return YoutubeDownloadJob(
            jobId = id,
            url = obj.optNonBlankString("url") ?: "",
            title = obj.optNonBlankString("title"),
            status = obj.optNonBlankString("status") ?: "queued",
            progressPercent = obj.optDoubleOrNull("progressPercent") ?: obj.optDoubleOrNull("progress") ?: 0.0,
            error = obj.optNonBlankString("error"),
        )
    }

    private fun parseAiRecommendation(obj: JSONObject): AiRecommendationItem? {
        val title = obj.optNonBlankString("title") ?: obj.optNonBlankString("Name") ?: return null
        return AiRecommendationItem(
            itemId = obj.optNonBlankString("itemId") ?: obj.optNonBlankString("Id"),
            tmdbId = obj.optIntOrNull("tmdbId") ?: obj.optIntOrNull("TmdbId"),
            title = title,
            mediaType = obj.optNonBlankString("mediaType") ?: obj.optNonBlankString("Type") ?: "Movie",
            year = obj.optIntOrNull("year") ?: obj.optIntOrNull("ProductionYear"),
            score = obj.optDoubleOrNull("score") ?: obj.optDoubleOrNull("Score") ?: 0.0,
            reason = obj.optNonBlankString("reason") ?: obj.optNonBlankString("Reason"),
            inLibrary = obj.optBoolOrNull("inLibrary") ?: (obj.optNonBlankString("itemId") != null),
        )
    }
}
