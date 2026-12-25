// SPDX-License-Identifier: MIT
package de.faserf.videobridge.manifest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryboardSpriteParserTest {

    private val sampleSpec =
        "https://i.ytimg.com/sb/dQw4w9WgXcQ/storyboard3_L\$L/\$N.jpg?sqp=-oaymwEN" +
            "|48#27#100#10#10#0#default#rs\$AOn4CL0" +
            "|80#45#106#10#10#2000#M\$M#rs\$AOn4CL1" +
            "|160#90#106#5#5#2000#M\$M#rs\$AOn4CL2"

    @Test
    fun parsesSpecAndComputesExactTileCropAcrossSheets() {
        val manifest = StoryboardSpriteParser.parseSpec(sampleSpec, videoDurationMs = 212_000L)
        assertNotNull(manifest)
        assertEquals(3, manifest!!.levels.size)

        val hdLevel = manifest.bestLevel(preferredMinWidth = 160)!!
        assertEquals(2, hdLevel.levelIndex)
        assertEquals(160, hdLevel.tileWidth)
        assertEquals(90, hdLevel.tileHeight)
        assertEquals(25, hdLevel.framesPerSheet)
        assertEquals(5, hdLevel.sheetCount)

        // At 0ms -> sheet 0, frame 0, row 0, col 0
        val startSlice = StoryboardSpriteParser.resolveFrameAt(hdLevel, positionMs = 0L)
        assertEquals(0, startSlice.sheetIndex)
        assertEquals(0, startSlice.x)
        assertEquals(0, startSlice.y)
        assertEquals(160, startSlice.width)
        assertEquals(90, startSlice.height)
        assertEquals(
            "https://i.ytimg.com/sb/dQw4w9WgXcQ/storyboard3_L2/M0.jpg?sqp=-oaymwEN&sigh=rs\$AOn4CL2",
            startSlice.sheetUrl,
        )

        // At 64_000ms with 2000ms interval -> frame 32 -> sheet 1 (25 per sheet), indexInSheet 7 -> row 1, col 2
        val midSlice = StoryboardSpriteParser.resolveFrameAt(hdLevel, positionMs = 64_000L)
        assertEquals(32, midSlice.frameIndex)
        assertEquals(1, midSlice.sheetIndex)
        assertEquals(1, midSlice.row)
        assertEquals(2, midSlice.column)
        assertEquals(320, midSlice.x)
        assertEquals(90, midSlice.y)
        assertTrue(midSlice.sheetUrl.contains("/storyboard3_L2/M1.jpg?"))

        // Beyond end clamps to last frame (105 -> sheet 4, indexInSheet 5 -> row 1, col 0)
        val endSlice = StoryboardSpriteParser.resolveFrameAt(hdLevel, positionMs = 999_999L)
        assertEquals(105, endSlice.frameIndex)
        assertEquals(4, endSlice.sheetIndex)
        assertEquals(1, endSlice.row)
        assertEquals(0, endSlice.column)
    }

    @Test
    fun parsesMostReplayedHeatmapJsonAndSvgAndInterpolates() {
        val rawJson = """
            {
              "markers": [
                {"heatMarkerRenderer": {"timeRangeStartMillis": 0, "markerDurationMillis": 10000, "heatMarkerIntensityScoreNormalized": 0.2}},
                {"heatMarkerRenderer": {"timeRangeStartMillis": 10000, "markerDurationMillis": 10000, "heatMarkerIntensityScoreNormalized": 1.0}},
                {"heatMarkerRenderer": {"timeRangeStartMillis": 20000, "markerDurationMillis": 10000, "heatMarkerIntensityScoreNormalized": 0.4}}
              ]
            }
        """.trimIndent()

        val heatmap = StoryboardSpriteParser.parseHeatmapJson(rawJson)
        assertNotNull(heatmap)
        assertEquals(3, heatmap!!.points.size)
        assertEquals(30_000L, heatmap.durationMs)
        assertEquals(10_000L, heatmap.peak?.startMs)
        assertEquals(0.6, heatmap.intensityAt(5_000L), 0.001)
        assertEquals(1, heatmap.findPeaks(0.8).size)

        val svgHeatmap = StoryboardSpriteParser.parseSvgHeatmapPath(
            svgPath = "M 0,90 L 500,10 L 1000,80",
            videoDurationMs = 100_000L,
        )
        assertNotNull(svgHeatmap)
        assertEquals(3, svgHeatmap!!.points.size)
        assertEquals(50_000L, svgHeatmap.peak?.startMs)
        assertEquals(0.9, svgHeatmap.peak!!.intensityNormalized, 0.01)
    }

    @Test
    fun extractsVideoChaptersFromJsonAndDescriptionText() {
        val chapterJson = """
            {"chapterRenderer":{"title":{"simpleText":"Intro"},"timeRangeStartMillis":0,"thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/c1.jpg"}]}}},
            {"chapterRenderer":{"title":{"runs":[{"text":"Benchmark Results"}]},"timeRangeStartMillis":95000}}
        """.trimIndent()
        val jsonChapters = StoryboardSpriteParser.parseChaptersJson(chapterJson, videoDurationMs = 300_000L)
        assertEquals(2, jsonChapters.size)
        assertEquals("Intro", jsonChapters[0].title)
        assertEquals(0L, jsonChapters[0].startMs)
        assertEquals(95_000L, jsonChapters[0].endMs)
        assertEquals("https://i.ytimg.com/c1.jpg", jsonChapters[0].thumbnailUrl)
        assertEquals("Benchmark Results", jsonChapters[1].title)
        assertEquals(300_000L, jsonChapters[1].endMs)

        val desc = """
            Check out the sections below:
            0:00 Welcome & Setup
            [02:30] Architecture Walkthrough
            1:05:10 - Final Q&A
        """.trimIndent()
        val descChapters = StoryboardSpriteParser.parseDescriptionChapters(desc, videoDurationMs = 4_200_000L)
        assertEquals(3, descChapters.size)
        assertEquals("Welcome & Setup", descChapters[0].title)
        assertEquals(150_000L, descChapters[1].startMs)
        assertEquals(3_910_000L, descChapters[2].startMs)
        assertEquals(
            "Architecture Walkthrough",
            StoryboardSpriteParser.chapterAt(descChapters, 200_000L)?.title,
        )
    }
}
