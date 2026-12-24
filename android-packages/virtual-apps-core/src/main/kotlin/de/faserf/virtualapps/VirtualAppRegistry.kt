// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

/**
 * Canonical registry of the Core 13 apps and 12 Hermes domain virtual apps (25 total).
 */
object VirtualAppRegistry {
    const val CORE_SETTINGS = "settings"
    const val CORE_TV_REMOTE = "tv_remote"
    const val CORE_CINEMA = "cinema"
    const val CORE_MUSIC = "music"
    const val CORE_VIDEO = "video"
    const val CORE_HERMES = "hermes"
    const val CORE_AGENTS = "agents"
    const val CORE_INTEGRATIONS = "integrations"
    const val CORE_UPDATES = "updates"
    const val CORE_STORE = "store"
    const val CORE_STREAMING_HUB = "streaming_hub"
    const val CORE_MESSAGING_HUB = "messaging_hub"
    const val CORE_GOOGLE_HOME = "google_home"

    const val HERMES_CHATS = "chats"
    const val HERMES_MONITOR = "monitor"
    const val HERMES_AGY = "agy"
    const val HERMES_AUTOMATIONS = "automations"
    const val HERMES_NEWS = "news"
    const val HERMES_CODING_FLEET = "coding_fleet"
    const val HERMES_TEAM_AGORA = "team_agora"
    const val HERMES_KNOWLEDGE_MEMORY = "knowledge_memory"
    const val HERMES_FINANCE = "finance"
    const val HERMES_GAMESEERR = "gameseerr"
    const val HERMES_SHOP_STUDIO = "shop_studio"
    const val HERMES_OMNIDESK = "omnidesk"
    const val HERMES_PWA_HOST = "pwa_host"

