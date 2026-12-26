// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

/**
 * Canonical registry of the Core 11 apps (including unified Media alongside Music)
 * and 12 Hermes domain virtual apps (23 total).
 */
object VirtualAppRegistry {
    const val CORE_SETTINGS = "settings"
    const val CORE_TV_REMOTE = "tv_remote"
    const val CORE_MEDIA = "media"
    /** Legacy standalone alias superseded by [CORE_MEDIA] (`tab=cinema`) in unified media mode. */
    const val CORE_CINEMA = "cinema"
    const val CORE_MUSIC = "music"
    const val CORE_SHORTS = "shorts"
    /** Legacy standalone alias superseded by [CORE_MEDIA] (`tab=video`) in unified media mode. */
    const val CORE_VIDEO = "video"
    /** Canonical routines deep-link alias (`faserf-app://routines`) backed by [HERMES_AUTOMATIONS]. */
    const val CORE_ROUTINES = "routines"
    const val CORE_HERMES = "hermes"
    const val CORE_AGENTS = "agents"
    const val CORE_INTEGRATIONS = "integrations"
    const val CORE_UPDATES = "updates"
    const val CORE_STORE = "store"
    const val CORE_STREAMING_HUB = "streaming_hub"
    const val CORE_MESSAGING_HUB = "messaging_hub"
    const val CORE_GOOGLE_HOME = "google_home"
    const val CORE_VIRTUAL_ANDROID = "virtual_android"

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
    const val PLUGIN_NEXSCORE = "nexscore"
    const val PLUGIN_SWITCHCRAFT = "switchcraft"
    const val PLUGIN_MORPHE = "morphe"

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
            enabledByDefault = true,
            legacyIds = listOf("central_settings"),
            pluginSlug = "settings",
            accentColorArgb = 0xFF334155.toInt(),
            pwaSubdomainSlug = "settings",
            hasSystemAlias = true,
            quickActions = listOf(
                VirtualAppQuickAction("settings_display", "Display & Theme", "faserf-app://settings?section=appearance"),
                VirtualAppQuickAction("settings_servers", "Servers & Sync", "faserf-app://settings?section=servers"),
            ),
        ),
        VirtualAppManifest(
            id = CORE_TV_REMOTE,
            virtualPackage = "de.faserf.virtual.tvremote",
            title = "Remote",
            subtitle = "D-Pad, apps, files & debloat",
            category = VirtualAppCategory.CORE,
            iconKey = "tv_remote",
            aliasClassName = "de.faserf.virtualapps.alias.TvRemoteAlias",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = false,
            enabledByDefault = true,
            legacyIds = listOf("remote_devices", "remote"),
            pluginSlug = "tv-remote",
            accentColorArgb = 0xFF0891B2.toInt(),
            pwaSubdomainSlug = "remote",
            hasSystemAlias = true,
            quickActions = listOf(
                VirtualAppQuickAction("remote_dpad", "D-Pad", "faserf-app://tv_remote"),
                VirtualAppQuickAction("remote_apps", "TV Apps", "faserf-app://tv_remote?tab=apps"),
            ),
        ),
        VirtualAppManifest(
            id = CORE_MEDIA,
            virtualPackage = "de.faserf.virtual.media",
            title = "Media",
            subtitle = "Movies, series, YouTube, Live TV & downloads",
            category = VirtualAppCategory.CORE,
            iconKey = "media",
            aliasClassName = "de.faserf.virtualapps.alias.MediaAlias",
            requiredCapability = "media_hub",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            enabledByDefault = true,
            legacyIds = listOf("cinema", "video", "streaming_hub", "streaming-hub", "media_hub", "mediahub"),
            pluginSlug = "media-hub",
            accentColorArgb = 0xFF4F46E5.toInt(),
            pwaSubdomainSlug = "media",
            hasSystemAlias = true,
            supportsLiveUpdates = true,
            quickActions = listOf(
                VirtualAppQuickAction("media_cinema", "Cinema", "faserf-app://media?tab=cinema"),
                VirtualAppQuickAction("media_video", "Videos", "faserf-app://media?tab=video"),
                VirtualAppQuickAction("media_live", "Live TV", "faserf-app://media?tab=live_offline"),
            ),
            shareMimeTypes = listOf("text/plain", "video/*"),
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
            enabledByDefault = true,
            pluginSlug = "media-hub",
            accentColorArgb = 0xFF059669.toInt(),
            pwaSubdomainSlug = "music",
            hasSystemAlias = true,
            supportsLiveUpdates = true,
            quickActions = listOf(
                VirtualAppQuickAction("music_radio", "Live Radio", "faserf-app://music?tab=radio"),
                VirtualAppQuickAction("music_library", "Library", "faserf-app://music?tab=library"),
            ),
            shareMimeTypes = listOf("text/plain", "audio/*"),
        ),
        VirtualAppManifest(
            id = CORE_SHORTS,
            virtualPackage = "de.faserf.virtual.shorts",
            title = "Shorts",
            subtitle = "YouTube Shorts, Reels & TikTok with focus limits",
            category = VirtualAppCategory.CORE,
            iconKey = "shorts",
            aliasClassName = "de.faserf.virtualapps.alias.ShortsAlias",
            supportsOffline = false,
            supportsPhone = true,
            supportsTv = false,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = false,
            enabledByDefault = true,
            legacyIds = listOf("shorts_hub", "reels", "short_video"),
            pluginSlug = "shorts-hub",
            accentColorArgb = 0xFFE11D48.toInt(),
            pwaSubdomainSlug = "shorts",
            hasSystemAlias = true,
            quickActions = listOf(
                VirtualAppQuickAction("shorts_feed", "Open Feed", "faserf-app://shorts"),
            ),
            shareMimeTypes = listOf("text/plain"),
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
            enabledByDefault = true,
            pluginSlug = "hermes-ai",
            accentColorArgb = 0xFF2563EB.toInt(),
            pwaSubdomainSlug = "hermes",
            hasSystemAlias = true,
            supportsBubbles = true,
            quickActions = listOf(
                VirtualAppQuickAction("hermes_chat", "New Chat", "faserf-app://chats"),
                VirtualAppQuickAction("hermes_monitor", "Monitor", "faserf-app://monitor"),
            ),
            shareMimeTypes = listOf("text/plain", "image/*", "*/*"),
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
            enabledByDefault = true,
            legacyIds = listOf("agy_headless", "agy", "antigravity"),
            pluginSlug = "antigravity",
            accentColorArgb = 0xFF7C3AED.toInt(),
            pwaSubdomainSlug = "agents",
            hasSystemAlias = true,
            quickActions = listOf(
                VirtualAppQuickAction("agents_fleet", "Fleet Status", "faserf-app://agents"),
            ),
        ),
        VirtualAppManifest(
            id = CORE_INTEGRATIONS,
            virtualPackage = "de.faserf.virtual.integrations",
            title = "Plugins",
            subtitle = "Connected servers, plugins & extensions",
            category = VirtualAppCategory.CORE,
            iconKey = "integrations",
            aliasClassName = "de.faserf.virtualapps.alias.IntegrationsAlias",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            enabledByDefault = true,
            pluginSlug = "integrations-hub",
            accentColorArgb = 0xFF0D9488.toInt(),
            pwaSubdomainSlug = "plugins",
            hasSystemAlias = true,
            quickActions = listOf(
                VirtualAppQuickAction("plugins_sync", "Sync Plugins", "faserf-app://integrations"),
            ),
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
            defaultAliasOnPhone = false,
            defaultAliasOnTv = false,
            defaultHiddenInLauncher = true,
            enabledByDefault = true,
            pluginSlug = "updates-hub",
            accentColorArgb = 0xFF16A34A.toInt(),
            pwaSubdomainSlug = "updates",
            hasSystemAlias = true,
            supportsLiveUpdates = true,
            quickActions = listOf(
                VirtualAppQuickAction("updates_check", "Check Updates", "faserf-app://updates"),
            ),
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
            pluginSlug = "app-store",
            accentColorArgb = 0xFF1D4ED8.toInt(),
            pwaSubdomainSlug = "store",
            hasSystemAlias = true,
            quickActions = listOf(
                VirtualAppQuickAction("store_apps", "Browse Apps", "faserf-app://store"),
            ),
        ),
        VirtualAppManifest(
            id = CORE_MESSAGING_HUB,
            virtualPackage = "de.faserf.virtual.messaginghub",
            title = "Messages",
            subtitle = "Unified inbox across WhatsApp, Telegram & Signal",
            category = VirtualAppCategory.CORE,
            iconKey = "messaging_hub",
            deepLinkUri = "faserf-app://messaging-hub",
            aliasClassName = "de.faserf.virtualapps.alias.MessagingHubAlias",
            supportsOffline = true,
            defaultAliasOnPhone = true,
            defaultAliasOnTv = true,
            enabledByDefault = true,
            legacyIds = listOf("messaging-hub", "messaging"),
            pluginSlug = "messaging-hub",
            accentColorArgb = 0xFF0284C7.toInt(),
            pwaSubdomainSlug = "messages",
            hasSystemAlias = true,
            supportsBubbles = true,
            quickActions = listOf(
                VirtualAppQuickAction("msg_inbox", "Inbox", "faserf-app://messaging-hub"),
            ),
            shareMimeTypes = listOf("text/plain", "image/*"),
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
            legacyIds = listOf("google-home", "googlehome"),
            pluginSlug = "google-home",
            accentColorArgb = 0xFF0EA5E9.toInt(),
            pwaSubdomainSlug = "home",
            hasSystemAlias = true,
            quickActions = listOf(
                VirtualAppQuickAction("gh_rooms", "Rooms", "faserf-app://google-home"),
            ),
        ),
        VirtualAppManifest(
            id = CORE_VIRTUAL_ANDROID,
            virtualPackage = "de.faserf.virtual.android",
            title = "Cloud Phone",
            subtitle = "Remote cloud Android screen, apps & notifications",
            category = VirtualAppCategory.CORE,
            iconKey = "virtual_android",
            deepLinkUri = "faserf-app://virtual-android",
            aliasClassName = "de.faserf.virtualapps.alias.VirtualAndroidAlias",
            supportsOffline = false,
            supportsPhone = true,
            supportsTv = false,
            defaultAliasOnPhone = false,
            defaultAliasOnTv = false,
            defaultHiddenInLauncher = true,
            enabledByDefault = false,
            legacyIds = listOf("virtual-android", "cloud_android", "cloud-android"),
            pluginSlug = "virtual-android",
            accentColorArgb = 0xFF3B82F6.toInt(),
            pwaSubdomainSlug = "cloudphone",
            hasSystemAlias = true,
            quickActions = listOf(
                VirtualAppQuickAction("va_screen", "Open Screen", "faserf-app://virtual-android"),
            ),
        ),
    )

    val hermesDomainApps: List<VirtualAppManifest> = buildHermesDomainApps()

    /**
     * Explicit slug mapping for legacy virtual app IDs and feature aliases matching `plugins/<slug>/`.
     */
    val legacyPluginSlugAliases: Map<String, String> = mapOf(
        CORE_CINEMA to "jellyfin",
        CORE_VIDEO to "video-hub",
        CORE_STREAMING_HUB to "streaming-hub",
        CORE_ROUTINES to "routines",
        "private_dns" to "private-dns",
        "remote" to "tv-remote",
        "app_store" to "app-store",
    )

    val allApps: List<VirtualAppManifest> = coreApps + hermesDomainApps

    val pluginApps: List<VirtualAppManifest> = listOf(
        VirtualAppManifest(
            id = PLUGIN_NEXSCORE,
            virtualPackage = "de.faserf.virtual.nexscore",
            title = "NexScore",
            subtitle = "Live scoreboards, game rooms & digital decks",
            category = VirtualAppCategory.PLUGIN,
            iconKey = "nexscore",
            aliasClassName = "de.faserf.virtualapps.alias.NexScoreAlias",
            supportsPhone = true,
            supportsTv = true,
            supportsOffline = true,
            defaultAliasOnPhone = false,
            defaultAliasOnTv = false,
            enabledByDefault = false,
            pluginSlug = "nexscore",
            accentColorArgb = 0xFF03A14A.toInt(),
            pwaSubdomainSlug = "nexscore",
            hasSystemAlias = false,
            quickActions = listOf(
                VirtualAppQuickAction("nexscore_open", "Scoreboard", "faserf-app://nexscore"),
            ),
        ),
        VirtualAppManifest(
            id = PLUGIN_SWITCHCRAFT,
            virtualPackage = "de.faserf.virtual.switchcraft",
            title = "SwitchCraft",
            subtitle = "Silent installer packaging, WinGet & Intune tools",
            category = VirtualAppCategory.PLUGIN,
            iconKey = "switchcraft",
            aliasClassName = "de.faserf.virtualapps.alias.SwitchCraftAlias",
            supportsPhone = true,
            supportsTv = false,
            supportsOffline = false,
            defaultAliasOnPhone = false,
            defaultAliasOnTv = false,
            enabledByDefault = false,
            pluginSlug = "switchcraft",
            accentColorArgb = 0xFFD64938.toInt(),
            pwaSubdomainSlug = "switchcraft",
            hasSystemAlias = true,
            quickActions = listOf(
                VirtualAppQuickAction("switchcraft_open", "Open SwitchCraft", "faserf-app://switchcraft"),
                VirtualAppQuickAction("switchcraft_wizard", "Packaging Wizard", "faserf-app://switchcraft?tab=wizard"),
                VirtualAppQuickAction("switchcraft_winget", "WinGet Search", "faserf-app://switchcraft?tab=winget"),
            ),
        ),
        VirtualAppManifest(
            id = PLUGIN_MORPHE,
            virtualPackage = "de.faserf.virtual.morphe",
            title = "Morphe",
            subtitle = "Managed APK patching, updates & fleet sync",
            category = VirtualAppCategory.PLUGIN,
            iconKey = "morphe",
            supportsPhone = true,
            supportsTv = false,
            supportsOffline = false,
            defaultAliasOnPhone = false,
            defaultAliasOnTv = false,
            enabledByDefault = false,
            pluginSlug = "morphe",
            accentColorArgb = 0xFFA855F7.toInt(),
            pwaSubdomainSlug = "morphe",
            hasSystemAlias = false,
            quickActions = listOf(
                VirtualAppQuickAction("morphe_open", "Patch Manager", "faserf-app://integrations"),
            ),
        ),
    )

    val allSubApps: List<VirtualAppManifest> = allApps + pluginApps

    /**
     * Returns virtual apps backed by installed and enabled plugins, optionally filtered by form factor.
     */
    fun activeApps(
        installedSlugs: Set<String>,
        enabledSlugs: Set<String>,
        isTv: Boolean? = null,
    ): List<VirtualAppManifest> {
        val installed = installedSlugs.map { it.trim().lowercase() }.toSet()
        val enabled = enabledSlugs.map { it.trim().lowercase() }.toSet()
        return allApps.filter { app ->
            val slug = app.pluginSlug.trim().lowercase()
            slug in installed &&
                slug in enabled &&
                (isTv == null || app.supportsFormFactor(isTv))
        }
    }

    fun findById(id: String): VirtualAppManifest? {
        val normalized = id.trim().lowercase()
        return allSubApps.firstOrNull { app ->
            app.id == normalized || app.legacyIds.any { it.equals(normalized, ignoreCase = true) }
        }
    }

    fun findBySubdomainSlug(slug: String): VirtualAppManifest? {
        val normalized = slug.trim().lowercase()
        if (normalized.isEmpty()) return null
        return allSubApps.firstOrNull { it.pwaSubdomainSlug.equals(normalized, ignoreCase = true) }
    }

    /** Returns the 13 Core Virtual Apps eligible for system `<activity-alias>` drawer icons. */
    fun coreAliasApps(): List<VirtualAppManifest> = allApps.filter { it.hasSystemAlias }

    fun findByDeepLink(uri: String?): VirtualAppManifest? {
        val parsed = VirtualAppManifest.parseDeepLinkId(uri) ?: return null
        return allSubApps.firstOrNull {
            VirtualAppManifest.parseDeepLinkId(it.deepLinkUri).equals(parsed, ignoreCase = true)
        } ?: findById(parsed)
    }

    /** Returns the 2 primary media virtual apps: unified [CORE_MEDIA] and audio-first [CORE_MUSIC]. */
    fun primaryMediaApps(): List<VirtualAppManifest> =
        listOfNotNull(findById(CORE_MEDIA), findById(CORE_MUSIC))

    /** Returns the canonical Routines app manifest resolved via [CORE_ROUTINES] / [HERMES_AUTOMATIONS]. */
    fun routinesApp(): VirtualAppManifest? = findById(CORE_ROUTINES)

    /** Returns `true` when [id] is a legacy standalone media alias superseded by [CORE_MEDIA]. */
    fun isSupersededLegacyMediaId(id: String, unifiedModeActive: Boolean = true): Boolean =
        VirtualAppMediaRouting.isSupersededLegacyMediaId(id, unifiedModeActive)

    /** Resolves a media/music/routines ID or `faserf-app://` URI with unified sub-tab metadata. */
    fun resolveUnifiedMediaRoute(
        idOrUri: String,
        unifiedModeActive: Boolean = true,
    ): UnifiedMediaRoute? = VirtualAppMediaRouting.resolveUnifiedMediaRoute(idOrUri, unifiedModeActive)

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
        if (!isOnline && !app.supportsOffline) {
            return VirtualAppAvailability.OfflineLimited(
                reason = "Requires an active connection to the connected host",
            )
        }
        if (!isOnline) {
            return VirtualAppAvailability.OfflineLimited(
                reason = "Offline cache active — queued actions sync when online",
            )
        }
        return VirtualAppAvailability.Available
    }

    fun search(
        query: String,
        isTv: Boolean,
        category: VirtualAppCategory? = null,
    ): List<VirtualAppManifest> {
        val clean = query.trim().lowercase()
        return appsForFormFactor(isTv = isTv, category = category).filter { app ->
            clean.isEmpty() ||
                app.title.lowercase().contains(clean) ||
                app.subtitle.lowercase().contains(clean) ||
                app.id.lowercase().contains(clean)
        }
    }
}
