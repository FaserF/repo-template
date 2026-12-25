// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toJsonArray
import de.faserf.cinemaproto.common.toObjectList
import de.faserf.cinemaproto.common.toStringList
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * Recording timer lifecycle status reported by Jellyfin/Emby Live TV DVR.
 */
enum class DvrTimerStatus(val wireName: String) {
    NEW("New"),
    IN_PROGRESS("InProgress"),
    COMPLETED("Completed"),
    CANCELLED("Cancelled"),
    CONFLICTED_OK("ConflictedOk"),
    CONFLICTED_NOT_OK("ConflictedNotOk"),
    ERROR("Error"),
    ;

    val isActiveOrScheduled: Boolean
        get() = this == NEW || this == IN_PROGRESS || this == CONFLICTED_OK

    companion object {
        fun fromWire(value: String?): DvrTimerStatus =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: NEW
    }
}

/**
 * Retention policy for recorded DVR items.
 */
enum class DvrKeepUntil(val wireName: String) {
    UNTIL_DELETED("UntilDeleted"),
    UNTIL_SPACE_NEEDED("UntilSpaceNeeded"),
    UNTIL_WATCHED("UntilWatched"),
    UNTIL_DATE("UntilDate"),
    ;

    companion object {
        fun fromWire(value: String?): DvrKeepUntil =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: UNTIL_DELETED
    }
}

/**
 * Single Live TV DVR recording timer (`/LiveTv/Timers`).
 */
data class DvrTimer(
    val id: String = "",
    val name: String,
    val channelId: String,
    val channelName: String? = null,
    val programId: String? = null,
    val seriesTimerId: String? = null,
    val overview: String? = null,
    val startDateIso: String,
    val endDateIso: String,
    val status: DvrTimerStatus = DvrTimerStatus.NEW,
    val prePaddingSeconds: Int = 0,
    val postPaddingSeconds: Int = 0,
    val isPrePaddingRequired: Boolean = false,
    val isPostPaddingRequired: Boolean = false,
    val keepUntil: DvrKeepUntil = DvrKeepUntil.UNTIL_DELETED,
    val priority: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (id.isNotBlank()) put("Id", id)
        put("Name", name)
        put("ChannelId", channelId)
        channelName?.let { put("ChannelName", it) }
        programId?.let { put("ProgramId", it) }
        seriesTimerId?.let { put("SeriesTimerId", it) }
        overview?.let { put("Overview", it) }
        put("StartDate", startDateIso)
        put("EndDate", endDateIso)
        put("Status", status.wireName)
        put("PrePaddingSeconds", prePaddingSeconds)
        put("PostPaddingSeconds", postPaddingSeconds)
        put("IsPrePaddingRequired", isPrePaddingRequired)
        put("IsPostPaddingRequired", isPostPaddingRequired)
        put("KeepUntil", keepUntil.wireName)
        put("Priority", priority)
    }
}

/**
 * Default timer template returned by `/LiveTv/Timers/Defaults`.
 */
data class DvrTimerDefaults(
    val programId: String?,
    val channelId: String?,
    val name: String?,
    val startDateIso: String?,
    val endDateIso: String?,
    val prePaddingSeconds: Int,
    val postPaddingSeconds: Int,
    val isPrePaddingRequired: Boolean,
    val isPostPaddingRequired: Boolean,
    val keepUntil: DvrKeepUntil,
    val priority: Int,
    val recordAnyTime: Boolean,
    val recordAnyChannel: Boolean,
    val recordNewOnly: Boolean,
    val days: List<String>,
) {
    fun toTimer(
        fallbackName: String = name ?: "Recording",
        fallbackChannelId: String = channelId.orEmpty(),
        fallbackStartIso: String = startDateIso.orEmpty(),
        fallbackEndIso: String = endDateIso.orEmpty(),
    ): DvrTimer = DvrTimer(
        name = fallbackName,
        channelId = fallbackChannelId,
        programId = programId,
        startDateIso = fallbackStartIso,
        endDateIso = fallbackEndIso,
        prePaddingSeconds = prePaddingSeconds,
        postPaddingSeconds = postPaddingSeconds,
        isPrePaddingRequired = isPrePaddingRequired,
        isPostPaddingRequired = isPostPaddingRequired,
        keepUntil = keepUntil,
        priority = priority,
    )
}

/**
 * Recurring series recording rule (`/LiveTv/SeriesTimers`).
 */
