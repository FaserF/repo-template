// SPDX-License-Identifier: MIT
package de.faserf.streaming

import java.util.Locale

/**
 * Deduplicates, enriches, and ranks streaming titles aggregated from
 * WatchNext, PreviewChannel, MediaSession history, and TMDB/Seerr provider picks.
 */
object StreamingCatalogMerger {

    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

    fun merge(
        watchNext: List<StreamingTitle> = emptyList(),
        previewChannels: List<StreamingTitle> = emptyList(),
        mediaSessionHistory: List<StreamingTitle> = emptyList(),
        tmdbPicks: List<StreamingTitle> = emptyList(),
        enabledServices: Set<StreamingService> = StreamingService.entries.toSet(),
        nowMs: Long = System.currentTimeMillis(),
    ): List<StreamingTitle> {
        val buckets = LinkedHashMap<String, StreamingTitle>()
        val tmdbToBucket = HashMap<String, String>()
        val titleToBuckets = HashMap<String, MutableList<String>>()
        val combined = sequenceOf(mediaSessionHistory, watchNext, previewChannels, tmdbPicks)
            .flatten()
            .filter { it.title.isNotBlank() && it.service in enabledServices }

        for (candidate in combined) {
            val normTitle = normalizeText(candidate.title)
            val tmdbKey = tmdbKeyOf(candidate)
            val existingBucketKey = (tmdbKey?.let { tmdbToBucket[it] })
                ?: titleToBuckets[normTitle]?.firstOrNull { key ->
                    val existing = buckets[key] ?: return@firstOrNull false
                    isCompatibleMatch(existing, candidate)
                }

            val bucketKey = existingBucketKey ?: canonicalKey(candidate)
            val mergedItem = buckets[bucketKey]?.let { combinePair(it, candidate) } ?: candidate
            buckets[bucketKey] = mergedItem

            tmdbKeyOf(mergedItem)?.let { tmdbToBucket[it] = bucketKey }
            val list = titleToBuckets.getOrPut(normTitle) { mutableListOf() }
            if (bucketKey !in list) list.add(bucketKey)
        }

        return buckets.values
            .map { title -> title.copy(rankScore = computeRankScore(title, nowMs)) }
            .sortedWith(
                compareByDescending<StreamingTitle> { it.rankScore }
                    .thenByDescending { it.lastInteractionMs }
                    .thenBy { it.title.lowercase(Locale.ROOT) },
            )
    }

    private fun tmdbKeyOf(title: StreamingTitle): String? =
        title.tmdbId?.takeIf { it > 0 }?.let { "tmdb:$it:${title.contentType.wireName}" }

    private fun isCompatibleMatch(existing: StreamingTitle, candidate: StreamingTitle): Boolean {
        val compatibleType = existing.contentType == StreamingContentType.UNKNOWN ||
            candidate.contentType == StreamingContentType.UNKNOWN ||
            existing.contentType == candidate.contentType
        val compatibleTmdb = existing.tmdbId == null ||
            candidate.tmdbId == null ||
            existing.tmdbId == candidate.tmdbId
        return compatibleType && compatibleTmdb
    }

    fun buildShelves(
        merged: List<StreamingTitle>,
        enabledServices: Set<StreamingService> = StreamingService.entries.toSet(),
        includeTrending: Boolean = false,
    ): List<StreamingShelf> = buildList {
        val filtered = merged.filter { it.service in enabledServices }
        val continueWatching = filtered.filter { it.isInProgress }
        if (continueWatching.isNotEmpty()) {
            add(StreamingShelf(id = "continue_watching", title = "Continue Watching", items = continueWatching))
        }
        if (includeTrending) {
            val trendingAll = filtered.filter { !it.isInProgress }
            if (trendingAll.isNotEmpty()) {
                add(StreamingShelf(id = "trending_all", title = "Trending Across Services", items = trendingAll))
            }
        }
        for (service in StreamingService.entries) {
            if (service !in enabledServices) continue
            val items = filtered.filter { item ->
                item.availabilities.any { it.service == service } ||
                    (item.availabilities.isEmpty() && item.service == service &&
                        (item.source == StreamingSource.WATCH_NEXT ||
                            item.source == StreamingSource.PREVIEW_CHANNEL ||
                            item.source == StreamingSource.MEDIA_SESSION))
            }
            if (items.isNotEmpty()) {
                add(
                    StreamingShelf(
                        id = "${service.id}_picks",
                        title = service.displayName,
                        service = service,
                        items = items,
                    ),
                )
            }
        }
    }

