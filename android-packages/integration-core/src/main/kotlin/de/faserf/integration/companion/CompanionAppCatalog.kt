// SPDX-License-Identifier: MIT
package de.faserf.integration.companion

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Centralized catalog of 18 modular companion app integrations.
 * Pure Kotlin (no Android framework dependency) for fast JVM testing and reuse.
 * Contains zero private/personal domains; PWA instances resolve dynamically from user config.
 */
object CompanionAppCatalog {
    val specs: List<CompanionAppSpec> = listOf(
        CompanionAppSpec(
            id = "ares", displayName = "Ares (Hermes)", category = CompanionCategory.AI_AGENT,
            packageCandidates = listOf("com.hermesagent.hermes_android"), iconKey = "ai",
            installUrl = "https://github.com/rusty4444/ares/releases",
            quickActions = listOf(
                CompanionAction("ares_quick_chat", "Quick Chat", "Open Hermes agent chat", "chat", intentAction = "com.hermesagent.hermes_android.ACTION_QUICK_CHAT"),
                CompanionAction("ares_voice", "Voice / Ask", "Send a quick prompt to Hermes", "mic", intentAction = "android.intent.action.SEND"),
            ),
        ),
        CompanionAppSpec(
            id = "telegram", displayName = "Telegram", category = CompanionCategory.MESSAGING,
            packageCandidates = listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram", "tw.nekomimi.nekogram"),
            iconKey = "chat",
            quickActions = listOf(
                CompanionAction("tg_saved", "Saved Messages", "Jump to personal cloud notes", "bookmark", deepLinkUri = "tg://resolve?domain=saved"),
                CompanionAction("tg_new", "New Chat", "Start a Telegram conversation", "chat", deepLinkUri = "tg://msg"),
            ),
        ),
        CompanionAppSpec(
            id = "whatsapp", displayName = "WhatsApp", category = CompanionCategory.MESSAGING,
            packageCandidates = listOf("com.whatsapp", "com.whatsapp.w4b"), iconKey = "chat",
            quickActions = listOf(
                CompanionAction("wa_chats", "Open Chats", "Jump straight to conversations", "chat", deepLinkUri = "https://wa.me/"),
                CompanionAction("wa_new", "New Message", "Compose a WhatsApp message", "send", intentAction = "android.intent.action.SEND"),
            ),
        ),
        CompanionAppSpec(
            id = "youtube", displayName = "YouTube", category = CompanionCategory.MEDIA,
            packageCandidates = listOf(
                "org.smarttube.stable", "org.smarttube.beta",
                "app.revanced.android.youtube", "app.rvx.android.youtube", "app.morphe.android.youtube",
                "com.google.android.youtube.tv", "com.google.android.youtube",
            ),
            iconKey = "video", searchUriTemplate = "https://www.youtube.com/results?search_query={q}",
            quickActions = listOf(
                CompanionAction("yt_subs", "Subscriptions", "Latest videos from your channels", "video", deepLinkUri = "https://www.youtube.com/feed/subscriptions"),
                CompanionAction("yt_search", "Search YouTube", "Open YouTube search feed", "search", deepLinkUri = "https://www.youtube.com/results?search_query="),
            ),
        ),
        CompanionAppSpec(
            id = "yt_music", displayName = "YouTube Music", category = CompanionCategory.MEDIA,
            packageCandidates = listOf(
                "app.revanced.android.apps.youtube.music", "app.rvx.android.apps.youtube.music",
                "app.morphe.android.apps.youtube.music", "com.google.android.youtube.tvmusic", "com.google.android.apps.youtube.music",
            ),
            iconKey = "music", searchUriTemplate = "https://music.youtube.com/search?q={q}",
            quickActions = listOf(
                CompanionAction("ytm_music_hub", "Open Music Hub", "Unified launcher playback & queue", "music", internalRoute = "music_hub"),
                CompanionAction("ytm_mix", "Play Mix", "Launch YouTube Music library", "play", deepLinkUri = "https://music.youtube.com/"),
            ),
        ),
        CompanionAppSpec(
            id = "antigravity", displayName = "Antigravity", category = CompanionCategory.AI_AGENT,
            packageCandidates = listOf("com.google.antigravity"), iconKey = "bolt",
            quickActions = listOf(
                CompanionAction("agy_ha_app", "Open Hybrid App", "Native HA KPIs & Ingress Web UI", "bolt", internalRoute = "ha_app:antigravity"),
                CompanionAction("agy_fleet", "Fleet Status", "Inspect active agents & tasks", "bolt", internalRoute = "antigravity_fleet"),
                CompanionAction("agy_open", "Open App", "Launch Antigravity companion", "open"),
            ),
        ),
        CompanionAppSpec(
            id = "bitwarden", displayName = "Bitwarden", category = CompanionCategory.SECURITY,
            packageCandidates = listOf("com.x8bit.bitwarden"), iconKey = "security",
            quickActions = listOf(
                CompanionAction("bw_vault", "Open Vault", "Browse logins, passkeys & notes", "security"),
                CompanionAction("bw_autofill", "Autofill Settings", "Configure system autofill provider", "key", intentAction = "android.settings.REQUEST_SET_AUTOFILL_SERVICE"),
            ),
        ),
        CompanionAppSpec(
            id = "google_calendar", displayName = "Google Calendar", category = CompanionCategory.PRODUCTIVITY,
            packageCandidates = listOf("com.google.android.calendar"), iconKey = "calendar",
            quickActions = listOf(
                CompanionAction("gcal_new", "New Event", "Create a calendar appointment", "add", intentAction = "android.intent.action.INSERT", deepLinkUri = "content://com.android.calendar/events"),
                CompanionAction("gcal_today", "Today's Schedule", "Open today in Calendar", "calendar", deepLinkUri = "content://com.android.calendar/time/"),
            ),
        ),
        CompanionAppSpec(
            id = "google_clock", displayName = "Google Clock", category = CompanionCategory.PRODUCTIVITY,
            packageCandidates = listOf("com.google.android.deskclock", "com.android.deskclock"), iconKey = "clock",
            quickActions = listOf(
                CompanionAction("gclock_alarm", "Set Alarm", "Create a new alarm", "alarm", intentAction = "android.intent.action.SET_ALARM"),
                CompanionAction("gclock_timer", "Set Timer", "Start a quick countdown timer", "timer", intentAction = "android.intent.action.SET_TIMER"),
                CompanionAction("gclock_show_alarms", "Show Alarms", "View & toggle saved alarms", "clock", intentAction = "android.intent.action.SHOW_ALARMS"),
            ),
        ),
        CompanionAppSpec(
            id = "google_files", displayName = "Google Files", category = CompanionCategory.PRODUCTIVITY,
            packageCandidates = listOf("com.google.android.apps.nbu.files"), iconKey = "folder",
            quickActions = listOf(
                CompanionAction("gfiles_downloads", "Downloads", "Browse recent downloaded files", "download", intentAction = "android.intent.action.VIEW_DOWNLOADS"),
                CompanionAction("gfiles_storage", "Storage Clean", "Inspect device storage usage", "storage", intentAction = "android.settings.INTERNAL_STORAGE_SETTINGS"),
            ),
        ),
        CompanionAppSpec(
            id = "google_gemini", displayName = "Google Gemini", category = CompanionCategory.AI_AGENT,
            packageCandidates = listOf("com.google.android.apps.bard", "com.google.android.googlequicksearchbox"),
            iconKey = "ai", searchUriTemplate = "https://www.google.com/search?udm=50&q={q}",
            quickActions = listOf(
                CompanionAction("gemini_ask", "Ask Gemini", "Start an AI conversation", "ai", deepLinkUri = "https://www.google.com/search?udm=50"),
                CompanionAction("gemini_voice", "Voice Assistant", "Trigger hands-free voice prompt", "mic", intentAction = "android.intent.action.VOICE_COMMAND"),
            ),
        ),
        CompanionAppSpec(
            id = "google_news", displayName = "Google News", category = CompanionCategory.NEWS_DEALS,
            packageCandidates = listOf("com.google.android.apps.magazines"),
            iconKey = "news", searchUriTemplate = "https://news.google.com/search?q={q}",
            quickActions = listOf(
                CompanionAction("gnews_headlines", "Top Headlines", "Read today's briefing", "news", deepLinkUri = "https://news.google.com/"),
            ),
        ),
        CompanionAppSpec(
            id = "google_maps", displayName = "Google Maps", category = CompanionCategory.PRODUCTIVITY,
            packageCandidates = listOf("com.google.android.apps.maps"),
            iconKey = "map", searchUriTemplate = "geo:0,0?q={q}",
            quickActions = listOf(
                CompanionAction("gmaps_home", "Navigate Home", "Start turn-by-turn route home", "navigation", deepLinkUri = "google.navigation:q=Home"),
                CompanionAction("gmaps_food", "Nearby Food", "Find open restaurants nearby", "map", deepLinkUri = "geo:0,0?q=restaurants"),
            ),
        ),
        CompanionAppSpec(
            id = "mydealz", displayName = "mydealz", category = CompanionCategory.NEWS_DEALS,
            packageCandidates = listOf("com.tippingcanoe.mydealz"),
            iconKey = "tag", searchUriTemplate = "https://www.mydealz.de/search?q={q}",
            quickActions = listOf(
                CompanionAction("mydealz_hot", "Hot Deals", "Top-voted offers right now", "tag", deepLinkUri = "https://www.mydealz.de/hot"),
                CompanionAction("mydealz_new", "New Deals", "Latest community submissions", "sparkles", deepLinkUri = "https://www.mydealz.de/new"),
            ),
        ),
        CompanionAppSpec(
            id = "reddit", displayName = "Reddit", category = CompanionCategory.NEWS_DEALS,
            packageCandidates = listOf("app.revanced.android.reddit", "com.reddit.frontpage", "ml.docilealligator.infinityforreddit"),
            iconKey = "forum", searchUriTemplate = "https://www.reddit.com/search/?q={q}",
            quickActions = listOf(
                CompanionAction("reddit_popular", "Popular", "Browse r/popular feed", "forum", deepLinkUri = "https://www.reddit.com/r/popular/"),
                CompanionAction("reddit_saved", "Saved", "Open your saved posts", "bookmark", deepLinkUri = "https://www.reddit.com/user/me/saved/"),
            ),
        ),
        CompanionAppSpec(
            id = "shielddns_pwa", displayName = "ShieldDNS", category = CompanionCategory.NETWORK,
            packageCandidates = emptyList(), iconKey = "dns", isPwa = true,
            pwaKeywords = listOf("shielddns", "shield-dns", "shield dns"),
            quickActions = listOf(
                CompanionAction("shielddns_logs", "Query Log", "Inspect live DNS queries & blocks", "dns", pwaPath = "/logs"),
                CompanionAction("shielddns_blocklists", "Blocklists", "Manage DNS filtering rules", "security", pwaPath = "/blocklists"),
                CompanionAction("shielddns_pdns", "Private DNS Toggle", "Switch system Private DNS mode", "toggle", internalRoute = "private_dns"),
            ),
        ),
        CompanionAppSpec(
            id = "aegisbot_pwa", displayName = "AegisBot", category = CompanionCategory.SECURITY,
            packageCandidates = emptyList(), iconKey = "shield", isPwa = true,
            pwaKeywords = listOf("aegisbot", "aegis-bot", "aegis bot"),
            quickActions = listOf(
                CompanionAction("aegis_dashboard", "Dashboard", "Open AegisBot control center", "shield", pwaPath = "/"),
                CompanionAction("aegis_alerts", "Active Alerts", "Review active security alerts", "alert", pwaPath = "/alerts"),
                CompanionAction("aegis_logs", "Logs", "Inspect recent bot events", "logs", pwaPath = "/logs"),
            ),
        ),
        CompanionAppSpec(
            id = "home_assistant", displayName = "Home Assistant", category = CompanionCategory.SMART_HOME,
            packageCandidates = listOf("io.homeassistant.companion.android"), iconKey = "home",
            quickActions = listOf(
                CompanionAction("ha_controls", "Smart Home Controls", "Quick lights, rooms & climate", "home", internalRoute = "smart_home"),
                CompanionAction("ha_mute_location", "Mute Location Warning", "Configure persistent notification rule", "mute", internalRoute = "notif_blocker_ha"),
                CompanionAction("ha_open", "Open HA App", "Launch official Home Assistant", "open"),
            ),
        ),
        CompanionAppSpec(
            id = "finance_hub", displayName = "Finance Hub", category = CompanionCategory.PRODUCTIVITY,
            packageCandidates = emptyList(), iconKey = "tag",
            quickActions = listOf(
                CompanionAction("fh_open", "Open Finance Hub", "Native KPIs & HA panel", "tag", internalRoute = "ha_app:finance_hub"),
            ),
        ),
        CompanionAppSpec(
            id = "drillisch", displayName = "Drillisch", category = CompanionCategory.NETWORK,
            packageCandidates = emptyList(), iconKey = "dns",
            quickActions = listOf(
                CompanionAction("drillisch_open", "Data & Tariff", "Live mobile data & billing cycle", "dns", internalRoute = "ha_app:drillisch"),
            ),
        ),
        CompanionAppSpec(
            id = "wikijs_pwa", displayName = "Wiki.js", category = CompanionCategory.PRODUCTIVITY,
            packageCandidates = emptyList(), iconKey = "news", isPwa = true,
            pwaKeywords = listOf("wikijs", "wiki.js", "wiki"),
            quickActions = listOf(
                CompanionAction("wiki_home", "Open Wiki", "Browse documentation", "news", pwaPath = "/"),
                CompanionAction("wiki_new", "New Page", "Create a new wiki page", "add", pwaPath = "/e/new"),
                CompanionAction("wiki_ha", "HA Overview", "Optional HA metrics", "bolt", internalRoute = "ha_app:wikijs_pwa"),
            ),
        ),
        CompanionAppSpec(
            id = "paperless_pwa", displayName = "Paperless", category = CompanionCategory.PRODUCTIVITY,
            packageCandidates = emptyList(), iconKey = "folder", isPwa = true,
            pwaKeywords = listOf("paperless", "paperless-ngx"),
            quickActions = listOf(
                CompanionAction("pl_docs", "Documents", "Browse archived documents", "folder", pwaPath = "/documents"),
                CompanionAction("pl_upload", "Upload / Inbox", "Review incoming scans", "download", pwaPath = "/documents?tags__id__all="),
                CompanionAction("pl_ha", "HA Counters", "Live inbox & document KPIs", "bolt", internalRoute = "ha_app:paperless_pwa"),
            ),
        ),
        CompanionAppSpec(
            id = "komodo_pwa", displayName = "Komodo", category = CompanionCategory.SECURITY,
            packageCandidates = emptyList(), iconKey = "shield", isPwa = true,
            pwaKeywords = listOf("komodo"),
            quickActions = listOf(
                CompanionAction("komodo_stacks", "Stacks", "Inspect Docker stacks", "shield", pwaPath = "/stacks"),
                CompanionAction("komodo_servers", "Servers", "Monitor fleet nodes", "dns", pwaPath = "/servers"),
                CompanionAction("komodo_ha", "HA Overview", "Live stack & alert KPIs", "bolt", internalRoute = "ha_app:komodo_pwa"),
            ),
        ),
        CompanionAppSpec(
            id = "omniroute_pwa", displayName = "OmniRoute", category = CompanionCategory.AI_AGENT,
            packageCandidates = emptyList(), iconKey = "ai", isPwa = true,
            pwaKeywords = listOf("omniroute", "omni-route"),
            quickActions = listOf(
                CompanionAction("omni_dash", "Dashboard", "Open LLM routing dashboard", "ai", pwaPath = "/dashboard"),
                CompanionAction("omni_models", "Models & Logs", "Inspect active routes & logs", "logs", pwaPath = "/logs"),
                CompanionAction("omni_ha", "HA Metrics", "Live quota & latency KPIs", "bolt", internalRoute = "ha_app:omniroute_pwa"),
            ),
        ),
    )

    fun findById(id: String): CompanionAppSpec? = specs.firstOrNull { it.id == id }

    fun findByPackage(packageName: String): CompanionAppSpec? =
        if (packageName.isBlank()) null
        else specs.firstOrNull { packageName in it.packageCandidates }

    fun findByPwa(pwaId: String, name: String, url: String = ""): CompanionAppSpec? {
        val haystack = "$pwaId $name $url".lowercase()
        return specs.firstOrNull { spec ->
            spec.isPwa && spec.pwaKeywords.any { kw -> kw.isNotBlank() && haystack.contains(kw.lowercase()) }
        }
    }

    fun searchCapableSpecs(): List<CompanionAppSpec> =
        specs.filter { !it.searchUriTemplate.isNullOrBlank() }

    fun buildSearchUri(spec: CompanionAppSpec, query: String): String? {
        val template = spec.searchUriTemplate?.takeIf { it.isNotBlank() } ?: return null
        val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        return template.replace("{q}", encoded)
    }
}