data class DvrSeriesTimer(
    val id: String = "",
    val name: String,
    val channelId: String? = null,
    val channelName: String? = null,
    val programId: String? = null,
    val overview: String? = null,
    val startDateIso: String? = null,
    val endDateIso: String? = null,
    val prePaddingSeconds: Int = 0,
    val postPaddingSeconds: Int = 0,
    val recordAnyTime: Boolean = false,
    val recordAnyChannel: Boolean = false,
    val recordNewOnly: Boolean = true,
    val skipEpisodesInLibrary: Boolean = true,
    val keepUpTo: Int = 0,
    val keepUntil: DvrKeepUntil = DvrKeepUntil.UNTIL_DELETED,
    val days: List<String> = emptyList(),
    val priority: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (id.isNotBlank()) put("Id", id)
        put("Name", name)
        channelId?.let { put("ChannelId", it) }
        channelName?.let { put("ChannelName", it) }
        programId?.let { put("ProgramId", it) }
        overview?.let { put("Overview", it) }
        startDateIso?.let { put("StartDate", it) }
        endDateIso?.let { put("EndDate", it) }
        put("PrePaddingSeconds", prePaddingSeconds)
        put("PostPaddingSeconds", postPaddingSeconds)
        put("RecordAnyTime", recordAnyTime)
        put("RecordAnyChannel", recordAnyChannel)
        put("RecordNewOnly", recordNewOnly)
        put("SkipEpisodesInLibrary", skipEpisodesInLibrary)
        put("KeepUpTo", keepUpTo)
        put("KeepUntil", keepUntil.wireName)
        if (days.isNotEmpty()) put("Days", days.toJsonArray())
        put("Priority", priority)
    }
}

/**
 * Structured tuner/time-window overlap conflict description.
 */
data class DvrTimerConflict(
    val candidateTimer: DvrTimer,
    val overlappingTimers: List<DvrTimer>,
    val overlapStartIso: String,
    val overlapEndIso: String,
    val tunerLimit: Int,
    val reason: String,
)

/**
 * Result of scheduling a DVR timer with tuner conflict detection.
 */
sealed class DvrScheduleResult<out T> {
    data class Scheduled<T>(val timer: T) : DvrScheduleResult<T>()
    data class Conflicted<T>(val timer: T?, val conflict: DvrTimerConflict) : DvrScheduleResult<T>()
}

/**
 * Jellyfin & Emby Live TV DVR client covering `/LiveTv/Timers`,
 * `/LiveTv/Timers/Defaults`, `/LiveTv/SeriesTimers` CRUD, and tuner conflict detection.
 */
