// SPDX-License-Identifier: MIT
package de.faserf.videobridge.manifest

import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Single resolution level inside a YouTube `playerStoryboardSpecRenderer` manifest.
 */
data class StoryboardLevel(
    val levelIndex: Int,
    val baseUrlTemplate: String,
    val tileWidth: Int,
    val tileHeight: Int,
    val frameCount: Int,
    val columns: Int,
    val rows: Int,
    val intervalMs: Long,
    val sheetNameTemplate: String,
    val signature: String,
) {
    val framesPerSheet: Int get() = (columns * rows).coerceAtLeast(1)
    val sheetCount: Int get() = if (frameCount <= 0) 0 else ((frameCount - 1) / framesPerSheet) + 1
}

/**
 * Parsed storyboard manifest containing all available resolution levels.
 */
data class StoryboardManifest(
    val baseUrlTemplate: String,
    val levels: List<StoryboardLevel>,
    val videoDurationMs: Long = 0L,
) {
    fun bestLevel(preferredMinWidth: Int = 160): StoryboardLevel? {
        if (levels.isEmpty()) return null
        val qualifying = levels.filter { it.tileWidth >= preferredMinWidth }
        return qualifying.minByOrNull { it.tileWidth } ?: levels.maxByOrNull { it.tileWidth }
    }
}

/**
 * Exact sprite sheet URL and pixel crop rectangle `(x, y, width, height)` for a timestamp.
 */
data class StoryboardFrameSlice(
    val sheetUrl: String,
    val sheetIndex: Int,
    val frameIndex: Int,
    val row: Int,
    val column: Int,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val timestampMs: Long,
)

/**
 * Single normalized point on a YouTube Most Replayed heatmap curve.
 */
data class HeatmapPoint(
    val startMs: Long,
    val durationMs: Long,
    val intensityNormalized: Double,
)

/**
 * Parsed Most Replayed heatmap curve with interpolation and peak detection.
 */
data class MostReplayedHeatmap(
    val points: List<HeatmapPoint>,
    val durationMs: Long,
) {
    val peak: HeatmapPoint? get() = points.maxByOrNull { it.intensityNormalized }

    fun intensityAt(positionMs: Long): Double {
        if (points.isEmpty()) return 0.0
        val clampedPos = positionMs.coerceAtLeast(0L)
        if (clampedPos <= points.first().startMs) return points.first().intensityNormalized
        if (clampedPos >= points.last().startMs) return points.last().intensityNormalized
        for (i in 0 until points.lastIndex) {
            val a = points[i]
            val b = points[i + 1]
            if (clampedPos in a.startMs..b.startMs) {
                val span = (b.startMs - a.startMs).toDouble()
                if (span <= 0.0) return a.intensityNormalized
                val ratio = (clampedPos - a.startMs).toDouble() / span
                return (a.intensityNormalized + (b.intensityNormalized - a.intensityNormalized) * ratio)
                    .coerceIn(0.0, 1.0)
            }
        }
        return 0.0
    }

    fun findPeaks(threshold: Double = 0.75): List<HeatmapPoint> =
        points.filter { it.intensityNormalized >= threshold }
}

/**
 * Single timeline chapter extracted from InnerTube metadata or video description text.
 */
data class VideoChapter(
    val title: String,
    val startMs: Long,
    val endMs: Long? = null,
    val thumbnailUrl: String? = null,
)

/**
 * Clean-room parser for YouTube `playerStoryboardSpecRenderer` tile grids,
 * Most Replayed heatmaps, and video chapters.
 */
object StoryboardSpriteParser {
    private val HEAT_MARKER_REGEX = Regex(
        """\"timeRangeStartMillis\"\s*:\s*\"?(\d+)\"?[\s\S]{0,260}?\"markerDurationMillis\"\s*:\s*\"?(\d+)\"?[\s\S]{0,260}?\"heatMarkerIntensityScoreNormalized\"\s*:\s*([0-9]*\.?[0-9]+)""",
    )
    private val CHAPTER_RENDERER_MARKER_REGEX = Regex(""""chapterRenderer"\s*:\s*\{""")
    private val TIME_RANGE_START_REGEX = Regex(""""timeRangeStartMillis"\s*:\s*"?(\d+)"?""")
    private val SIMPLE_TEXT_REGEX = Regex("""\"simpleText\"\s*:\s*\"((?:[^\"\\]|\\.)*)\"""")
    private val RUN_TEXT_REGEX = Regex("""\"text\"\s*:\s*\"((?:[^\"\\]|\\.)*)\"""")
    private val THUMB_URL_REGEX = Regex("""\"url\"\s*:\s*\"(https?://(?:[^\"\\]|\\.)*)\"""")
    private val DESC_CHAPTER_LINE_REGEX = Regex(
        """^\s*[\[\(]?(\d{1,2}:)?(\d{1,2}):(\d{2})[\]\)]?\s*[-–—:|•]?\s*(.+?)\s*$""",
    )
    private val SVG_PAIR_REGEX = Regex("""(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)""")

