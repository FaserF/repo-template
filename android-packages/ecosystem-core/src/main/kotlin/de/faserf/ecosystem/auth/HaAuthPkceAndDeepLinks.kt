package de.faserf.ecosystem.auth

import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

sealed interface DeepLinkTarget {
    data class MediaHub(val uri: String, val path: String) : DeepLinkTarget
    data class OrpheonPass(val uri: String) : DeepLinkTarget
    data class Hermes(val uri: String, val path: String) : DeepLinkTarget
    data class LauncherAuth(val scheme: String, val uri: String) : DeepLinkTarget
    data class ExtensionBundle(val uri: String) : DeepLinkTarget
    data class ExternalMusicShare(val provider: String, val url: String) : DeepLinkTarget
    data object Unknown : DeepLinkTarget
}

/**
 * RFC 7636 PKCE S256 helper + pure-JVM universal deep-link classifier for the FaserF ecosystem.
 */
object HaAuthPkceAndDeepLinks {
    fun generateCodeVerifier(lengthBytes: Int = 32): String {
        val bytes = ByteArray(lengthBytes.coerceIn(32, 96))
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun computeS256Challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun classifyDeepLink(rawUri: String): DeepLinkTarget {
        val trimmed = rawUri.trim()
        if (trimmed.isBlank()) return DeepLinkTarget.Unknown
        val lower = trimmed.lowercase()
        if (lower.endsWith(".sxt") || lower.contains(".sxt?")) {
            return DeepLinkTarget.ExtensionBundle(trimmed)
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return DeepLinkTarget.Unknown
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path.orEmpty()
        return when {
            scheme == "orpheon" && host == "pass" -> DeepLinkTarget.OrpheonPass(trimmed)
            scheme == "revera" && host == "auth-callback" -> DeepLinkTarget.LauncherAuth(scheme, trimmed)
            scheme == "de.fabiseitz.launcher" -> DeepLinkTarget.LauncherAuth(scheme, trimmed)
            scheme == "mediahub" || scheme == "revera" -> DeepLinkTarget.MediaHub(trimmed, "/$host$path".replace("//", "/"))
            scheme == "hermes" || scheme == "hermeslink" -> DeepLinkTarget.Hermes(trimmed, "/$host$path".replace("//", "/"))
            scheme in setOf("http", "https") && host.endsWith("spotify.com") -> DeepLinkTarget.ExternalMusicShare("spotify", trimmed)
            scheme in setOf("http", "https") && host == "music.youtube.com" -> DeepLinkTarget.ExternalMusicShare("ytmusic", trimmed)
            else -> DeepLinkTarget.Unknown
        }
    }
}
