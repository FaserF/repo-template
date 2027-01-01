// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoRouterProxyRewriteTest {
    @Test
    fun `ip-bound googlevideo urls are rewritten through media hub proxy`() {
        val rawUrl = "https://rr1---sn-4g5e6nzl.googlevideo.com/videoplayback?expire=1&ip=203.0.113.10&id=abc"
        val json = JSONObject()
            .put("video_id", "dQw4w9WgXcQ")
            .put("is_ip_bound", true)
            .put("stream_url", rawUrl)
            .put("recommended_stream_url", "/api/v1/video/proxy?url=https%3A%2F%2Fexample.com%2Fv")
            .put(
                "video_streams",
                JSONArray().put(
                    JSONObject()
                        .put("url", rawUrl)
                        .put("mime_type", "video/mp4")
                        .put("height", 720)
                        .put("is_muxed", true),
                ),
            )
            .put(
                "audio_tracks",
                JSONArray().put(
                    JSONObject()
                        .put("url", rawUrl)
                        .put("mime_type", "audio/mp4")
                        .put("language", "en"),
                ),
            )

        val bundle = VideoRouterParsers.parseMediaHubPlayback(json, "dQw4w9WgXcQ", hubBaseUrl = "https://hub.example.org")
        assertTrue(bundle.videoStreams.first().url.startsWith("https://hub.example.org/api/v1/video/proxy?url="))
        assertTrue(bundle.audioTracks.first().url.startsWith("https://hub.example.org/api/v1/video/proxy?url="))
    }
}
