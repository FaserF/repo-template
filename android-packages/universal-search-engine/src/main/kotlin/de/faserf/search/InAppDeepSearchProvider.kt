// SPDX-License-Identifier: MIT
package de.faserf.search

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class InAppDeepSearchTarget(
    val id: String,
    val labelEn: String,
    val labelDe: String,
    val androidPackage: String,
    val urlTemplate: String,
    val iconKey: String,
) {
    fun buildUrl(query: String): String {
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        return urlTemplate.replace("{query}", encoded)
    }

    fun label(german: Boolean): String = if (german) labelDe else labelEn
}

/**
 * Emits compact Pixel-style "Search in App" chips (YouTube, Maps, Spotify, Play Store,
 * Chrome, WhatsApp, Contacts, Gmail, Calendar) aligned with `contracts/universal-search-v1.json`.
 */
class InAppDeepSearchProvider(
    private val german: Boolean = true,
    private val installedPackagesProvider: () -> Set<String> = { emptySet() },
    private val onLaunchDeepSearch: (target: InAppDeepSearchTarget, url: String) -> Unit,
    private val minQueryLength: Int = 3,
    private val maxTargets: Int = 6,
    private val extraTargetsProvider: () -> List<InAppDeepSearchTarget> = { emptyList() },
) : UniversalSearchProvider {
    override val id: String = "in_app_deep_search"
    override val scope: SearchScope = SearchScope.GOOGLE
    override val isAsync: Boolean = false

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val q = query.cleanQuery.trim()
        if (q.length < minQueryLength || SmartCalculatorAndConverter.looksLikeMathExpression(q)) return emptyList()
        if (SmartCalculatorAndConverter.parseDirectUrl(q) != null) return emptyList()
        val installed = installedPackagesProvider()
        val combinedTargets = (DEFAULT_TARGETS + extraTargetsProvider()).distinctBy { it.id }
        val targets = if (installed.isEmpty()) {
            combinedTargets.take(maxTargets)
        } else {
            val matched = combinedTargets.filter { it.androidPackage.isBlank() || it.androidPackage in installed }
            if (matched.isNotEmpty()) matched.take(maxTargets) else combinedTargets.take(4)
        }
        return targets.mapIndexed { idx, target ->
            val url = target.buildUrl(q)
            UniversalSearchItem(
                id = "inapp:${target.id}:$q",
                kind = SearchResultKind.IN_APP_SEARCH,
                scope = SearchScope.GOOGLE,
                title = target.label(german),
                subtitle = if (german) "In ${target.label(german)} suchen: „$q“" else "Search in ${target.label(german)}: \"$q\"",
                badge = target.label(german),
                iconKey = target.iconKey,
                baseScore = 44.0 - (idx * 0.5),
                payload = target,
                onPrimaryAction = { onLaunchDeepSearch(target, url) },
            )
        }
    }

    companion object {
        val DEFAULT_TARGETS = listOf(
            InAppDeepSearchTarget("youtube", "YouTube", "YouTube", "com.google.android.youtube", "https://www.youtube.com/results?search_query={query}", "media"),
            InAppDeepSearchTarget("maps", "Google Maps", "Google Maps", "com.google.android.apps.maps", "https://www.google.com/maps/search/{query}", "map"),
            InAppDeepSearchTarget("spotify", "Spotify", "Spotify", "com.spotify.music", "https://open.spotify.com/search/{query}", "music"),
            InAppDeepSearchTarget("play_store", "Play Store", "Play Store", "com.android.vending", "https://play.google.com/store/search?q={query}&c=apps", "store"),
            InAppDeepSearchTarget("chrome", "Chrome", "Chrome", "com.android.chrome", "https://www.google.com/search?q={query}", "google"),
            InAppDeepSearchTarget("whatsapp", "WhatsApp", "WhatsApp", "com.whatsapp", "https://wa.me/?text={query}", "chat"),
            InAppDeepSearchTarget("contacts", "Contacts", "Kontakte", "com.google.android.contacts", "https://contacts.google.com/search/{query}", "person"),
            InAppDeepSearchTarget("gmail", "Gmail", "Gmail", "com.google.android.gm", "https://mail.google.com/mail/u/0/#search/{query}", "mail"),
            InAppDeepSearchTarget("calendar", "Calendar", "Kalender", "com.google.android.calendar", "https://calendar.google.com/calendar/u/0/r/search?q={query}", "calendar"),
        )
    }
}
