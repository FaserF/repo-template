// SPDX-License-Identifier: MIT
package de.faserf.mediacore.network

import java.net.URI

/**
 * Pure, origin-scoped HTTP authorization and CDN redirect header policy for Media3 audio playback.
 * Prevents leaking `Authorization` / `X-Emby-Token` headers onto external CDNs while preserving
 * non-auth headers (such as `User-Agent` and `Referer`) across CDN 302 redirects.
 */
object MusicStreamHttpPolicy {
    fun resolveHeadersForRequest(
        requestUrl: String,
        explicitHeaders: Map<String, String> = emptyMap(),
        hasExplicitAuthorization: Boolean = false,
        mediaHubUrl: String,
        mediaHubToken: String,
        jellyfinUrl: String = "",
        jellyfinToken: String = "",
        extraJellyfinOrigins: Map<String, String> = emptyMap(),
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        explicitHeaders.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) out[k] = v
        }
        val reqOrigin = extractOrigin(requestUrl) ?: return out
        if (hasExplicitAuthorization || out.keys.any { it.equals("Authorization", ignoreCase = true) }) {
            return out
        }

        val hubOrigin = extractOrigin(mediaHubUrl)
        val hubTok = mediaHubToken.trim()
        if (hubOrigin != null && hubTok.isNotBlank() && reqOrigin.equals(hubOrigin, ignoreCase = true)) {
            out["Authorization"] = "Bearer $hubTok"
            return out
        }

        val jfOrigin = extractOrigin(jellyfinUrl)
        val jfTok = jellyfinToken.trim()
        if (jfOrigin != null && jfTok.isNotBlank() && reqOrigin.equals(jfOrigin, ignoreCase = true)) {
            applyJellyfinAuthHeaders(out, jfTok)
            return out
        }
        for ((originUrl, token) in extraJellyfinOrigins) {
            val o = extractOrigin(originUrl) ?: continue
            val t = token.trim().ifBlank { continue }
            if (reqOrigin.equals(o, ignoreCase = true)) {
                applyJellyfinAuthHeaders(out, t)
                return out
            }
        }
        return out
    }

    private fun applyJellyfinAuthHeaders(out: MutableMap<String, String>, token: String) {
        if (out.keys.none { it.equals("Authorization", ignoreCase = true) }) {
            out["Authorization"] = "MediaBrowser Token=\"$token\""
        }
        if (out.keys.none { it.equals("X-Emby-Token", ignoreCase = true) }) {
            out["X-Emby-Token"] = token
        }
        if (out.keys.none { it.equals("X-MediaBrowser-Token", ignoreCase = true) }) {
            out["X-MediaBrowser-Token"] = token
        }
    }

    /** Extracts a CDN host-family key so non-auth headers survive 302 redirects. */
    fun cdnHeaderScope(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        return when {
            host.endsWith(".googlevideo.com") || host == "googlevideo.com" -> "googlevideo.com"
            host.endsWith(".sndcdn.com") || host == "sndcdn.com" -> "sndcdn.com"
            else -> host
        }
    }

    /** Strips credential headers before caching headers at CDN host-family scope. */
    fun stripAuthHeaders(headers: Map<String, String>): Map<String, String> =
        headers.filterKeys { k ->
            !k.equals("Authorization", ignoreCase = true) &&
                !k.equals("X-Emby-Token", ignoreCase = true) &&
                !k.equals("X-MediaBrowser-Token", ignoreCase = true) &&
                !k.equals("Cookie", ignoreCase = true)
        }

    fun extractOrigin(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val port = when {
            uri.port > 0 -> uri.port
            scheme == "https" -> 443
            else -> 80
        }
        return "$scheme://$host:$port"
    }

    /**
     * Returns `true` only when [rawUrl] looks like a direct playable audio/stream resource
     * (never an HTML webpage such as Spotify/YouTube/YouTube Music watch/track URLs).
     */
    fun isDirectPlayableStreamUrl(rawUrl: String, provider: String = ""): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return false
        val lower = trimmed.lowercase()
        if (lower.startsWith("file://") || lower.startsWith("content://")) return true
        if (lower.startsWith("spotify:")) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase()?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: return false
        val path = uri.path.orEmpty().lowercase()
        if (host in NON_DIRECT_WEBPAGE_HOSTS) return false
        if (host == "soundcloud.com" || host == "m.soundcloud.com") return false
        if (provider.trim().lowercase() in DIRECT_STREAM_PROVIDERS) return true
        if (host.endsWith(".googlevideo.com") || host == "googlevideo.com") return true
        if (host.endsWith(".sndcdn.com") || host == "sndcdn.com") return true
        if (DIRECT_STREAM_PATH_MARKERS.any { path.contains(it) }) return true
        return DIRECT_AUDIO_EXTENSIONS.any { path.endsWith(it) }
    }

    private val NON_DIRECT_WEBPAGE_HOSTS = setOf(
        "open.spotify.com",
        "play.spotify.com",
        "spotify.com",
        "spotify.link",
        "spoti.fi",
        "spotify.app.link",
        "link.tospotify.com",
        "music.youtube.com",
        "youtube.com",
        "m.youtube.com",
        "youtu.be",
    )

    private val DIRECT_STREAM_PROVIDERS = setOf("radio", "iptv", "local")

    private val DIRECT_STREAM_PATH_MARKERS = listOf(
        "/api/v1/stream",
        "/api/media/",
        "/audio/",
        "/items/",
        "/stream",
        "/videoplayback",
    )

    private val DIRECT_AUDIO_EXTENSIONS = listOf(
        ".mp3", ".flac", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".webm", ".m3u8", ".mpd", ".pls", ".aacp",
    )
}