class LiveTvDvrApi(
    private val transport: MediaServerHttpTransport,
) {
    suspend fun getTimers(
        channelId: String? = null,
        seriesTimerId: String? = null,
        isActive: Boolean? = null,
        isScheduled: Boolean? = null,
    ): List<DvrTimer> {
        val query = buildMap<String, String?> {
            put("ChannelId", channelId)
            put("SeriesTimerId", seriesTimerId)
            isActive?.let { put("IsActive", it.toString()) }
            isScheduled?.let { put("IsScheduled", it.toString()) }
        }
        val json = transport.getJsonObject("/LiveTv/Timers", query)
        return json.optJSONArray("Items").toObjectList().mapNotNull(::parseTimer)
    }

    suspend fun getTimer(timerId: String): DvrTimer =
        parseTimer(transport.getJsonObject("/LiveTv/Timers/$timerId"))
            ?: throw IllegalStateException("Failed to parse DVR timer $timerId")

    suspend fun getTimerDefaults(programId: String? = null): DvrTimerDefaults {
        val json = transport.getJsonObject(
            "/LiveTv/Timers/Defaults",
            mapOf("ProgramId" to programId),
        )
        return DvrTimerDefaults(
            programId = json.optNonBlankString("ProgramId") ?: programId,
            channelId = json.optNonBlankString("ChannelId"),
            name = json.optNonBlankString("Name"),
            startDateIso = json.optNonBlankString("StartDate"),
            endDateIso = json.optNonBlankString("EndDate"),
            prePaddingSeconds = json.optIntOrNull("PrePaddingSeconds") ?: 0,
            postPaddingSeconds = json.optIntOrNull("PostPaddingSeconds") ?: 0,
            isPrePaddingRequired = json.optBoolOrNull("IsPrePaddingRequired") ?: false,
            isPostPaddingRequired = json.optBoolOrNull("IsPostPaddingRequired") ?: false,
            keepUntil = DvrKeepUntil.fromWire(json.optNonBlankString("KeepUntil")),
            priority = json.optIntOrNull("Priority") ?: 0,
            recordAnyTime = json.optBoolOrNull("RecordAnyTime") ?: false,
            recordAnyChannel = json.optBoolOrNull("RecordAnyChannel") ?: false,
            recordNewOnly = json.optBoolOrNull("RecordNewOnly") ?: true,
            days = json.optJSONArray("Days").toStringList(),
        )
    }

    suspend fun createTimer(timer: DvrTimer) {
        transport.postJson("/LiveTv/Timers", timer.toJson())
    }

    suspend fun updateTimer(timer: DvrTimer) {
        require(timer.id.isNotBlank()) { "Timer id is required for update" }
        transport.postJson("/LiveTv/Timers/${timer.id}", timer.toJson())
    }

    suspend fun cancelTimer(timerId: String) {
        transport.delete("/LiveTv/Timers/$timerId")
    }

    /**
     * Evaluates local tuner capacity against scheduled timers and handles HTTP 409 conflicts
     * before persisting a new recording timer.
     */
    suspend fun scheduleTimerChecked(
        timer: DvrTimer,
        maxConcurrentTuners: Int = 1,
    ): DvrScheduleResult<DvrTimer> {
        val existing = getTimers(isScheduled = true)
        val localConflict = detectConflicts(timer, existing, maxConcurrentTuners)
        if (localConflict != null) {
            return DvrScheduleResult.Conflicted(timer = null, conflict = localConflict)
        }
        return try {
            createTimer(timer)
            DvrScheduleResult.Scheduled(timer)
        } catch (ex: CinemaHttpException) {
            if (ex.statusCode == 409) {
                val conflict = DvrTimerConflict(
                    candidateTimer = timer,
                    overlappingTimers = existing.filter { windowsOverlap(timer, it) },
                    overlapStartIso = timer.startDateIso,
                    overlapEndIso = timer.endDateIso,
                    tunerLimit = maxConcurrentTuners,
                    reason = ex.responseBody.ifBlank { "Server reported DVR timer conflict (HTTP 409)" },
                )
                DvrScheduleResult.Conflicted(timer = null, conflict = conflict)
            } else {
                throw ex
            }
        }
    }

    suspend fun getSeriesTimers(sortBy: String? = null, sortOrder: String? = null): List<DvrSeriesTimer> {
        val json = transport.getJsonObject(
            "/LiveTv/SeriesTimers",
            mapOf("SortBy" to sortBy, "SortOrder" to sortOrder),
        )
        return json.optJSONArray("Items").toObjectList().mapNotNull(::parseSeriesTimer)
    }

    suspend fun getSeriesTimer(seriesTimerId: String): DvrSeriesTimer =
        parseSeriesTimer(transport.getJsonObject("/LiveTv/SeriesTimers/$seriesTimerId"))
            ?: throw IllegalStateException("Failed to parse DVR series timer $seriesTimerId")

    suspend fun createSeriesTimer(timer: DvrSeriesTimer) {
        transport.postJson("/LiveTv/SeriesTimers", timer.toJson())
    }

    suspend fun updateSeriesTimer(timer: DvrSeriesTimer) {
        require(timer.id.isNotBlank()) { "SeriesTimer id is required for update" }
        transport.postJson("/LiveTv/SeriesTimers/${timer.id}", timer.toJson())
    }

    suspend fun cancelSeriesTimer(seriesTimerId: String) {
        transport.delete("/LiveTv/SeriesTimers/$seriesTimerId")
    }

    private fun parseTimer(obj: JSONObject): DvrTimer? {
        val id = obj.optNonBlankString("Id") ?: return null
        return DvrTimer(
            id = id,
            name = obj.optNonBlankString("Name") ?: id,
            channelId = obj.optNonBlankString("ChannelId") ?: "",
            channelName = obj.optNonBlankString("ChannelName"),
            programId = obj.optNonBlankString("ProgramId"),
            seriesTimerId = obj.optNonBlankString("SeriesTimerId"),
            overview = obj.optNonBlankString("Overview"),
            startDateIso = obj.optNonBlankString("StartDate") ?: "",
            endDateIso = obj.optNonBlankString("EndDate") ?: "",
            status = DvrTimerStatus.fromWire(obj.optNonBlankString("Status")),
            prePaddingSeconds = obj.optIntOrNull("PrePaddingSeconds") ?: 0,
            postPaddingSeconds = obj.optIntOrNull("PostPaddingSeconds") ?: 0,
            isPrePaddingRequired = obj.optBoolOrNull("IsPrePaddingRequired") ?: false,
            isPostPaddingRequired = obj.optBoolOrNull("IsPostPaddingRequired") ?: false,
            keepUntil = DvrKeepUntil.fromWire(obj.optNonBlankString("KeepUntil")),
            priority = obj.optIntOrNull("Priority") ?: 0,
        )
    }

    private fun parseSeriesTimer(obj: JSONObject): DvrSeriesTimer? {
        val id = obj.optNonBlankString("Id") ?: return null
        return DvrSeriesTimer(
            id = id,
            name = obj.optNonBlankString("Name") ?: id,
            channelId = obj.optNonBlankString("ChannelId"),
            channelName = obj.optNonBlankString("ChannelName"),
            programId = obj.optNonBlankString("ProgramId"),
            overview = obj.optNonBlankString("Overview"),
            startDateIso = obj.optNonBlankString("StartDate"),
            endDateIso = obj.optNonBlankString("EndDate"),
            prePaddingSeconds = obj.optIntOrNull("PrePaddingSeconds") ?: 0,
            postPaddingSeconds = obj.optIntOrNull("PostPaddingSeconds") ?: 0,
            recordAnyTime = obj.optBoolOrNull("RecordAnyTime") ?: false,
            recordAnyChannel = obj.optBoolOrNull("RecordAnyChannel") ?: false,
            recordNewOnly = obj.optBoolOrNull("RecordNewOnly") ?: true,
            skipEpisodesInLibrary = obj.optBoolOrNull("SkipEpisodesInLibrary") ?: true,
            keepUpTo = obj.optIntOrNull("KeepUpTo") ?: 0,
            keepUntil = DvrKeepUntil.fromWire(obj.optNonBlankString("KeepUntil")),
            days = obj.optJSONArray("Days").toStringList(),
            priority = obj.optIntOrNull("Priority") ?: 0,
        )
    }

    companion object {
        /**
         * Pure conflict detector evaluating effective padded intervals against [maxConcurrentTuners].
         */
        fun detectConflicts(
            candidate: DvrTimer,
            existing: List<DvrTimer>,
            maxConcurrentTuners: Int = 1,
        ): DvrTimerConflict? {
            val limit = maxConcurrentTuners.coerceAtLeast(1)
            val candRange = effectiveWindow(candidate) ?: return null
            val overlapping = existing.filter { other ->
                other.id != candidate.id &&
                    other.status.isActiveOrScheduled &&
                    windowsOverlap(candidate, other)
            }
            // Same channel shares a tuner; count distinct channels concurrently active.
            val distinctOtherChannels = overlapping
                .map { it.channelId.ifBlank { it.id } }
                .filter { it != candidate.channelId }
                .distinct()
            if (distinctOtherChannels.size < limit) return null

            val overlapStart = overlapping.mapNotNull { effectiveWindow(it)?.first }
                .fold(candRange.first) { acc, ts -> if (ts.isAfter(acc)) ts else acc }
            val overlapEnd = overlapping.mapNotNull { effectiveWindow(it)?.second }
                .fold(candRange.second) { acc, ts -> if (ts.isBefore(acc)) ts else acc }
            val effectiveStart = if (overlapStart.isBefore(overlapEnd)) overlapStart else candRange.first
            val effectiveEnd = if (overlapEnd.isAfter(effectiveStart)) overlapEnd else candRange.second
            return DvrTimerConflict(
                candidateTimer = candidate,
                overlappingTimers = overlapping,
                overlapStartIso = effectiveStart.toString(),
                overlapEndIso = effectiveEnd.toString(),
                tunerLimit = limit,
                reason = "Requires ${distinctOtherChannels.size + 1} tuners (limit: $limit) due to ${overlapping.size} overlapping recording(s)",
            )
        }

        internal fun windowsOverlap(a: DvrTimer, b: DvrTimer): Boolean {
            val ra = effectiveWindow(a) ?: return false
            val rb = effectiveWindow(b) ?: return false
            return ra.first.isBefore(rb.second) && rb.first.isBefore(ra.second)
        }

        private fun effectiveWindow(timer: DvrTimer): Pair<Instant, Instant>? {
            val start = parseInstantOrNull(timer.startDateIso) ?: return null
            val end = parseInstantOrNull(timer.endDateIso) ?: return null
            val effStart = start.minusSeconds(timer.prePaddingSeconds.coerceAtLeast(0).toLong())
            val effEnd = end.plusSeconds(timer.postPaddingSeconds.coerceAtLeast(0).toLong())
            return if (effEnd.isAfter(effStart)) effStart to effEnd else null
        }

        private fun parseInstantOrNull(raw: String): Instant? = try {
            Instant.parse(raw.trim())
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
