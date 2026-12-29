// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.playlist

import kotlin.math.abs

enum class SmartRuleField {
    ARTIST,
    GENRE,
    TITLE,
    SOURCE,
    MIN_PLAYS,
    MIN_DURATION_MS,
    MAX_DURATION_MS,
    LIKED_ONLY,
    LOSSLESS_ONLY,
    MIN_BPM,
    MAX_BPM,
}

enum class SmartMatchMode { ALL, ANY }

data class SmartPlaylistRule(
    val field: SmartRuleField,
    val value: String,
    val negate: Boolean = false,
)

data class SmartPlaylistDefinition(
    val id: String,
    val name: String,
    val matchMode: SmartMatchMode = SmartMatchMode.ALL,
    val rules: List<SmartPlaylistRule> = emptyList(),
    val limit: Int = 100,
)

data class SmartTrackCandidate(
    val id: String,
    val title: String,
    val artist: String = "",
    val genre: String = "",
    val source: String = "",
    val durationMs: Long = 0L,
    val playCount: Int = 0,
    val liked: Boolean = false,
    val lossless: Boolean = false,
    val bitrateKbps: Int = 0,
    val bpm: Double = 0.0,
    val path: String = "",
)

/** Evaluates rule-based Smart Playlists purely on JVM (Phone, TV, Desktop). */
object SmartPlaylistEvaluator {
    fun evaluate(
        tracks: List<SmartTrackCandidate>,
        definition: SmartPlaylistDefinition,
    ): List<SmartTrackCandidate> {
        if (definition.rules.isEmpty()) return tracks.take(definition.limit.coerceAtLeast(1))
        val matched = tracks.filter { track ->
            val outcomes = definition.rules.map { rule ->
                val hit = matchesRule(track, rule)
                if (rule.negate) !hit else hit
            }
            if (definition.matchMode == SmartMatchMode.ALL) outcomes.all { it } else outcomes.any { it }
        }
        return matched.take(definition.limit.coerceAtLeast(1))
    }

    private fun matchesRule(t: SmartTrackCandidate, r: SmartPlaylistRule): Boolean {
        val v = r.value.trim()
        return when (r.field) {
            SmartRuleField.ARTIST -> t.artist.contains(v, ignoreCase = true)
            SmartRuleField.GENRE -> t.genre.contains(v, ignoreCase = true)
            SmartRuleField.TITLE -> t.title.contains(v, ignoreCase = true)
            SmartRuleField.SOURCE -> t.source.equals(v, ignoreCase = true)
            SmartRuleField.MIN_PLAYS -> t.playCount >= (v.toIntOrNull() ?: 0)
            SmartRuleField.MIN_DURATION_MS -> t.durationMs >= (v.toLongOrNull() ?: 0L)
            SmartRuleField.MAX_DURATION_MS -> t.durationMs in 1L..(v.toLongOrNull() ?: Long.MAX_VALUE)
            SmartRuleField.LIKED_ONLY -> t.liked
            SmartRuleField.LOSSLESS_ONLY -> t.lossless
            SmartRuleField.MIN_BPM -> t.bpm >= (v.toDoubleOrNull() ?: 0.0)
            SmartRuleField.MAX_BPM -> t.bpm > 0.0 && t.bpm <= (v.toDoubleOrNull() ?: Double.MAX_VALUE)
        }
    }
}

/** Deterministic offline Daily Mix blending top plays, favorites, and fresh tracks with artist spacing. */
object DailyMixGenerator {
    fun buildDailyMix(
        tracks: List<SmartTrackCandidate>,
        dayOfYear: Int,
        limit: Int = 25,
    ): List<SmartTrackCandidate> {
        if (tracks.isEmpty()) return emptyList()
        val scored = tracks.mapIndexed { idx, t ->
            val seedBias = ((t.id.hashCode() * 31 + dayOfYear * 17 + idx) and 0xFF) / 255.0
            val score = (if (t.liked) 4.0 else 0.0) +
                (t.playCount.coerceAtMost(20) * 0.35) +
                (if (t.lossless) 0.5 else 0.0) +
                seedBias * 2.5
            score to t
        }.sortedByDescending { it.first }.map { it.second }

        val out = mutableListOf<SmartTrackCandidate>()
        val deferred = mutableListOf<SmartTrackCandidate>()
        for (cand in scored) {
            if (out.size >= limit) break
            val tailSame = out.takeLast(2).count { it.artist.isNotBlank() && it.artist.equals(cand.artist, true) }
            if (tailSame >= 2) deferred += cand else out += cand
        }
        for (d in deferred) {
            if (out.size >= limit) break
            out += d
        }
        return out
    }
}

/** Group of fuzzy duplicate tracks with recommended highest-quality keeper. */
data class DuplicateTrackGroup(
    val signature: String,
    val keepId: String,
    val duplicates: List<SmartTrackCandidate>,
)

/** Groups duplicate tracks by normalized title+artist within ±5s duration and picks the lossless/highest-bitrate keeper. */
object DuplicateTrackFinder {
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    fun findDuplicateGroups(tracks: List<SmartTrackCandidate>): List<DuplicateTrackGroup> {
        val byKey = tracks.groupBy { t ->
            val normTitle = t.title.lowercase().replace(NON_ALNUM, " ").trim()
            val normArtist = t.artist.lowercase().replace(NON_ALNUM, " ").trim()
            "$normArtist::$normTitle"
        }
        val groups = mutableListOf<DuplicateTrackGroup>()
        for ((sig, bucket) in byKey) {
            if (bucket.size < 2 || sig == "::") continue
            val sortedByDur = bucket.sortedBy { it.durationMs }
            val cluster = mutableListOf(sortedByDur.first())
            for (item in sortedByDur.drop(1)) {
                val durClose = cluster.first().durationMs <= 0L || item.durationMs <= 0L ||
                    abs(item.durationMs - cluster.first().durationMs) <= 5_000L
                if (durClose) cluster += item
            }
            if (cluster.size >= 2) {
                val keep = cluster.maxWith(
                    compareBy<SmartTrackCandidate> { if (it.lossless) 1 else 0 }
                        .thenBy { it.bitrateKbps }
                        .thenBy { it.playCount },
                )
                groups += DuplicateTrackGroup(sig, keep.id, cluster)
            }
        }
        return groups
    }
}

/** Hierarchical folder node for local/server folder-tree browsing. */
data class MusicFolderNode(
    val path: String,
    val name: String,
    val directTrackCount: Int,
    val totalTrackCount: Int,
    val children: List<MusicFolderNode>,
)

object FolderTreeBuilder {
    fun build(paths: List<String>): List<MusicFolderNode> {
        class MutableNode(val path: String, val name: String) {
            var direct = 0
            val children = sortedMapOf<String, MutableNode>()
            fun freeze(): MusicFolderNode {
                val frozenChildren = children.values.map { it.freeze() }
                val total = direct + frozenChildren.sumOf { it.totalTrackCount }
                return MusicFolderNode(path, name, direct, total, frozenChildren)
            }
        }
        val root = MutableNode("", "/")
        for (raw in paths) {
            val cleaned = raw.replace('\\', '/').trim('/').substringBeforeLast('/', "")
            if (cleaned.isEmpty()) {
                root.direct++
                continue
            }
            var cur = root
            var acc = ""
            for (segment in cleaned.split('/').filter { it.isNotBlank() }) {
                acc = if (acc.isEmpty()) segment else "$acc/$segment"
                cur = cur.children.getOrPut(segment) { MutableNode(acc, segment) }
            }
            cur.direct++
        }
        return root.children.values.map { it.freeze() }
    }
}
