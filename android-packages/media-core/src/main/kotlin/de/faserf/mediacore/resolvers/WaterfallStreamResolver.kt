package de.faserf.mediacore.resolvers

import kotlin.math.abs

enum class StreamSourceTier {
    OFFLINE_CACHE,
    JELLYFIN_DIRECT,
    LOCAL_FLAC,
    FLAC_RELAY,
    QUICKJS_EXTENSION,
    MEDIA_HUB_SERVER,
    INNERTUBE_DIRECT,
}

data class TrackCandidate(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val isrc: String = "",
    val streamUrl: String = "",
    val codec: String = "",
    val bitDepth: Int = 16,
    val sourceTier: StreamSourceTier = StreamSourceTier.INNERTUBE_DIRECT,
)

data class SponsorBlockSegment(
    val category: String,
    val startMs: Long,
    val endMs: Long,
)

/**
 * Autonomous + hybrid stream waterfall resolver, ISRC/fuzzy deduplicator,
 * and 9-category SponsorBlock skip evaluator.
 */
object WaterfallStreamResolver {
    val DEFAULT_ORDER: List<StreamSourceTier> = listOf(
        StreamSourceTier.OFFLINE_CACHE,
        StreamSourceTier.JELLYFIN_DIRECT,
        StreamSourceTier.LOCAL_FLAC,
        StreamSourceTier.FLAC_RELAY,
        StreamSourceTier.QUICKJS_EXTENSION,
        StreamSourceTier.MEDIA_HUB_SERVER,
        StreamSourceTier.INNERTUBE_DIRECT,
    )

    val HYBRID_AUDIO_WATERFALL_ORDER: List<StreamSourceTier> = listOf(
        StreamSourceTier.OFFLINE_CACHE,
        StreamSourceTier.JELLYFIN_DIRECT,
        StreamSourceTier.MEDIA_HUB_SERVER,
        StreamSourceTier.INNERTUBE_DIRECT,
    )

    val SPONSORBLOCK_CATEGORIES: Set<String> = setOf(
        "sponsor", "selfpromo", "interaction", "intro", "outro",
        "preview", "music_offtopic", "filler", "poi_highlight",
    )

    fun normalizeKey(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    fun isDuplicate(a: TrackCandidate, b: TrackCandidate, durationToleranceMs: Long = 2_500L): Boolean {
        if (a.isrc.isNotBlank() && b.isrc.isNotBlank() && a.isrc.equals(b.isrc, ignoreCase = true)) {
            return true
        }
        val titleMatch = normalizeKey(a.title) == normalizeKey(b.title)
        val artistMatch = normalizeKey(a.artist) == normalizeKey(b.artist)
        val durMatch = a.durationMs <= 0L || b.durationMs <= 0L || abs(a.durationMs - b.durationMs) <= durationToleranceMs
        return titleMatch && artistMatch && durMatch
    }

    fun deduplicate(candidates: List<TrackCandidate>): List<TrackCandidate> {
        val sorted = candidates.sortedBy { DEFAULT_ORDER.indexOf(it.sourceTier) }
        val kept = mutableListOf<TrackCandidate>()
        for (c in sorted) {
            if (kept.none { isDuplicate(it, c) }) kept.add(c)
        }
        return kept
    }

    suspend fun resolveFirst(
        order: List<StreamSourceTier> = DEFAULT_ORDER,
        resolvers: Map<StreamSourceTier, suspend () -> TrackCandidate?>,
    ): TrackCandidate? {
        for (tier in order) {
            val fn = resolvers[tier] ?: continue
            val hit = runCatching { fn() }.getOrNull()
            if (hit != null && hit.streamUrl.isNotBlank()) return hit
        }
        return null
    }

    fun findSkipTargetMs(
        positionMs: Long,
        segments: List<SponsorBlockSegment>,
        enabledCategories: Set<String> = SPONSORBLOCK_CATEGORIES - "poi_highlight",
    ): Long? {
        for (seg in segments) {
            if (seg.category in enabledCategories && positionMs in seg.startMs until seg.endMs) {
                return seg.endMs
            }
        }
        return null
    }
}