    val coreApps: List<VirtualAppManifest> = listOf(
        VirtualAppManifest(
            id = CORE_SETTINGS,
            virtualPackage = "de.faserf.virtual.settings",
            title = "Settings",
            subtitle = "Unified Pixel & Google TV preferences",
            category = VirtualAppCategory.CORE,
            iconKey = "settings",
            aliasClassName = "de.faserf.virtualapps.alias.SettingsAlias",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            legacyIds = listOf("central_settings"),
        ),
        VirtualAppManifest(
            id = CORE_TV_REMOTE,
            virtualPackage = "de.faserf.virtual.tvremote",
            title = "Remote Control",
            subtitle = "D-Pad, apps, files & debloat",
            category = VirtualAppCategory.CORE,
            iconKey = "tv_remote",
            aliasClassName = "de.faserf.virtualapps.alias.TvRemoteAlias",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = false,
            legacyIds = listOf("remote_devices"),
        ),
        VirtualAppManifest(
            id = CORE_CINEMA,
            virtualPackage = "de.faserf.virtual.cinema",
            title = "Cinema",
            subtitle = "Movies, series, Live TV & requests",
            category = VirtualAppCategory.CORE,
            iconKey = "cinema",
            aliasClassName = "de.faserf.virtualapps.alias.CinemaAlias",
            requiredCapability = "media_hub",
            supportsOffline = false,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            legacyIds = listOf("media_hub"),
        ),
        VirtualAppManifest(
            id = CORE_MUSIC,
            virtualPackage = "de.faserf.virtual.music",
            title = "Music",
            subtitle = "Music libraries, radio, queue & synced lyrics",
            category = VirtualAppCategory.CORE,
            iconKey = "music",
            aliasClassName = "de.faserf.virtualapps.alias.MusicAlias",
            requiredCapability = "media_hub",
            supportsOffline = false,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
        ),
        VirtualAppManifest(
            id = CORE_VIDEO,
            virtualPackage = "de.faserf.virtual.video",
            title = "Video",
            subtitle = "Subscriptions, recommendations, history & instant search",
            category = VirtualAppCategory.CORE,
            iconKey = "video",
            aliasClassName = "de.faserf.virtualapps.alias.VideoAlias",
            requiredCapability = "video_bridge",
            supportsOffline = false,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
        ),
        VirtualAppManifest(
            id = CORE_HERMES,
            virtualPackage = "de.faserf.virtual.hermes",
            title = "Hermes",
            subtitle = "AI agent hub & connected domain apps",
            category = VirtualAppCategory.CORE,
            iconKey = "hermes",
            aliasClassName = "de.faserf.virtualapps.alias.HermesAlias",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
        ),
        VirtualAppManifest(
            id = CORE_AGENTS,
            virtualPackage = "de.faserf.virtual.hermes.agy",
            title = "Agents",
            subtitle = "Antigravity fleet, chat, quota & Android node",
            category = VirtualAppCategory.CORE,
            iconKey = "agents",
            aliasClassName = "de.faserf.virtualapps.alias.AgyAlias",
            requiredCapability = "home_assistant",
            supportsOffline = false,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            legacyIds = listOf("agy_headless", "agy", "antigravity"),
        ),
        VirtualAppManifest(
            id = CORE_INTEGRATIONS,
            virtualPackage = "de.faserf.virtual.integrations",
            title = "Integrations",
            subtitle = "Connected servers, plugins & extensions",
            category = VirtualAppCategory.CORE,
            iconKey = "integrations",
            aliasClassName = "de.faserf.virtualapps.alias.IntegrationsAlias",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
        ),
        VirtualAppManifest(
            id = CORE_UPDATES,
            virtualPackage = "de.faserf.virtual.updates",
            title = "Updates",
            subtitle = "App updates, release notes & channel manager",
            category = VirtualAppCategory.CORE,
            iconKey = "updates",
            aliasClassName = "de.faserf.virtualapps.alias.UpdatesAlias",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            enabledByDefault = true,
        ),
        VirtualAppManifest(
            id = CORE_STORE,
            virtualPackage = "de.faserf.virtual.store",
            title = "Store",
            subtitle = "F-Droid, GitHub Releases, Play Market & WinGet apps",
            category = VirtualAppCategory.CORE,
            iconKey = "store",
            deepLinkUri = "faserf-app://store",
            aliasClassName = "de.faserf.virtualapps.alias.StoreAlias",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            enabledByDefault = true,
        ),
        VirtualAppManifest(
            id = CORE_STREAMING_HUB,
            virtualPackage = "de.faserf.virtual.streaminghub",
            title = "Streaming Hub",
            subtitle = "Unified Netflix, Prime Video & Disney+ watchlist",
            category = VirtualAppCategory.CORE,
            iconKey = "streaming_hub",
            deepLinkUri = "faserf-app://streaming-hub",
            aliasClassName = "de.faserf.virtualapps.alias.StreamingHubAlias",
            supportsOffline = false,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            enabledByDefault = true,
            legacyIds = listOf("streaming-hub"),
        ),
        VirtualAppManifest(
            id = CORE_MESSAGING_HUB,
            virtualPackage = "de.faserf.virtual.messaginghub",
            title = "Messaging Hub",
            subtitle = "Unified inbox across WhatsApp, Telegram & Signal",
            category = VirtualAppCategory.CORE,
            iconKey = "messaging_hub",
            deepLinkUri = "faserf-app://messaging-hub",
            aliasClassName = "de.faserf.virtualapps.alias.MessagingHubAlias",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            enabledByDefault = true,
            legacyIds = listOf("messaging-hub"),
        ),
        VirtualAppManifest(
            id = CORE_GOOGLE_HOME,
            virtualPackage = "de.faserf.virtual.googlehome",
            title = "Google Home",
            subtitle = "Smart home rooms, devices & Gemini assistant",
            category = VirtualAppCategory.CORE,
            iconKey = "google_home",
            deepLinkUri = "faserf-app://google-home",
            aliasClassName = "de.faserf.virtualapps.alias.GoogleHomeAlias",
            supportsOffline = false,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            enabledByDefault = true,
            legacyIds = listOf("google-home"),
        ),
    )

