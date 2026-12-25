// SPDX-License-Identifier: MIT
package de.faserf.shorts

import java.net.URI

/** Parsed short-form URL with normalized provider and external identifier. */
data class ParsedShortUrl(
    val provider: ShortProvider,
    val externalId: String,
    val canonicalUrl: String,
)

/**
 * Pure-JVM URL recognizer for YouTube Shorts, Instagram Reels, and TikTok videos.
 * Intentionally returns `null` for standard `youtube.com/watch?v=` links so they stay in Video Hub.
 */
object ShortUrlParser {
    private val YT_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    private val IG_CODE_REGEX = Regex("^[A-Za-z0-9_-]{5,32}$")
    private val TT_VIDEO_ID_REGEX = Regex("^\\d{8,25}$")
    private val TT_SHORT_CODE_REGEX = Regex("^[A-Za-z0-9_-]{4,24}$")

    fun parse(rawUrl: String): ParsedShortUrl? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val normalized = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        val host = uri.host?.trim()?.lowercase()?.removePrefix("www.") ?: return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }

        return when (host) {
            "youtube.com", "m.youtube.com" -> parseYouTubeShort(segments)
            "instagram.com", "m.instagram.com" -> parseInstagramReel(segments)
            "tiktok.com", "m.tiktok.com" -> parseTikTokUrl(segments)
            "vm.tiktok.com", "vt.tiktok.com" -> parseTikTokShortLink(host, segments)
            else -> null
        }
    }

    fun isShortUrl(rawUrl: String): Boolean = parse(rawUrl) != null

    private fun parseYouTubeShort(segments: List<String>): ParsedShortUrl? {
        if (segments.size < 2 || !segments[0].equals("shorts", ignoreCase = true)) return null
        val id = segments[1]
        if (!YT_ID_REGEX.matches(id)) return null
        return ParsedShortUrl(
            provider = ShortProvider.YOUTUBE,
            externalId = id,
            canonicalUrl = "https://www.youtube.com/shorts/$id",
        )
    }

    private fun parseInstagramReel(segments: List<String>): ParsedShortUrl? {
        if (segments.size < 2) return null
        val kind = segments[0].lowercase()
        if (kind != "reel" && kind != "reels") return null
        val code = segments[1]
        if (!IG_CODE_REGEX.matches(code)) return null
        return ParsedShortUrl(
            provider = ShortProvider.INSTAGRAM,
            externalId = code,
            canonicalUrl = "https://www.instagram.com/reel/$code/",
        )
    }

    private fun parseTikTokUrl(segments: List<String>): ParsedShortUrl? {
        if (segments.size >= 3 && segments[0].startsWith("@") && segments[1].equals("video", ignoreCase = true)) {
            val id = segments[2].substringBefore('?')
            if (TT_VIDEO_ID_REGEX.matches(id)) {
                return ParsedShortUrl(
                    provider = ShortProvider.TIKTOK,
                    externalId = id,
                    canonicalUrl = "https://www.tiktok.com/${segments[0]}/video/$id",
                )
            }
        }
        if (segments.size >= 2 && segments[0].equals("v", ignoreCase = true)) {
            val id = segments[1].removeSuffix(".html")
            if (TT_VIDEO_ID_REGEX.matches(id)) {
                return ParsedShortUrl(
                    provider = ShortProvider.TIKTOK,
                    externalId = id,
                    canonicalUrl = "https://www.tiktok.com/v/$id",
                )
            }
        }
        return null
    }

    private fun parseTikTokShortLink(host: String, segments: List<String>): ParsedShortUrl? {
        val code = segments.firstOrNull() ?: return null
        if (!TT_SHORT_CODE_REGEX.matches(code)) return null
        return ParsedShortUrl(
            provider = ShortProvider.TIKTOK,
            externalId = code,
            canonicalUrl = "https://$host/$code",
        )
    }
}
