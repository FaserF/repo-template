// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject

/** Single git-derived changelog entry for a Plugin Standard v2.0 package. */
data class PluginChangelogEntry(
    val date: String,
    val sha: String,
    val shortSha: String,
    val subject: String,
    val type: String = "change",
    val commitUrl: String = "",
)

/** Canonical Marketplace metadata loaded from `plugins/changelog-cache.json` (schema v2.0). */
data class PluginCatalogMeta(
    val updatedAt: String = "",
    val createdAt: String = "",
    val commitCount: Int = 0,
    val storeUrl: String = "",
    val docsUrl: String = "",
    val sourceUrl: String = "",
    val issuesUrl: String = "",
    val myUrl: String = "",
    val appLink: String = "",
    val changelog: List<PluginChangelogEntry> = emptyList(),
)

/** Shared parser and fallback URL builder for `plugins/changelog-cache.json` across Android & Desktop. */
object PluginChangelogCache {
    const val DEFAULT_SITE_URL = "https://faserf.github.io/smarthome-launcher"
    const val DEFAULT_REPO_URL = "https://github.com/FaserF/smarthome-launcher"
    const val DEFAULT_APP_SCHEME = "faserf-app"

    fun parse(json: String): Map<String, PluginCatalogMeta> = runCatching {
        val root = JSONObject(json)
        val pluginsObj = root.optJSONObject("plugins") ?: return@runCatching emptyMap()
        val out = LinkedHashMap<String, PluginCatalogMeta>()
        val keys = pluginsObj.keys()
        while (keys.hasNext()) {
            val slug = keys.next()
            val obj = pluginsObj.optJSONObject(slug) ?: continue
            val entriesArr = obj.optJSONArray("changelog") ?: JSONArray()
            val changelog = buildList {
                for (i in 0 until entriesArr.length()) {
                    val item = entriesArr.optJSONObject(i) ?: continue
                    val subject = item.optString("subject").trim()
                    val date = item.optString("date").trim()
                    if (subject.isEmpty() || date.isEmpty()) continue
                    add(
                        PluginChangelogEntry(
                            date = date,
                            sha = item.optString("sha").trim(),
                            shortSha = item.optString("short_sha").trim(),
                            subject = subject,
                            type = item.optString("type", "change").trim().ifEmpty { "change" },
                            commitUrl = item.optString("commit_url").trim(),
                        ),
                    )
                }
            }
            val storeUrl = obj.optString("store_url").trim()
            out[slug] = PluginCatalogMeta(
                updatedAt = obj.optString("updated_at").trim(),
                createdAt = obj.optString("created_at").trim(),
                commitCount = obj.optInt("commit_count", changelog.size),
                storeUrl = storeUrl,
                docsUrl = obj.optString("docs_url").trim().ifEmpty { storeUrl },
                sourceUrl = obj.optString("source_url").trim(),
                issuesUrl = obj.optString("issues_url").trim(),
                myUrl = obj.optString("my_url").trim(),
                appLink = obj.optString("app_link").trim(),
                changelog = changelog,
            )
        }
        out
    }.getOrDefault(emptyMap())

    fun fallbackFor(
        slug: String,
        repoUrl: String = DEFAULT_REPO_URL,
        siteUrl: String = DEFAULT_SITE_URL,
        appScheme: String = DEFAULT_APP_SCHEME,
    ): PluginCatalogMeta {
        val cleanRepo = repoUrl.ifBlank { DEFAULT_REPO_URL }.trimEnd('/')
        val cleanSite = siteUrl.ifBlank { DEFAULT_SITE_URL }.trimEnd('/')
        val storePage = "$cleanSite/store/$slug/"
        return PluginCatalogMeta(
            storeUrl = storePage,
            docsUrl = storePage,
            sourceUrl = "$cleanRepo/tree/main/plugins/$slug",
            issuesUrl = "$cleanRepo/issues/new?title=%5BPlugin%3A+$slug%5D+&labels=plugin",
            myUrl = "$cleanSite/my/?redirect=plugin&slug=$slug",
            appLink = "$appScheme://store/plugin/$slug",
        )
    }
}
