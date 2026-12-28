// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackApiUrlTest {
    private fun transport(): MediaServerHttpTransport = MediaServerHttpTransport(
        config = MediaServerConfig(
            id = "srv1",
            name = "Test Jellyfin",
            kind = MediaServerKind.JELLYFIN,
            baseUrls = listOf("https://jf.example"),
            userId = "u123",
            token = "tok123",
            deviceId = "dev-xyz",
        ),
        httpClient = OkHttpClient(),
    )

    @Test
    fun buildDirectStreamUrlIncludesDeviceIdPlaySessionAndOmitsStrmExtension() {
        val api = PlaybackApi(transport())
        val mkvUrl = api.buildDirectStreamUrl("item1", "ms1", container = "mkv", playSessionId = "ps9")
        assertTrue(mkvUrl.contains("/Videos/item1/stream.mkv?"))
        assertTrue(mkvUrl.contains("DeviceId=dev-xyz"))
        assertTrue(mkvUrl.contains("PlaySessionId=ps9"))
        assertTrue(mkvUrl.contains("Static=true"))

        val strmUrl = api.buildDirectStreamUrl("item2", "ms2", container = "strm", playSessionId = "ps9", staticFlag = false)
        assertFalse(strmUrl.contains(".strm"))
        assertTrue(strmUrl.contains("/Videos/item2/stream?"))
        assertTrue(strmUrl.contains("Static=false"))
    }

    @Test
    fun parseMediaSourceExtractsProtocolAndDirectStreamUrl() {
        val json = JSONObject()
            .put("Id", "ms1")
            .put("Container", "strm")
            .put("Protocol", "Http")
            .put("DirectStreamUrl", "/Videos/abc/master.m3u8?MediaSourceId=ms1")
            .put("Path", "https://cdn.example/video.m3u8")
        val ms = MediaItemParser.parseMediaSource(json)
        assertTrue(ms.protocol == "Http")
        assertTrue(ms.directStreamUrl == "/Videos/abc/master.m3u8?MediaSourceId=ms1")
    }
}