    fun filterByService(
        titles: List<StreamingTitle>,
        service: StreamingService?,
    ): List<StreamingTitle> {
        if (service == null) return titles
        return titles.filter { item ->
            item.service == service || item.availabilities.any { it.service == service }
        }
    }

    fun searchLocal(titles: List<StreamingTitle>, query: String): List<StreamingTitle> {
        val needle = normalizeText(query)
        if (needle.isEmpty()) return titles
        return titles.filter {
            normalizeText(it.title).contains(needle) ||
                normalizeText(it.subtitle).contains(needle) ||
                normalizeText(it.service.displayName).contains(needle)
        }
    }

    fun canonicalKey(title: StreamingTitle): String {
        if (title.tmdbId != null && title.tmdbId > 0) {
            return "tmdb:${title.tmdbId}:${title.contentType.wireName}"
        }
        val normalized = normalizeText(title.title)
        val typeHint = if (title.contentType == StreamingContentType.UNKNOWN) "any" else title.contentType.wireName
        return "title:$normalized:$typeHint"
    }

    private fun combinePair(a: StreamingTitle, b: StreamingTitle): StreamingTitle {
        val primary = if (a.source.baseWeight >= b.source.baseWeight) a else b
        val secondary = if (primary === a) b else a
        val mergedAvail = (primary.availabilities + secondary.availabilities)
            .distinctBy { "${it.service.id}:${it.region}" }
        return primary.copy(
            subtitle = primary.subtitle.ifBlank { secondary.subtitle },
            contentType = if (primary.contentType != StreamingContentType.UNKNOWN) primary.contentType else secondary.contentType,
            tmdbId = primary.tmdbId ?: secondary.tmdbId,
            posterUrl = primary.posterUrl ?: secondary.posterUrl,
            backdropUrl = primary.backdropUrl ?: secondary.backdropUrl,
            deepLinkUri = primary.deepLinkUri ?: secondary.deepLinkUri,
            webUrl = primary.webUrl ?: secondary.webUrl,
            rating = primary.rating ?: secondary.rating,
            year = primary.year ?: secondary.year,
            progressRatio = primary.progressRatio ?: secondary.progressRatio,
            lastInteractionMs = maxOf(primary.lastInteractionMs, secondary.lastInteractionMs),
            availabilities = mergedAvail,
        )
    }

    internal fun computeRankScore(title: StreamingTitle, nowMs: Long): Double {
        var score = title.source.baseWeight
        if (title.lastInteractionMs > 0L && nowMs >= title.lastInteractionMs) {
            val ageHours = (nowMs - title.lastInteractionMs) / 3_600_000.0
            score += when {
                ageHours <= 1.0 -> 25.0
                ageHours <= 24.0 -> 15.0
                ageHours <= 168.0 -> 8.0
                else -> 0.0
            }
        }
        val progress = title.progressRatio
        if (progress != null && progress in 0.05f..0.95f) {
            score += 12.0
        }
        val rating = title.rating
        if (rating != null && rating > 0.0) {
            score += rating.coerceIn(0.0, 10.0) * 1.5
        }
        if (title.posterUrl != null) {
            score += 2.0
        }
        return score
    }

    private fun normalizeText(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(NON_ALNUM_REGEX, " ").trim()
}
