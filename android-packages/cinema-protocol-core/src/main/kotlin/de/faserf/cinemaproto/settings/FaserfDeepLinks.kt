// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.settings

import de.faserf.cinemaproto.common.encodeQueryParam
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Playback launch mode carried in `faserf-app://` deep links.
 */
enum class DeepLinkPlayMode(val wireName: String) {
    DEFAULT("default"),
    NEXT("next"),
    SHUFFLE("shuffle"),
    ;

    companion object {
        fun fromWire(value: String?): DeepLinkPlayMode =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * Typed deep-link targets for `faserf-app://cinema/open|play|live`,
 * `faserf-app://music/open|play`, and `faserf-app://store[/<tab>]`.
 */
sealed class FaserfDeepLink {
    abstract val profile: String?
    abstract val serverId: String?

    data class CinemaOpen(
        val itemId: String? = null,
        val tmdbId: String? = null,
        val tvdbId: String? = null,
        val imdbId: String? = null,
        override val profile: String? = null,
        override val serverId: String? = null,
    ) : FaserfDeepLink()

    data class CinemaPlay(
        val itemId: String? = null,
        val tmdbId: String? = null,
        val tvdbId: String? = null,
        val imdbId: String? = null,
        val mode: DeepLinkPlayMode = DeepLinkPlayMode.DEFAULT,
        val startMs: Long? = null,
        override val profile: String? = null,
        override val serverId: String? = null,
    ) : FaserfDeepLink()

    data class CinemaLive(
        val channelId: String? = null,
        val channelNumber: String? = null,
        override val profile: String? = null,
        override val serverId: String? = null,
    ) : FaserfDeepLink()

    data class MusicOpen(
        val itemId: String? = null,
        override val profile: String? = null,
        override val serverId: String? = null,
    ) : FaserfDeepLink()

    data class MusicPlay(
        val itemId: String? = null,
        val mode: DeepLinkPlayMode = DeepLinkPlayMode.DEFAULT,
        val startMs: Long? = null,
        override val profile: String? = null,
        override val serverId: String? = null,
    ) : FaserfDeepLink()

    data class Store(
        val tab: String? = null,
        val pluginSlug: String? = null,
        val audioId: String? = null,
        val installRepoUrl: String? = null,
    ) : FaserfDeepLink() {
        override val profile: String? = null
        override val serverId: String? = null
    }

    data class VideoPlay(
        val videoId: String,
        val startMs: Long = 0L,
    ) : FaserfDeepLink() {
        override val profile: String? = null
        override val serverId: String? = null
    }
}

data class ExternalJellyfinIntentSpec(
    val packageName: String,
    val dataUri: String,
    val itemId: String,
    val startMs: Long = 0L,
    val stringExtras: Map<String, String> = emptyMap(),
)

/**
 * Pure JVM parser and builder for `faserf-app://` Cinema, Music, Video, and Store deep links.
 */
object FaserfDeepLinks {
    const val SCHEME = "faserf-app"
    val ACCEPTED_SCHEMES: Set<String> = setOf(SCHEME, "cevlon", "smarthome-launcher")

    fun parse(rawUri: String?): FaserfDeepLink? {
        if (rawUri.isNullOrBlank()) return null
        val uri = try {
            URI(rawUri.trim())
        } catch (_: IllegalArgumentException) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme !in ACCEPTED_SCHEMES) return null
        val host = uri.host?.lowercase() ?: return null
        val segments = uri.path.orEmpty().trim('/').split('/').filter { it.isNotEmpty() }
        val params = parseQuery(uri.rawQuery)

        if (host == "store" || host == "plugins") {
            val first = segments.firstOrNull()?.lowercase().orEmpty()
            val installRepo = (params["install_repo"] ?: params["repo"] ?: params["url"])
                ?.takeIf { first == "install-repo" || first == "install_repo" || params.containsKey("install_repo") }
            if (!installRepo.isNullOrBlank()) {
                return FaserfDeepLink.Store(tab = "github", installRepoUrl = installRepo.trim())
            }
            val pluginSlug = (params["plugin"] ?: params["slug"])?.trim()?.ifEmpty { null }
                ?: if (first == "plugin" || first == "plugins") segments.getOrNull(1)?.trim()?.ifEmpty { null } else null
            if (!pluginSlug.isNullOrBlank()) {
                return FaserfDeepLink.Store(tab = "official", pluginSlug = pluginSlug)
            }
            if (first == "audio" || first == "audio_extensions") {
                val audioId = segments.getOrNull(1)?.trim()?.ifEmpty { null } ?: params["id"]?.trim()?.ifEmpty { null }
                return FaserfDeepLink.Store(tab = "audio_extensions", audioId = audioId)
            }
            val tab = (params["tab"] ?: segments.firstOrNull())?.trim()?.lowercase()?.ifEmpty { null }
            return FaserfDeepLink.Store(tab = tab)
        }

        val action = segments.firstOrNull()?.lowercase() ?: return null
        val trailingId = segments.getOrNull(1)

        val itemId = params["id"] ?: trailingId
        val profile = params["profile"]
        val serverId = params["server"]
        val tmdb = params["tmdb"]
        val tvdb = params["tvdb"]
        val imdb = params["imdb"]
        val mode = DeepLinkPlayMode.fromWire(params["mode"])
        val startMs = params["startMs"]?.toLongOrNull()?.takeIf { it >= 0L }

        return when (host) {
            "cinema" -> when (action) {
                "open" -> FaserfDeepLink.CinemaOpen(itemId, tmdb, tvdb, imdb, profile, serverId)
                "play" -> FaserfDeepLink.CinemaPlay(itemId, tmdb, tvdb, imdb, mode, startMs, profile, serverId)
                "live" -> FaserfDeepLink.CinemaLive(
                    channelId = params["channel"] ?: itemId,
                    channelNumber = params["number"],
                    profile = profile,
                    serverId = serverId,
                )
                else -> null
            }
            "music" -> when (action) {
                "open" -> FaserfDeepLink.MusicOpen(itemId, profile, serverId)
                "play" -> FaserfDeepLink.MusicPlay(itemId, mode, startMs, profile, serverId)
                else -> null
            }
            "video" -> when (action) {
                "play" -> {
                    val vid = (params["videoId"] ?: itemId)?.trim()?.ifEmpty { null }
                    vid?.let { FaserfDeepLink.VideoPlay(videoId = it, startMs = startMs ?: 0L) }
                }
                else -> null
            }
            else -> null
        }
    }

    /**
     * Builds an item-specific deep-link spec for external Jellyfin clients
     * (`org.jellyfin.androidtv`, `org.jellyfin.mobile`, `dev.jdtech.jellyfin`, `io.streamyfin`).
     */
    fun buildExternalJellyfinItemSpec(
        clientPackage: String,
        serverUrl: String,
        itemId: String,
        startMs: Long = 0L,
    ): ExternalJellyfinIntentSpec {
        val pkg = clientPackage.trim().ifBlank { "org.jellyfin.androidtv" }
        val cleanBase = serverUrl.trim().trimEnd('/')
        val cleanId = itemId.trim()
        val startTicks = startMs.coerceAtLeast(0L) * 10_000L
        val uri = when {
            pkg == "dev.jdtech.jellyfin" -> "findroid://item/$cleanId"
            pkg == "io.streamyfin" -> "streamyfin://item/$cleanId"
            cleanBase.isNotEmpty() -> "$cleanBase/web/index.html#!/details?id=${encodeQueryParam(cleanId)}"
            else -> "jellyfin://item/${encodeQueryParam(cleanId)}"
        }
        val extras = buildMap {
            put("ItemId", cleanId)
            put("item_id", cleanId)
            if (cleanBase.isNotEmpty()) put("server_url", cleanBase)
            if (startTicks > 0L) put("StartPositionTicks", startTicks.toString())
        }
        return ExternalJellyfinIntentSpec(
            packageName = pkg,
            dataUri = uri,
            itemId = cleanId,
            startMs = startMs.coerceAtLeast(0L),
            stringExtras = extras,
        )
    }

    fun build(link: FaserfDeepLink): String {
        val (host, action, params) = when (link) {
            is FaserfDeepLink.CinemaOpen -> Triple(
                "cinema",
                "open",
                buildMap<String, String?> {
                    put("id", link.itemId)
                    put("tmdb", link.tmdbId)
                    put("tvdb", link.tvdbId)
                    put("imdb", link.imdbId)
                    put("profile", link.profile)
                    put("server", link.serverId)
                },
            )
            is FaserfDeepLink.CinemaPlay -> Triple(
                "cinema",
                "play",
                buildMap<String, String?> {
                    put("id", link.itemId)
                    put("tmdb", link.tmdbId)
                    put("tvdb", link.tvdbId)
                    put("imdb", link.imdbId)
                    put("mode", link.mode.wireName.takeIf { link.mode != DeepLinkPlayMode.DEFAULT })
                    put("startMs", link.startMs?.toString())
                    put("profile", link.profile)
                    put("server", link.serverId)
                },
            )
            is FaserfDeepLink.CinemaLive -> Triple(
                "cinema",
                "live",
                buildMap<String, String?> {
                    put("channel", link.channelId)
                    put("number", link.channelNumber)
                    put("profile", link.profile)
                    put("server", link.serverId)
                },
            )
            is FaserfDeepLink.MusicOpen -> Triple(
                "music",
                "open",
                buildMap<String, String?> {
                    put("id", link.itemId)
                    put("profile", link.profile)
                    put("server", link.serverId)
                },
            )
            is FaserfDeepLink.MusicPlay -> Triple(
                "music",
                "play",
                buildMap<String, String?> {
                    put("id", link.itemId)
                    put("mode", link.mode.wireName.takeIf { link.mode != DeepLinkPlayMode.DEFAULT })
                    put("startMs", link.startMs?.toString())
                    put("profile", link.profile)
                    put("server", link.serverId)
                },
            )
            is FaserfDeepLink.Store -> {
                val tab = link.tab?.trim()?.lowercase()?.ifEmpty { null }
                return if (tab != null) "$SCHEME://store/${encodeQueryParam(tab)}" else "$SCHEME://store"
            }
            is FaserfDeepLink.VideoPlay -> Triple(
                "video",
                "play",
                buildMap<String, String?> {
                    put("videoId", link.videoId)
                    put("startMs", link.startMs.takeIf { it > 0L }?.toString())
                },
            )
        }
        val query = params.entries
            .filter { !it.value.isNullOrBlank() }
            .joinToString("&") { "${encodeQueryParam(it.key)}=${encodeQueryParam(it.value!!)}" }
        return if (query.isEmpty()) "$SCHEME://$host/$action" else "$SCHEME://$host/$action?$query"
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val value = if (idx >= 0) pair.substring(idx + 1) else ""
            val decodedKey = URLDecoder.decode(key, StandardCharsets.UTF_8.name()).trim()
            val decodedValue = URLDecoder.decode(value, StandardCharsets.UTF_8.name()).trim()
            if (decodedKey.isNotEmpty() && decodedValue.isNotEmpty()) {
                result[decodedKey] = decodedValue
            }
        }
        return result
    }
}
