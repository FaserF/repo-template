// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import okhttp3.Request

/**
 * Shared Jellyfin 12.x-compatible auth header helper.
 * Sends BOTH `Authorization: MediaBrowser Client=..., Token="..."` (required by Jellyfin 12.4+)
 * and `X-Emby-Token` (legacy Emby/Jellyfin 10.x compatibility).
 */
object JellyfinAuthHeaders {
    fun buildMediaBrowserHeader(
        token: String,
        client: String = "Cevlon",
        device: String = "Cevlon",
        deviceId: String = "cevlon-launcher",
        version: String = "1.0",
    ): String {
        val clean = token.trim()
        return "MediaBrowser Client=\"$client\", Device=\"$device\", DeviceId=\"$deviceId\", Version=\"$version\", Token=\"$clean\""
    }

    fun map(
        token: String,
        client: String = "Cevlon",
        device: String = "Cevlon",
        deviceId: String = "cevlon-launcher",
        version: String = "1.0",
    ): Map<String, String> {
        val clean = token.trim()
        if (clean.isEmpty()) return emptyMap()
        return mapOf(
            "Authorization" to buildMediaBrowserHeader(clean, client, device, deviceId, version),
            "X-Emby-Token" to clean,
        )
    }

    fun applyTo(
        builder: Request.Builder,
        token: String,
        client: String = "Cevlon",
        device: String = "Cevlon",
        deviceId: String = "cevlon-launcher",
        version: String = "1.0",
    ): Request.Builder {
        val clean = token.trim()
        if (clean.isEmpty()) return builder
        return builder
            .header("Authorization", buildMediaBrowserHeader(clean, client, device, deviceId, version))
            .header("X-Emby-Token", clean)
    }
}

fun Request.Builder.jellyfinAuth(apiKey: String): Request.Builder =
    JellyfinAuthHeaders.applyTo(this, apiKey)