    fun parseSpec(spec: String, videoDurationMs: Long = 0L): StoryboardManifest? {
        val trimmed = spec.trim()
        if (trimmed.isEmpty()) return null
        val segments = trimmed.split("|")
        if (segments.size < 2) return null

        val baseUrl = segments.first().trim()
        if (baseUrl.isEmpty()) return null

        val levels = mutableListOf<StoryboardLevel>()
        for (idx in 1 until segments.size) {
            val fields = segments[idx].split("#")
            if (fields.size < 8) continue
            val tileW = fields[0].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val tileH = fields[1].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val frameCount = fields[2].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val cols = fields[3].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val rows = fields[4].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val rawInterval = fields[5].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val nameTemplate = fields[6].ifEmpty { "M\$M" }
            val sigh = fields[7]

            val levelIndex = idx - 1
            val effectiveInterval = if (rawInterval > 0L) {
                rawInterval
            } else if (videoDurationMs > 0L) {
                (videoDurationMs.toDouble() / frameCount.toDouble()).roundToLong().coerceAtLeast(1L)
            } else {
                0L
            }

            levels += StoryboardLevel(
                levelIndex = levelIndex,
                baseUrlTemplate = baseUrl,
                tileWidth = tileW,
                tileHeight = tileH,
                frameCount = frameCount,
                columns = cols,
                rows = rows,
                intervalMs = effectiveInterval,
                sheetNameTemplate = nameTemplate,
                signature = sigh,
            )
        }
        if (levels.isEmpty()) return null
        return StoryboardManifest(
            baseUrlTemplate = baseUrl,
            levels = levels,
            videoDurationMs = videoDurationMs,
        )
    }

    fun resolveSheetUrl(level: StoryboardLevel, sheetIndex: Int): String {
        val safeSheet = sheetIndex.coerceAtLeast(0)
        val sheetName = level.sheetNameTemplate.replace("\$M", safeSheet.toString())
        var resolved = level.baseUrlTemplate
            .replace("\$L", level.levelIndex.toString())
            .replace("\$N", sheetName)
        if (level.signature.isNotEmpty() && !resolved.contains("sigh=")) {
            val sep = if (resolved.contains("?")) "&" else "?"
            resolved = "$resolved${sep}sigh=${level.signature}"
        }
        return resolved
    }

    fun resolveFrameAt(
        level: StoryboardLevel,
        positionMs: Long,
        videoDurationMs: Long = 0L,
    ): StoryboardFrameSlice {
        val safePos = positionMs.coerceAtLeast(0L)
        val maxFrame = (level.frameCount - 1).coerceAtLeast(0)
        val frameIndex = when {
            level.intervalMs > 0L -> floor(safePos.toDouble() / level.intervalMs.toDouble()).toInt()
            videoDurationMs > 0L -> ((safePos.toDouble() / videoDurationMs.toDouble()) * level.frameCount).toInt()
            else -> 0
        }.coerceIn(0, maxFrame)

        val framesPerSheet = level.framesPerSheet
        val sheetIndex = frameIndex / framesPerSheet
        val indexInSheet = frameIndex % framesPerSheet
        val row = indexInSheet / level.columns
        val col = indexInSheet % level.columns

        return StoryboardFrameSlice(
            sheetUrl = resolveSheetUrl(level, sheetIndex),
            sheetIndex = sheetIndex,
            frameIndex = frameIndex,
            row = row,
            column = col,
            x = col * level.tileWidth,
            y = row * level.tileHeight,
            width = level.tileWidth,
            height = level.tileHeight,
            timestampMs = safePos,
        )
    }

    /**
     * Parses InnerTube `heatMarkerRenderer` JSON payloads into a normalized [MostReplayedHeatmap].
     */
    fun parseHeatmapJson(rawJson: String, videoDurationMs: Long = 0L): MostReplayedHeatmap? {
        val points = HEAT_MARKER_REGEX.findAll(rawJson).mapNotNull { match ->
            val start = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
            val dur = match.groupValues[2].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val intensity = match.groupValues[3].toDoubleOrNull()?.coerceIn(0.0, 1.0) ?: return@mapNotNull null
            HeatmapPoint(startMs = start, durationMs = dur, intensityNormalized = intensity)
        }.sortedBy { it.startMs }.toList()
        if (points.isEmpty()) return null
        val inferredDuration = videoDurationMs.takeIf { it > 0L }
            ?: points.maxOf { it.startMs + it.durationMs }
        return MostReplayedHeatmap(points = points, durationMs = inferredDuration)
    }

