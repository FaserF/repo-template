// SPDX-License-Identifier: MIT
package de.faserf.mediacore.resolvers

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Result of evaluating a candidate track from an external catalog against a target track. */
data class TitleMatchVerdict(
    val accepted: Boolean,
    val titleScore: Double,
    val artistScore: Double,
    val durationDeltaSec: Double?,
    val reason: String,
)

/**
 * Clean-room fuzzy track matcher using Jaro-Winkler similarity over normalized titles
 * and multi-artist tokens, with a hard duration tolerance gate and version-tag mismatch guard.
 */
object FuzzyTitleMatcher {
    private const val MAX_DURATION_DELTA_SEC = 15.0
    private const val MIN_TITLE_SCORE = 0.82
    private const val MIN_ARTIST_SCORE = 0.65

    private val VERSION_TAGS = listOf(
        "live",
        "remix",
        "instrumental",
        "acoustic",
        "karaoke",
        "sped up",
        "slowed",
        "nightcore",
        "demo",
        "edit",
    )

    private val NOISE_PAREN_RE = Regex(
        """\((?:official\s+)?(?:music\s+)?(?:video|audio|lyric(?:s)?|visualizer|hd|4k|remaster(?:ed)?(?:\s+\d{4})?|explicit|clean)\)""",
        RegexOption.IGNORE_CASE,
    )
    private val NON_ALNUM_RE = Regex("""[^\p{L}\p{N}\s]+""")
    private val WHITESPACE_RE = Regex("""\s+""")
    private val ARTIST_SPLIT_RE = Regex("""(?:\s*,\s*|\s*;\s*|\s*&\s*|\s*/\s*|\s+(?:and|x|feat\.?|ft\.?)\s+)""", RegexOption.IGNORE_CASE)

    fun normalize(raw: String): String {
        val stripped = NOISE_PAREN_RE.replace(raw, " ").lowercase()
        return WHITESPACE_RE.replace(NON_ALNUM_RE.replace(stripped, " "), " ").trim()
    }

    fun titleSegments(raw: String): List<String> {
        val parts = raw.split(" - ", " | ").map(::normalize).filter { it.isNotEmpty() }
        val full = normalize(raw)
        return (listOfNotNull(full.takeIf { it.isNotEmpty() }) + parts).distinct()
    }

    fun splitArtists(raw: String): List<String> =
        ARTIST_SPLIT_RE.split(raw).map(::normalize).filter { it.isNotEmpty() }.distinct()

    fun detectVersionTags(raw: String): Set<String> {
        val low = raw.lowercase()
        return VERSION_TAGS.filter { tag ->
            Regex("""\b${Regex.escape(tag)}\b""").containsMatchIn(low)
        }.toSet()
    }

    fun jaroWinkler(s1: String, s2: String): Double {
        if (s1 == s2) return 1.0
        if (s1.isEmpty() || s2.isEmpty()) return 0.0
        val maxDist = max(0, max(s1.length, s2.length) / 2 - 1)
        val s1Matches = BooleanArray(s1.length)
        val s2Matches = BooleanArray(s2.length)
        var matches = 0
        for (i in s1.indices) {
            val start = max(0, i - maxDist)
            val end = min(i + maxDist + 1, s2.length)
            for (j in start until end) {
                if (s2Matches[j] || s1[i] != s2[j]) continue
                s1Matches[i] = true
                s2Matches[j] = true
                matches++
                break
            }
        }
        if (matches == 0) return 0.0
        var t = 0
        var k = 0
        for (i in s1.indices) {
            if (!s1Matches[i]) continue
            while (!s2Matches[k]) k++
            if (s1[i] != s2[k]) t++
            k++
        }
        val m = matches.toDouble()
        val jaro = (m / s1.length + m / s2.length + (m - t / 2.0) / m) / 3.0
        var prefix = 0
        val maxPrefix = min(4, min(s1.length, s2.length))
        while (prefix < maxPrefix && s1[prefix] == s2[prefix]) prefix++
        return jaro + prefix * 0.1 * (1.0 - jaro)
    }

    fun evaluate(
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Double?,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationSec: Double?,
    ): TitleMatchVerdict {
        val targetSegs = titleSegments(targetTitle)
        val candSegs = titleSegments(candidateTitle)
        var bestTitle = 0.0
        for (ts in targetSegs) {
            for (cs in candSegs) {
                bestTitle = max(bestTitle, jaroWinkler(ts, cs))
            }
        }

        val targetArtists = splitArtists(targetArtist)
        val candArtists = splitArtists(candidateArtist)
        val bestArtist = if (targetArtists.isEmpty() || candArtists.isEmpty()) {
            0.0
        } else {
            var top = 0.0
            for (ta in targetArtists) {
                for (ca in candArtists) {
                    top = max(top, jaroWinkler(ta, ca))
                }
            }
            top
        }

        val delta = if (targetDurationSec != null && targetDurationSec > 0 && candidateDurationSec != null && candidateDurationSec > 0) {
            abs(targetDurationSec - candidateDurationSec)
        } else {
            null
        }

        if (delta != null && delta > MAX_DURATION_DELTA_SEC) {
            return TitleMatchVerdict(false, bestTitle, bestArtist, delta, "duration_mismatch")
        }

        val targetTags = detectVersionTags(targetTitle)
        val candTags = detectVersionTags(candidateTitle)
        if (targetTags != candTags) {
            return TitleMatchVerdict(false, bestTitle, bestArtist, delta, "version_tag_mismatch")
        }

        if (bestTitle < MIN_TITLE_SCORE) {
            return TitleMatchVerdict(false, bestTitle, bestArtist, delta, "title_too_distant")
        }
        if (targetArtists.isNotEmpty() && bestArtist < MIN_ARTIST_SCORE) {
            return TitleMatchVerdict(false, bestTitle, bestArtist, delta, "artist_too_distant")
        }

        return TitleMatchVerdict(true, bestTitle, bestArtist, delta, "matched")
    }
}