    val hermesDomainApps: List<VirtualAppManifest> = listOf(
        VirtualAppManifest(
            id = HERMES_CHATS,
            virtualPackage = "de.faserf.virtual.hermes.chats",
            title = "Chats",
            subtitle = "Main & specialist threads synced with Telegram",
            category = VirtualAppCategory.HERMES_ASSISTANT,
            iconKey = "chats",
            aliasClassName = "de.faserf.virtualapps.alias.ChatsAlias",
            supportsOffline = true,
        ),
        VirtualAppManifest(
            id = HERMES_MONITOR,
            virtualPackage = "de.faserf.virtual.hermes.monitor",
            title = "Monitor",
            subtitle = "Live services, stacks, schedules & health",
            category = VirtualAppCategory.HERMES_FLEET,
            iconKey = "monitor",
            aliasClassName = "de.faserf.virtualapps.alias.MonitorAlias",
            supportsOffline = false,
            legacyIds = listOf("control_center"),
        ),
        VirtualAppManifest(
            id = HERMES_AUTOMATIONS,
            virtualPackage = "de.faserf.virtual.hermes.automations",
            title = "Automations",
            subtitle = "Scenes, routines & cross-device schedules",
            category = VirtualAppCategory.HERMES_FLEET,
            iconKey = "automations",
            aliasClassName = "de.faserf.virtualapps.alias.AutomationsAlias",
            requiredCapability = "home_assistant",
            supportsOffline = true,
        ),
        VirtualAppManifest(
            id = HERMES_NEWS,
            virtualPackage = "de.faserf.virtual.hermes.news",
            title = "News & Briefings",
            subtitle = "Personalized feed, Reader & daily briefing",
            category = VirtualAppCategory.HERMES_KNOWLEDGE,
            iconKey = "news",
            aliasClassName = "de.faserf.virtualapps.alias.NewsAlias",
            supportsOffline = true,
            legacyIds = listOf("briefings_news"),
        ),
        VirtualAppManifest(
            id = HERMES_CODING_FLEET,
            virtualPackage = "de.faserf.virtual.hermes.coding",
            title = "Code Agents",
            subtitle = "Remote coding sessions, PRs & checks",
            category = VirtualAppCategory.HERMES_FLEET,
            iconKey = "coding_fleet",
            aliasClassName = "de.faserf.virtualapps.alias.CodingFleetAlias",
            requiredCapability = "paseo",
            supportsOffline = false,
        ),
        VirtualAppManifest(
            id = HERMES_TEAM_AGORA,
            virtualPackage = "de.faserf.virtual.hermes.agora",
            title = "Team Agora",
            subtitle = "Specialists, Council threads & Kanban tasks",
            category = VirtualAppCategory.HERMES_ASSISTANT,
            iconKey = "team_agora",
            aliasClassName = "de.faserf.virtualapps.alias.TeamAgoraAlias",
            supportsOffline = false,
        ),
        VirtualAppManifest(
            id = HERMES_KNOWLEDGE_MEMORY,
            virtualPackage = "de.faserf.virtual.hermes.memory",
            title = "Knowledge & Memory",
            subtitle = "Hybrid RAG search, notes & action receipts",
            category = VirtualAppCategory.HERMES_KNOWLEDGE,
            iconKey = "knowledge_memory",
            aliasClassName = "de.faserf.virtualapps.alias.KnowledgeMemoryAlias",
            supportsOffline = true,
        ),
        VirtualAppManifest(
            id = HERMES_FINANCE,
            virtualPackage = "de.faserf.virtual.hermes.finance",
            title = "Wealth & Finance",
            subtitle = "Portfolio X-Ray, cashflow & savings analytics",
            category = VirtualAppCategory.HERMES_LIFESTYLE,
            iconKey = "finance",
            aliasClassName = "de.faserf.virtualapps.alias.FinanceAlias",
            supportsOffline = false,
        ),
        VirtualAppManifest(
            id = HERMES_GAMESEERR,
            virtualPackage = "de.faserf.virtual.hermes.gameseerr",
            title = "GameSeerr",
            subtitle = "Discover PC/Switch games & 1-tap requests",
            category = VirtualAppCategory.HERMES_LIFESTYLE,
            iconKey = "gameseerr",
            aliasClassName = "de.faserf.virtualapps.alias.GameSeerrAlias",
            requiredCapability = "gameseerr",
            supportsOffline = false,
            legacyIds = listOf("game_seerr"),
        ),
        VirtualAppManifest(
            id = HERMES_SHOP_STUDIO,
            virtualPackage = "de.faserf.virtual.hermes.shop",
            title = "Shop Studio",
            subtitle = "Digital product drafts & publish queue",
            category = VirtualAppCategory.HERMES_LIFESTYLE,
            iconKey = "shop_studio",
            aliasClassName = "de.faserf.virtualapps.alias.ShopStudioAlias",
            requiredCapability = "shop_studio",
            supportsOffline = false,
        ),
        VirtualAppManifest(
            id = HERMES_OMNIDESK,
            virtualPackage = "de.faserf.virtual.hermes.omnidesk",
            title = "OmniDesk",
            subtitle = "8000 Hz keyboard, Desk Glow & Ambilight",
            category = VirtualAppCategory.HERMES_FLEET,
            iconKey = "omnidesk",
            aliasClassName = "de.faserf.virtualapps.alias.OmniDeskAlias",
            requiredCapability = "omnidesk",
            supportsOffline = true,
        ),
        VirtualAppManifest(
            id = HERMES_PWA_HOST,
            virtualPackage = "de.faserf.virtual.hermes.pwa",
            title = "Web & PWA Host",
            subtitle = "Self-hosted web panels & pinned shortcuts",
            category = VirtualAppCategory.HERMES_WEB,
            iconKey = "pwa_host",
            aliasClassName = "de.faserf.virtualapps.alias.PwaHostAlias",
            supportsOffline = true,
        ),
    )

