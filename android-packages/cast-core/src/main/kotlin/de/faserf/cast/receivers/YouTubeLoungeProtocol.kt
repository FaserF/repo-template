// SPDX-License-Identifier: MIT
package de.faserf.cast.receivers

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Live snapshot of the YouTube Lounge MDX remote-pairing receiver. */
data class YouTubeLoungeStatus(
    val pairingCode: String = "",
    val screenId: String = "",
    val pairedClients: List<String> = emptyList(),
    val connected: Boolean = false,
    val lastError: String = "",
)

/** Session tokens returned by YouTube Lounge MDX Phase-1 `bc/bind`. */
data class YouTubeLoungeSessionTokens(
    val sid: String,
    val gsessionId: String,
)

/**
 * Pure JVM protocol helpers for official YouTube TV Remote Control Pairing (`bc/bind` MDX v3,
 * `get_pairing_code`, `register_pairing_code`, `onStateChange`, `onVolumeChanged`).
 */
object YouTubeLoungeProtocol {
    /** Formats a 12-digit YouTube TV link code as `XXX XXX XXX XXX` (matches SmartTube & YouTube TV). */
    fun formatPairingCode(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        if (digits.length < 9) return raw.trim()
        return digits.chunked(3).joinToString(" ")
    }

    /** Extracts `SID` (`["c", "<sid>"]`) and `gsessionid` (`["S", "<gsessionid>"]`) from Phase-1 bind response. */
    fun extractSessionIds(raw: String): YouTubeLoungeSessionTokens? {
        var sid = ""
        var gsessionId = ""
        for (arr in extractJsonArrays(raw)) {
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONArray(i) ?: continue
                val tuple = entry.optJSONArray(1) ?: continue
                when (tuple.optString(0)) {
                    "c" -> sid = tuple.optString(1).ifBlank { sid }
                    "S" -> gsessionId = tuple.optString(1).ifBlank { gsessionId }
                }
            }
        }
        return if (sid.isNotBlank() && gsessionId.isNotBlank()) {
            YouTubeLoungeSessionTokens(sid = sid, gsessionId = gsessionId)
        } else {
            null
        }
    }

    /** Extracts the highest event `AID` cursor from a chunked `bc/bind` payload. */
    fun extractMaxAid(raw: String, currentAid: Long): Long {
        var maxAid = currentAid
        for (arr in extractJsonArrays(raw)) {
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONArray(i) ?: continue
                val id = entry.optLong(0, -1L)
                if (id > maxAid) maxAid = id
            }
        }
        return maxAid
    }

    /** Parses chunked YouTube Lounge `bc/bind` JSON command arrays into typed cast events. */
    fun parseLoungeEvents(raw: String): List<IncomingExternalCastEvent> {
        val events = mutableListOf<IncomingExternalCastEvent>()
        val clients = linkedSetOf<String>()
        var sawClientUpdate = false
        for (arr in extractJsonArrays(raw)) {
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONArray(i) ?: continue
                val tuple = entry.optJSONArray(1) ?: continue
                val cmd = tuple.optString(0)
                val args = tuple.optJSONObject(1)
                when (cmd) {
                    "setPlaylist" -> {
                        val videoId = args?.optString("videoId").orEmpty()
                        if (videoId.isNotBlank()) {
                            events += IncomingExternalCastEvent.PlayYouTubeVideo(
                                videoId = videoId,
                                listId = args?.optString("listId").orEmpty(),
                                startSeconds = args?.optString("currentTime")?.toDoubleOrNull()?.toLong() ?: 0L,
                            )
                        }
                    }
                    "addVideo", "insertVideo" -> {
                        val videoId = args?.optString("videoId").orEmpty()
                        if (videoId.isNotBlank()) {
                            events += IncomingExternalCastEvent.QueueAdd(
                                sourceProtocol = "youtube_lounge",
                                uriOrId = videoId,
                                title = args?.optString("videoTitle").orEmpty(),
                                playNext = cmd == "insertVideo",
                            )
                        }
                    }
                    "removeVideo" -> {
                        val idx = args?.optString("currentIndex")?.toIntOrNull()
                            ?: args?.optInt("index", -1)
                            ?: -1
                        if (idx >= 0) events += IncomingExternalCastEvent.QueueRemove("youtube_lounge", idx)
                    }
                    "play" -> events += IncomingExternalCastEvent.Play("youtube_lounge")
                    "pause" -> events += IncomingExternalCastEvent.Pause("youtube_lounge")
                    "stopVideo" -> events += IncomingExternalCastEvent.Stop("youtube_lounge")
                    "next" -> events += IncomingExternalCastEvent.Next("youtube_lounge")
                    "previous" -> events += IncomingExternalCastEvent.Previous("youtube_lounge")
                    "seekTo" -> {
                        val sec = args?.optString("newTime")?.toDoubleOrNull() ?: continue
                        events += IncomingExternalCastEvent.SeekMs("youtube_lounge", (sec * 1000.0).toLong())
                    }
                    "setVolume" -> {
                        val vol = args?.optString("volume")?.toIntOrNull() ?: continue
                        events += IncomingExternalCastEvent.SetVolume("youtube_lounge", vol.coerceIn(0, 100))
                    }
                    "setPlaybackQuality" -> {
                        val q = args?.optString("quality").orEmpty()
                        if (q.isNotBlank()) events += IncomingExternalCastEvent.SelectTrack("youtube_lounge", "quality", q)
                    }
                    "setSubtitlesTrack" -> {
                        val lang = args?.optString("languageCode").orEmpty()
                        events += IncomingExternalCastEvent.SelectTrack("youtube_lounge", "subtitle", lang)
                    }
                    "loungeStatus" -> {
                        val rawDevices = args?.optString("devices").orEmpty()
                        val devArr = runCatching { JSONArray(rawDevices) }.getOrNull()
                        if (devArr != null) {
                            sawClientUpdate = true
                            clients.clear()
                            for (d in 0 until devArr.length()) {
                                val dev = devArr.optJSONObject(d) ?: continue
                                if (dev.optString("type").equals("remote", ignoreCase = true)) {
                                    val name = dev.optString("name").ifBlank { "YouTube App" }
                                    clients += name
                                }
                            }
                        }
                    }
                    "remoteConnected" -> {
                        sawClientUpdate = true
                        clients += args?.optString("name").orEmpty().ifBlank { "YouTube App" }
                    }
                    "remoteDisconnected" -> {
                        sawClientUpdate = true
                        val left = args?.optString("name").orEmpty()
                        if (left.isNotBlank()) clients.remove(left)
                    }
                }
            }
        }
        if (sawClientUpdate) {
            events += IncomingExternalCastEvent.RemoteClientsUpdated("youtube_lounge", clients.toList())
        }
        return events
    }

    /** Builds form-encoded `onStateChange` feedback payload sent back to YouTube phone remotes. */
    fun buildStateChangePayload(state: ExternalCastPlaybackState, reqIndex: Int = 0): String {
        val ytState = when {
            state.isPlaying -> "1"
            state.isPaused -> "2"
            state.currentUri.isBlank() && state.videoId.isBlank() -> "0"
            else -> "3"
        }
        val currentSec = (state.positionMs / 1000L).coerceAtLeast(0L)
        val durationSec = (state.durationMs / 1000L).coerceAtLeast(0L)
        return buildString {
            append("count=1")
            append("&req").append(reqIndex).append("__sc=onStateChange")
            append("&req").append(reqIndex).append("_state=").append(ytState)
            append("&req").append(reqIndex).append("_currentTime=").append(currentSec)
            append("&req").append(reqIndex).append("_duration=").append(durationSec)
            if (state.videoId.isNotBlank()) append("&req").append(reqIndex).append("_videoId=").append(enc(state.videoId))
            if (state.listId.isNotBlank()) append("&req").append(reqIndex).append("_listId=").append(enc(state.listId))
        }
    }

    /** Builds form-encoded `onVolumeChanged` feedback payload for YouTube phone remotes. */
    fun buildVolumeChangedPayload(volumePercent: Int, muted: Boolean = false, reqIndex: Int = 0): String =
        "count=1" +
            "&req${reqIndex}__sc=onVolumeChanged" +
            "&req${reqIndex}_volume=${volumePercent.coerceIn(0, 100)}" +
            "&req${reqIndex}_muted=$muted"

    fun extractQueryParam(raw: String, key: String): String =
        raw.split('&')
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null else part.substring(0, idx) to part.substring(idx + 1)
            }
            .firstOrNull { it.first == key }
            ?.second
            ?.let { runCatching { java.net.URLDecoder.decode(it, StandardCharsets.UTF_8) }.getOrDefault(it) }
            .orEmpty()

    internal fun extractJsonArrays(raw: String): List<JSONArray> {
        val result = mutableListOf<JSONArray>()
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) {
            runCatching { JSONArray(trimmed) }.getOrNull()?.let(result::add)
            return result
        }
        var idx = 0
        while (idx < raw.length) {
            val start = raw.indexOf('[', idx)
            if (start < 0) break
            var depth = 0
            var inStr = false
            var escaped = false
            var end = -1
            for (j in start until raw.length) {
                val ch = raw[j]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (ch == '\\' && inStr) {
                    escaped = true
                    continue
                }
                if (ch == '"') inStr = !inStr
                if (inStr) continue
                if (ch == '[') depth++
                else if (ch == ']') {
                    depth--
                    if (depth == 0) {
                        end = j
                        break
                    }
                }
            }
            if (end < 0) break
            val slice = raw.substring(start, end + 1)
            runCatching { JSONArray(slice) }.getOrNull()?.let(result::add)
            idx = end + 1
        }
        return result
    }

    internal fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    internal fun parseLoungeToken(body: String): String? = runCatching {
        JSONObject(body).optJSONArray("screens")?.optJSONObject(0)?.optString("loungeToken")?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
