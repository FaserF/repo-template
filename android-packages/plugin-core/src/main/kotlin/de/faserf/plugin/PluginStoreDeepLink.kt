// SPDX-License-Identifier: MIT
package de.faserf.plugin

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Canonical parsed target for `faserf-app://store/...` and `web+smarthome://store/...` links. */
sealed interface PluginStoreTarget {
    data class Overview(val tab: String? = null, val appId: String? = null) : PluginStoreTarget
    data class PluginDetail(val slug: String) : PluginStoreTarget
    data class AudioExtension(val id: String) : PluginStoreTarget
    data class InstallRepo(val repoUrl: String) : PluginStoreTarget
}

/** Shared parser & URL builder for Plugin Store deep links (canonical `faserf-app://` only). */
object PluginStoreDeepLink {
    const val CANONICAL_SCHEME = "faserf-app"
    const val PWA_PROTOCOL = "web+smarthome"
    const val DEFAULT_SITE_URL = "https://faserf.github.io/smarthome-launcher"

    private val STORE_HOSTS = setOf("store", "plugins", "plugin_store")
    private val TAB_NAMES = setOf("official", "audio", "audio_extensions", "github", "github_plugins", "studio", "ai_studio", "apps")

    fun parse(rawUri: String?): PluginStoreTarget? {
        if (rawUri.isNullOrBlank()) return null
        val uri = runCatching { URI(rawUri.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != CANONICAL_SCHEME && scheme != PWA_PROTOCOL) return null
        val host = uri.host?.lowercase().orEmpty()
        if (host !in STORE_HOSTS) return null

        val segs = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        val first = segs.firstOrNull()?.lowercase().orEmpty()
        val query = parseQuery(uri.rawQuery.orEmpty())

        val installRepo = query["install_repo"]
            ?: (query["repo"] ?: query["url"])?.takeIf { first == "install-repo" || first == "install_repo" }
        if (!installRepo.isNullOrBlank()) {
            val normalized = normalizeGitHubRepoUrl(installRepo)
            if (normalized != null) return PluginStoreTarget.InstallRepo(normalized)
        }

        val pluginSlug = query["plugin"]?.takeIf { it.isNotBlank() }
            ?: query["slug"]?.takeIf { it.isNotBlank() }
            ?: when {
                first == "plugin" || first == "plugins" -> segs.getOrNull(1)?.takeIf { it.isNotBlank() }
                host == "plugins" && first.isNotEmpty() && first !in TAB_NAMES -> segs.firstOrNull()
                else -> null
            }
        if (!pluginSlug.isNullOrBlank()) return PluginStoreTarget.PluginDetail(pluginSlug)

        if (first == "audio" || first == "audio_extensions") {
            val audioId = segs.getOrNull(1)?.takeIf { it.isNotBlank() } ?: query["id"]?.takeIf { it.isNotBlank() }
            return if (audioId != null) PluginStoreTarget.AudioExtension(audioId)
            else PluginStoreTarget.Overview(tab = "audio_extensions")
        }

        val appId = query["id"]?.takeIf { it.isNotBlank() }
            ?: if (first == "app") segs.getOrNull(1)?.takeIf { it.isNotBlank() } else null
        val tab = when {
            appId != null || first == "app" || first == "apps" -> "apps"
            first.isNotEmpty() -> first
            else -> query["tab"]?.takeIf { it.isNotBlank() }
        }
        return PluginStoreTarget.Overview(tab = tab, appId = appId)
    }

    fun normalizeGitHubRepoUrl(raw: String): String? {
        val trimmed = raw.trim().removeSuffix(".git").trimEnd('/')
        if (trimmed.isEmpty()) return null
        val shortMatch = Regex("""^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$""").matches(trimmed)
        if (shortMatch) return "https://github.com/$trimmed"
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        return if (uri.scheme?.lowercase() in setOf("https", "http") && !uri.host.isNullOrBlank()) trimmed else null
    }

    fun buildAppLink(target: PluginStoreTarget, scheme: String = CANONICAL_SCHEME): String = when (target) {
        is PluginStoreTarget.PluginDetail -> "$scheme://store/plugin/${enc(target.slug)}"
        is PluginStoreTarget.AudioExtension -> "$scheme://store/audio/${enc(target.id)}"
        is PluginStoreTarget.InstallRepo -> "$scheme://store/install-repo?url=${enc(target.repoUrl)}"
        is PluginStoreTarget.Overview -> when {
            !target.appId.isNullOrBlank() -> "$scheme://store/app/${enc(target.appId)}"
            !target.tab.isNullOrBlank() -> "$scheme://store/${enc(target.tab)}"
            else -> "$scheme://store"
        }
    }

    fun buildMyUrl(target: PluginStoreTarget, siteUrl: String = DEFAULT_SITE_URL): String {
        val base = siteUrl.trimEnd('/')
        return when (target) {
            is PluginStoreTarget.PluginDetail -> "$base/my/?redirect=plugin&slug=${enc(target.slug)}"
            is PluginStoreTarget.AudioExtension -> "$base/my/?redirect=audio&id=${enc(target.id)}"
            is PluginStoreTarget.InstallRepo -> "$base/my/?redirect=install_repo&url=${enc(target.repoUrl)}"
            is PluginStoreTarget.Overview ->
                if (!target.tab.isNullOrBlank()) "$base/my/?redirect=store&tab=${enc(target.tab)}"
                else "$base/my/?redirect=store"
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    private fun parseQuery(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        return rawQuery.split('&').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null
            else {
                val k = runCatching { URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8) }.getOrDefault(part.substring(0, eq))
                val v = runCatching { URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8) }.getOrDefault(part.substring(eq + 1))
                k.lowercase() to v
            }
        }.toMap()
    }
}