    val allApps: List<VirtualAppManifest> = coreApps + hermesDomainApps

    fun findById(id: String): VirtualAppManifest? {
        val normalized = id.trim().lowercase()
        return allApps.firstOrNull { app ->
            app.id == normalized || app.legacyIds.any { it.equals(normalized, ignoreCase = true) }
        }
    }

    fun findByDeepLink(uri: String?): VirtualAppManifest? {
        val parsed = VirtualAppManifest.parseDeepLinkId(uri) ?: return null
        return allApps.firstOrNull {
            VirtualAppManifest.parseDeepLinkId(it.deepLinkUri).equals(parsed, ignoreCase = true)
        } ?: findById(parsed)
    }

    fun appsForFormFactor(
        isTv: Boolean,
        category: VirtualAppCategory? = null,
    ): List<VirtualAppManifest> = allApps.filter { app ->
        app.supportsFormFactor(isTv) && (category == null || app.category == category)
    }

    fun resolveAvailability(
        app: VirtualAppManifest,
        availableCapabilities: Set<String>,
        isOnline: Boolean,
    ): VirtualAppAvailability {
        val required = app.requiredCapability
        if (required != null && availableCapabilities.none { it.equals(required, ignoreCase = true) }) {
            return VirtualAppAvailability.MissingCapability(
                capability = required,
                reason = "Requires '$required' capability on the connected host",
            )
        }
        if (!isOnline) {
            return if (app.supportsOffline) {
                VirtualAppAvailability.OfflineLimited("Showing cached data while offline")
            } else {
                VirtualAppAvailability.OfflineLimited("Queued or limited until connection resumes")
            }
        }
        return VirtualAppAvailability.Available
    }

    fun search(
        query: String,
        isTv: Boolean,
        category: VirtualAppCategory? = null,
    ): List<VirtualAppManifest> {
        val pool = appsForFormFactor(isTv = isTv, category = category)
        val q = query.trim().lowercase()
        if (q.isEmpty()) return pool
        return pool.filter { app ->
            app.title.lowercase().contains(q) ||
                app.subtitle.lowercase().contains(q) ||
                app.id.contains(q) ||
                app.category.displayName.lowercase().contains(q) ||
                app.legacyIds.any { it.lowercase().contains(q) }
        }.sortedByDescending { app ->
            when {
                app.title.lowercase() == q || app.id == q -> 3
                app.title.lowercase().startsWith(q) -> 2
                else -> 1
            }
        }
    }
}