    /**
     * Parses a Most Replayed SVG path string (`M x,y C ...`) where smaller `y` means higher intensity.
     */
    fun parseSvgHeatmapPath(
        svgPath: String,
        videoDurationMs: Long,
        viewportWidth: Double = 1000.0,
        viewportHeight: Double = 100.0,
    ): MostReplayedHeatmap? {
        if (svgPath.isBlank() || videoDurationMs <= 0L || viewportWidth <= 0.0 || viewportHeight <= 0.0) {
            return null
        }
        val rawPairs = SVG_PAIR_REGEX.findAll(svgPath).mapNotNull { match ->
            val x = match.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
            val y = match.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
            x to y
        }.toList()
        if (rawPairs.isEmpty()) return null

        val sorted = rawPairs.distinctBy { it.first.roundToInt() }.sortedBy { it.first }
        val stepDuration = (videoDurationMs / sorted.size.coerceAtLeast(1)).coerceAtLeast(1L)
        val points = sorted.map { (x, y) ->
            val fraction = (x / viewportWidth).coerceIn(0.0, 1.0)
            val startMs = (fraction * videoDurationMs).roundToLong()
            val intensity = (1.0 - (y / viewportHeight)).coerceIn(0.0, 1.0)
            HeatmapPoint(startMs = startMs, durationMs = stepDuration, intensityNormalized = intensity)
        }
        return MostReplayedHeatmap(points = points, durationMs = videoDurationMs)
    }

    /**
     * Extracts structured [VideoChapter] items from InnerTube `chapterRenderer` JSON payloads.
     */
    fun parseChaptersJson(rawJson: String, videoDurationMs: Long? = null): List<VideoChapter> {
        val extracted = CHAPTER_RENDERER_MARKER_REGEX.findAll(rawJson).mapNotNull { match ->
            val openBrace = match.range.last
            val body = extractBalancedObject(rawJson, openBrace) ?: return@mapNotNull null
            val startMs = TIME_RANGE_START_REGEX.find(body)?.groupValues?.get(1)?.toLongOrNull()
                ?: return@mapNotNull null
            val rawTitle = SIMPLE_TEXT_REGEX.find(body)?.groupValues?.get(1)
                ?: RUN_TEXT_REGEX.find(body)?.groupValues?.get(1)
                ?: return@mapNotNull null
            val title = unescapeJsonString(rawTitle).trim()
            if (title.isEmpty()) return@mapNotNull null
            val thumb = THUMB_URL_REGEX.find(body)?.groupValues?.get(1)?.let(::unescapeJsonString)
            VideoChapter(title = title, startMs = startMs, thumbnailUrl = thumb)
        }.toList()
        return finalizeChapterRanges(extracted, videoDurationMs)
    }

    private fun extractBalancedObject(input: String, startIndex: Int): String? {
        if (startIndex >= input.length || input[startIndex] != '{') return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in startIndex until input.length) {
            val ch = input[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return input.substring(startIndex, i + 1)
                    }
                }
            }
        }
        return null
    }

    /**
     * Extracts timeline chapters from human-written description timestamps (e.g. `0:00 Intro`, `1:02:15 Outro`).
     */
    fun parseDescriptionChapters(description: String, videoDurationMs: Long? = null): List<VideoChapter> {
        if (description.isBlank()) return emptyList()
        val parsed = mutableListOf<VideoChapter>()
        for (line in description.lineSequence()) {
            val match = DESC_CHAPTER_LINE_REGEX.find(line) ?: continue
            val hoursStr = match.groupValues[1].removeSuffix(":")
            val hours = hoursStr.toLongOrNull() ?: 0L
            val minutes = match.groupValues[2].toLongOrNull() ?: continue
            val seconds = match.groupValues[3].toLongOrNull() ?: continue
            if (seconds >= 60L || (hoursStr.isNotEmpty() && minutes >= 60L)) continue
            val title = match.groupValues[4].trim()
            if (title.isEmpty()) continue
            val startMs = ((hours * 3600L) + (minutes * 60L) + seconds) * 1_000L
            parsed += VideoChapter(title = title, startMs = startMs)
        }
        return finalizeChapterRanges(parsed, videoDurationMs)
    }

    fun chapterAt(chapters: List<VideoChapter>, positionMs: Long): VideoChapter? {
        if (chapters.isEmpty()) return null
        val safePos = positionMs.coerceAtLeast(0L)
        return chapters.lastOrNull { it.startMs <= safePos && (it.endMs == null || safePos < it.endMs) }
            ?: chapters.lastOrNull { it.startMs <= safePos }
    }

    private fun finalizeChapterRanges(
        raw: List<VideoChapter>,
        videoDurationMs: Long?,
    ): List<VideoChapter> {
        val sorted = raw.sortedBy { it.startMs }.distinctBy { it.startMs }
        if (sorted.isEmpty()) return emptyList()
        return sorted.mapIndexed { idx, chapter ->
            val end = if (idx < sorted.lastIndex) {
                sorted[idx + 1].startMs
            } else {
                videoDurationMs?.takeIf { it > chapter.startMs }
            }
            chapter.copy(endMs = end)
        }
    }

    private fun unescapeJsonString(raw: String): String =
        raw.replace("\\\"", "\"")
            .replace("\\/", "/")
            .replace("\\n", "\n")
            .replace("\\\\", "\\")
}
