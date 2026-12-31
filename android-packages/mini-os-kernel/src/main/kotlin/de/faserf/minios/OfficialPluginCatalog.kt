// SPDX-License-Identifier: MIT
package de.faserf.minios

import de.faserf.plugin.PluginAvailability
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPlatform

/**
 * Pure-JVM Single Source of Truth for all 89 official Cevlon plugins
 * shared across Android Phone, Android TV, Windows Desktop, and Mini-OS runtime hosts.
 */
object OfficialPluginCatalog {
    const val SLUG_BACKUP = "backup"
    const val SLUG_DIAGNOSTICS = "diagnostics"
    const val SLUG_UNIVERSAL_SEARCH = "universal-search"
    const val SLUG_WALLPAPER_SCREENSAVER = "wallpaper-screensaver"
    const val SLUG_THEMES = "themes"
    const val SLUG_PROFILES = "profiles"
    const val SLUG_WEATHER = "weather"
    const val SLUG_PHONE_LINK = "phone-link"
    const val SLUG_OIDC_ACCOUNT_SYNC = "oidc-account-sync"
    const val SLUG_TV_STUDIO = "tv-studio"
    const val SLUG_MEDIA_HUB = "media-hub"
    const val SLUG_JELLYFIN = "jellyfin"
    const val SLUG_SEERR = "seerr"
    const val SLUG_HOME_ASSISTANT = "homeassistant"
    const val SLUG_ANTIGRAVITY = "antigravity"
    const val SLUG_STREAMING_HUB = "streaming-hub"
    const val SLUG_MESSAGING_HUB = "messaging-hub"
    const val SLUG_APP_STORE = "app-store"
    const val SLUG_GOOGLE_HOME = "google-home"
    const val SLUG_VIDEO_HUB = "video-hub"
    const val SLUG_SHORTS_HUB = "shorts-hub"
    const val SLUG_HERMES_AI = "hermes-ai"
    const val SLUG_ROUTINES = "routines"
    const val SLUG_TV_REMOTE = "tv-remote"
    const val SLUG_PRIVATE_DNS = "private-dns"
    const val SLUG_VIRTUAL_ANDROID = "virtual-android"
    const val SLUG_INTEGRATIONS_HUB = "integrations-hub"
    const val SLUG_UPDATES_HUB = "updates-hub"
    const val SLUG_MQTT_BRIDGE = "mqtt-bridge"
    const val SLUG_TAILSCALE = "tailscale"
    const val SLUG_PAPERLESS = "paperless"
    const val SLUG_SHIELDDNS = "shielddns"
    const val SLUG_AEGISBOT = "aegisbot"
    const val SLUG_DBF_TRANSIT = "dbf-transit"
    const val SLUG_BAHNVORHERSAGE = "bahnvorhersage"
    const val SLUG_FINANCE_HUB = "finance-hub"
    const val SLUG_OPENWRT = "openwrt"
    const val SLUG_MORPHE = "morphe"
    const val SLUG_OMNIROUTE = "omniroute"
    const val SLUG_PWA_APPS = "pwa-apps"
    const val SLUG_AMBILIGHT_SPATIAL = "ambilight-spatial"
    const val SLUG_EYE_CARE_WELLBEING = "eye-care-wellbeing"
    const val SLUG_SOUNDSCAPES = "soundscapes"
    const val SLUG_CAST_HANDOFF = "cast-handoff"
    const val SLUG_NOTIFICATION_BLOCKER = "notification-blocker"
    const val SLUG_KIDS_PROFILES = "kids-profiles"
    const val SLUG_OMNIDESK_PERIPHERALS = "omnidesk-peripherals"
    const val SLUG_SWITCHCRAFT = "switchcraft"
    const val SLUG_NEXSCORE = "nexscore"
    const val SLUG_ACTION_LOOP_ASSISTANT = "action-loop-assistant"
    const val SLUG_NOISE_JANITOR_DIGEST = "noise-janitor-digest"
    const val SLUG_OTP_PARCEL_EXTRACTOR = "otp-parcel-extractor"
    const val SLUG_SMART_REPLY_DRAFTER = "smart-reply-drafter"
    const val SLUG_SOURCE_ANDROID_OS = "source-android-os"
    const val SLUG_SOURCE_WINDOWS_OS = "source-windows-os"
    const val SLUG_SOURCE_REDROID = "source-redroid"
    const val SLUG_SOURCE_HA_NOTIFICATIONS = "source-ha-notifications"
    const val SLUG_SOURCE_WELLBEING = "source-wellbeing"
    const val SLUG_SOURCE_SYSTEM_LIVE = "source-system-live"
    const val SLUG_HA_MYDEALZ_DEALS = "ha-mydealz-deals"
    const val SLUG_HA_FOODSHARING_ALERTS = "ha-foodsharing-alerts"
    const val SLUG_HA_MAIL_HUB_NOTIFY = "ha-mail-hub-notify"
    const val SLUG_HA_KADERMANAGER_EVENTS = "ha-kadermanager-events"
    const val SLUG_UPDATE_LAUNCHER_OTA = "update-source-launcher-ota"
    const val SLUG_UPDATE_ANDROID_SYSTEM = "update-source-android-system"
    const val SLUG_UPDATE_LAUNCHER_PLUGINS = "update-source-launcher-plugins"
    const val SLUG_UPDATE_APPS = "update-source-apps"
    const val SLUG_UPDATE_MORPHE = "update-source-morphe"
    const val SLUG_UPDATE_HOME_ASSISTANT = "update-source-homeassistant"
    const val SLUG_UPDATE_JELLYFIN = "update-source-jellyfin"
    const val SLUG_CALENDAR_SYNC = "calendar-sync"
    const val SLUG_CHAT_WEBHOOKS = "chat-webhooks"
    const val SLUG_CLOUDFLARE = "cloudflare"
    const val SLUG_COMPANION_ADB = "companion-adb"
    const val SLUG_DEVICE_MESH = "device-mesh"
    const val SLUG_DOCKER_HOST = "docker-host"
    const val SLUG_FOCUS_DND = "focus-dnd"
    const val SLUG_NEXTCLOUD = "nextcloud"
    const val SLUG_RADIO_LYRICS = "radio-lyrics"
    const val SLUG_SCRUM_BOARD = "scrum-board"
    const val SLUG_SEARCH_SOURCE_GOOGLE = "search-source-google"
    const val SLUG_SEARCH_SOURCE_INSTANT_ANSWERS = "search-source-instant-answers"
    const val SLUG_SEARCH_SOURCE_LOCAL_FILES = "search-source-local-files"
    const val SLUG_SHARED_SESSIONS = "shared-sessions"
    const val SLUG_SMTP_OUTBOUND = "smtp-outbound"
    const val SLUG_TIMERS_ALARMS = "timers-alarms"
    const val SLUG_VAULTWARDEN = "vaultwarden"
    const val SLUG_WEBHOOK_GENERIC = "webhook-generic"
    const val SLUG_WIKI_JS = "wiki-js"

    data class OfficialPluginSpec(
        val slug: String,
        val name: String,
        val kind: PluginKind,
        val category: String,
        val platforms: List<PluginPlatform> = PluginPlatform.entries,
        val coreProtected: Boolean = false,
        val virtualAppId: String? = null,
        val defaultEnabled: Boolean = true,
        val engine: String? = null,
        val allowPrivateNetwork: Boolean = false,
        val removable: Boolean = !coreProtected,
    )

    private val WIN_WEB = listOf(PluginPlatform.WINDOWS, PluginPlatform.WEB)
    private val TV_PHONE = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.ANDROID_PHONE)
    private val TV_PHONE_WIN = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.ANDROID_PHONE, PluginPlatform.WINDOWS)
    private val PHONE_WIN_WEB = listOf(PluginPlatform.ANDROID_PHONE, PluginPlatform.WINDOWS, PluginPlatform.WEB)
    private val TV_WIN = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.WINDOWS)

    val ALL: List<OfficialPluginSpec> = listOf(
        OfficialPluginSpec(SLUG_MEDIA_HUB, "Media Hub", PluginKind.HYBRID, "media", virtualAppId = "music", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_JELLYFIN, "Jellyfin & Emby", PluginKind.HYBRID, "media", virtualAppId = "media", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_SEERR, "Seerr", PluginKind.VIRTUAL_APP, "media", virtualAppId = "media", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_HOME_ASSISTANT, "Home Assistant", PluginKind.HYBRID, "smart_home", virtualAppId = "home", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_ANTIGRAVITY, "Antigravity Agents", PluginKind.HYBRID, "ai", virtualAppId = "agents", defaultEnabled = false, allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_STREAMING_HUB, "Streaming Hub", PluginKind.HYBRID, "media", TV_PHONE_WIN, virtualAppId = "media"),
        OfficialPluginSpec(SLUG_MESSAGING_HUB, "Messaging Hub", PluginKind.HYBRID, "communications", TV_PHONE_WIN, virtualAppId = "messages"),
        OfficialPluginSpec(SLUG_APP_STORE, "Native App Store", PluginKind.VIRTUAL_APP, "store", coreProtected = true, virtualAppId = "store"),
        OfficialPluginSpec(SLUG_GOOGLE_HOME, "Google Home & Gemini", PluginKind.HYBRID, "smart_home", TV_PHONE_WIN, virtualAppId = "google_home"),
        OfficialPluginSpec(SLUG_VIDEO_HUB, "Video Hub", PluginKind.HYBRID, "media", virtualAppId = "media"),
        OfficialPluginSpec(SLUG_SHORTS_HUB, "Shorts Hub", PluginKind.VIRTUAL_APP, "media", virtualAppId = "shorts"),
        OfficialPluginSpec(SLUG_HERMES_AI, "Hermes AI", PluginKind.HYBRID, "ai", virtualAppId = "hermes", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_ROUTINES, "Routine Studio", PluginKind.VIRTUAL_APP, "smart_home", virtualAppId = "routines", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_TV_REMOTE, "TV Remote", PluginKind.VIRTUAL_APP, "control", PHONE_WIN_WEB, virtualAppId = "remote", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_PRIVATE_DNS, "Private DNS", PluginKind.HYBRID, "connectivity", TV_PHONE_WIN, virtualAppId = "private_dns"),
        OfficialPluginSpec(SLUG_VIRTUAL_ANDROID, "Cloud Phone", PluginKind.VIRTUAL_APP, "cloud", virtualAppId = "virtual_android", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_INTEGRATIONS_HUB, "Integrations Hub", PluginKind.VIRTUAL_APP, "connectivity", virtualAppId = "integrations", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_UPDATES_HUB, "Updates Hub", PluginKind.VIRTUAL_APP, "system", virtualAppId = "updates", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_MQTT_BRIDGE, "MQTT Bridge", PluginKind.INTERFACE, "smart_home", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_TAILSCALE, "Tailscale", PluginKind.INTERFACE, "connectivity", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_PAPERLESS, "Paperless-ngx", PluginKind.INTERFACE, "productivity", PHONE_WIN_WEB, allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_SHIELDDNS, "ShieldDNS", PluginKind.INTERFACE, "connectivity", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_AEGISBOT, "AegisBot", PluginKind.INTERFACE, "automation", PHONE_WIN_WEB, allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_DBF_TRANSIT, "DBF Transit", PluginKind.HYBRID, "utilities", virtualAppId = "transit", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_BAHNVORHERSAGE, "Bahn-Vorhersage", PluginKind.HYBRID, "utilities", virtualAppId = "transit", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_FINANCE_HUB, "Finance Hub", PluginKind.INTERFACE, "finance", PHONE_WIN_WEB, virtualAppId = "finance", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_OPENWRT, "OpenWrt & WoL", PluginKind.INTERFACE, "connectivity", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_MORPHE, "Morphe", PluginKind.INTERFACE, "media", TV_PHONE, defaultEnabled = false),
        OfficialPluginSpec(SLUG_OMNIROUTE, "OmniRoute", PluginKind.INTERFACE, "ai", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_PWA_APPS, "Web Apps (PWA)", PluginKind.SYSTEM_FEATURE, "apps", virtualAppId = "pwa_host"),
        OfficialPluginSpec(SLUG_AMBILIGHT_SPATIAL, "Ambilight Spatial", PluginKind.SYSTEM_FEATURE, "smart_home", TV_WIN, allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_EYE_CARE_WELLBEING, "Eye Care & Wellbeing", PluginKind.SYSTEM_FEATURE, "wellbeing", TV_PHONE_WIN),
        OfficialPluginSpec(SLUG_SOUNDSCAPES, "Soundscapes", PluginKind.SYSTEM_FEATURE, "wellbeing"),
        OfficialPluginSpec(SLUG_CAST_HANDOFF, "Cast & Handoff", PluginKind.SYSTEM_FEATURE, "connectivity", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_NOTIFICATION_BLOCKER, "Notification Blocker", PluginKind.SYSTEM_FEATURE, "wellbeing", listOf(PluginPlatform.ANDROID_PHONE)),
        OfficialPluginSpec(SLUG_KIDS_PROFILES, "Kids Profiles", PluginKind.SYSTEM_FEATURE, "system", TV_PHONE),
        OfficialPluginSpec(SLUG_OMNIDESK_PERIPHERALS, "OmniDesk & Peripherals", PluginKind.SYSTEM_FEATURE, "peripherals", WIN_WEB, virtualAppId = "omnidesk", defaultEnabled = false, allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_SWITCHCRAFT, "SwitchCraft", PluginKind.VIRTUAL_APP, "packaging", WIN_WEB, virtualAppId = "switchcraft", defaultEnabled = false),
        OfficialPluginSpec(SLUG_NEXSCORE, "NexScore", PluginKind.VIRTUAL_APP, "games", virtualAppId = "nexscore", defaultEnabled = true, removable = false),
        OfficialPluginSpec(SLUG_SOURCE_ANDROID_OS, "Android OS Notifications", PluginKind.NOTIFICATION_SOURCE, "system", TV_PHONE, engine = "js:$SLUG_SOURCE_ANDROID_OS"),
        OfficialPluginSpec(SLUG_SOURCE_WINDOWS_OS, "Windows OS Notifications", PluginKind.NOTIFICATION_SOURCE, "system", WIN_WEB, engine = "js:$SLUG_SOURCE_WINDOWS_OS"),
        OfficialPluginSpec(SLUG_SOURCE_REDROID, "Redroid Virtual Notifications", PluginKind.NOTIFICATION_SOURCE, "cloud", engine = "js:$SLUG_SOURCE_REDROID", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_SOURCE_HA_NOTIFICATIONS, "Home Assistant Notifications", PluginKind.NOTIFICATION_SOURCE, "smart_home", engine = "js:$SLUG_SOURCE_HA_NOTIFICATIONS", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_SOURCE_WELLBEING, "Wellbeing & Eye Care Reminders", PluginKind.NOTIFICATION_SOURCE, "wellbeing", engine = "js:$SLUG_SOURCE_WELLBEING"),
        OfficialPluginSpec(SLUG_SOURCE_SYSTEM_LIVE, "System & Live Updates", PluginKind.NOTIFICATION_SOURCE, "system", engine = "js:$SLUG_SOURCE_SYSTEM_LIVE"),
        OfficialPluginSpec(SLUG_HA_MYDEALZ_DEALS, "MyDealz Deals", PluginKind.NOTIFICATION_SOURCE, "deals", defaultEnabled = false, engine = "js:$SLUG_HA_MYDEALZ_DEALS", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_HA_FOODSHARING_ALERTS, "Foodsharing Alerts", PluginKind.NOTIFICATION_SOURCE, "community", defaultEnabled = false, engine = "js:$SLUG_HA_FOODSHARING_ALERTS", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_HA_MAIL_HUB_NOTIFY, "Mail Hub Notifications", PluginKind.NOTIFICATION_SOURCE, "communications", defaultEnabled = false, engine = "js:$SLUG_HA_MAIL_HUB_NOTIFY", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_HA_KADERMANAGER_EVENTS, "KaderManager Events", PluginKind.NOTIFICATION_SOURCE, "sports", defaultEnabled = false, engine = "js:$SLUG_HA_KADERMANAGER_EVENTS", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_UPDATE_LAUNCHER_OTA, "Launcher OTA Updates", PluginKind.UPDATE_SOURCE, "system_play", engine = "native:$SLUG_UPDATE_LAUNCHER_OTA"),
        OfficialPluginSpec(SLUG_UPDATE_ANDROID_SYSTEM, "Android OS & Stores", PluginKind.UPDATE_SOURCE, "system_play", TV_PHONE, engine = "native:$SLUG_UPDATE_ANDROID_SYSTEM"),
        OfficialPluginSpec(SLUG_UPDATE_LAUNCHER_PLUGINS, "Launcher & Audio Plugins", PluginKind.UPDATE_SOURCE, "plugins", engine = "native:$SLUG_UPDATE_LAUNCHER_PLUGINS"),
        OfficialPluginSpec(SLUG_UPDATE_APPS, "Apps & Stores Updater", PluginKind.UPDATE_SOURCE, "apps", engine = "native:$SLUG_UPDATE_APPS"),
        OfficialPluginSpec(SLUG_UPDATE_MORPHE, "Morphe Updates", PluginKind.UPDATE_SOURCE, "morphe", TV_PHONE, defaultEnabled = false, engine = "native:$SLUG_UPDATE_MORPHE"),
        OfficialPluginSpec(SLUG_UPDATE_HOME_ASSISTANT, "Home Assistant Updates", PluginKind.UPDATE_SOURCE, "home_assistant", engine = "native:$SLUG_UPDATE_HOME_ASSISTANT", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_UPDATE_JELLYFIN, "Jellyfin Updates", PluginKind.UPDATE_SOURCE, "jellyfin", engine = "native:$SLUG_UPDATE_JELLYFIN", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_ACTION_LOOP_ASSISTANT, "Action Loop Assistant", PluginKind.AUTONOMOUS_ASSISTANT, "assistant", engine = "js:$SLUG_ACTION_LOOP_ASSISTANT"),
        OfficialPluginSpec(SLUG_NOISE_JANITOR_DIGEST, "Noise Janitor & Digest", PluginKind.AUTONOMOUS_ASSISTANT, "wellbeing", engine = "js:$SLUG_NOISE_JANITOR_DIGEST"),
        OfficialPluginSpec(SLUG_OTP_PARCEL_EXTRACTOR, "OTP & Parcel Extractor", PluginKind.AUTONOMOUS_ASSISTANT, "assistant", PHONE_WIN_WEB, engine = "js:$SLUG_OTP_PARCEL_EXTRACTOR"),
        OfficialPluginSpec(SLUG_SMART_REPLY_DRAFTER, "Smart Reply Drafter", PluginKind.AUTONOMOUS_ASSISTANT, "assistant", PHONE_WIN_WEB, engine = "js:$SLUG_SMART_REPLY_DRAFTER"),
        OfficialPluginSpec(SLUG_BACKUP, "Backup & Restore", PluginKind.SYSTEM_FEATURE, "system", coreProtected = true),
        OfficialPluginSpec(SLUG_DIAGNOSTICS, "Diagnostics & Repairs", PluginKind.SYSTEM_FEATURE, "system", coreProtected = true),
        OfficialPluginSpec(SLUG_UNIVERSAL_SEARCH, "Universal Search", PluginKind.SYSTEM_FEATURE, "system"),
        OfficialPluginSpec(SLUG_WALLPAPER_SCREENSAVER, "Wallpaper & Screensaver", PluginKind.SYSTEM_FEATURE, "personalization", TV_PHONE_WIN),
        OfficialPluginSpec(SLUG_THEMES, "Themes & Palettes", PluginKind.SYSTEM_FEATURE, "personalization"),
        OfficialPluginSpec(SLUG_PROFILES, "Profiles & Access", PluginKind.SYSTEM_FEATURE, "system", TV_PHONE_WIN),
        OfficialPluginSpec(SLUG_WEATHER, "Weather & Air Quality", PluginKind.SYSTEM_FEATURE, "utilities"),
        OfficialPluginSpec(SLUG_PHONE_LINK, "Phone Link", PluginKind.SYSTEM_FEATURE, "connectivity", TV_PHONE_WIN, allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_OIDC_ACCOUNT_SYNC, "OIDC Account Sync", PluginKind.SYSTEM_FEATURE, "connectivity", allowPrivateNetwork = true),
        OfficialPluginSpec(SLUG_TV_STUDIO, "TV Studio", PluginKind.SYSTEM_FEATURE, "personalization", TV_WIN),
        OfficialPluginSpec(SLUG_CALENDAR_SYNC, "Calendar Sync", PluginKind.INTERFACE, "productivity", defaultEnabled = false, engine = "js:$SLUG_CALENDAR_SYNC"),
        OfficialPluginSpec(SLUG_CHAT_WEBHOOKS, "Chat Webhooks", PluginKind.INTERFACE, "notifications", defaultEnabled = false),
        OfficialPluginSpec(SLUG_CLOUDFLARE, "Cloudflare", PluginKind.INTERFACE, "infrastructure", defaultEnabled = false),
        OfficialPluginSpec(SLUG_COMPANION_ADB, "Companion & Wireless ADB Bridge", PluginKind.SYSTEM_FEATURE, "system"),
        OfficialPluginSpec(SLUG_DEVICE_MESH, "Device Mesh & Presence", PluginKind.SYSTEM_FEATURE, "system"),
        OfficialPluginSpec(SLUG_DOCKER_HOST, "Docker Host", PluginKind.INTERFACE, "infrastructure", defaultEnabled = false),
        OfficialPluginSpec(SLUG_FOCUS_DND, "Focus & Do Not Disturb", PluginKind.SYSTEM_FEATURE, "wellbeing", defaultEnabled = false),
        OfficialPluginSpec(SLUG_NEXTCLOUD, "Nextcloud", PluginKind.INTERFACE, "infrastructure", defaultEnabled = false, engine = "js:$SLUG_NEXTCLOUD"),
        OfficialPluginSpec(SLUG_RADIO_LYRICS, "Radio & Synchronized Lyrics", PluginKind.SYSTEM_FEATURE, "media"),
        OfficialPluginSpec(SLUG_SCRUM_BOARD, "Scrum Board & Kanban", PluginKind.SYSTEM_FEATURE, "productivity"),
        OfficialPluginSpec(SLUG_SEARCH_SOURCE_GOOGLE, "Google Search & In-App Deep Search", PluginKind.SYSTEM_FEATURE, "system"),
        OfficialPluginSpec(SLUG_SEARCH_SOURCE_INSTANT_ANSWERS, "Instant Answers & Converters", PluginKind.SYSTEM_FEATURE, "system"),
        OfficialPluginSpec(SLUG_SEARCH_SOURCE_LOCAL_FILES, "Local Files, Calendar & System Settings", PluginKind.SYSTEM_FEATURE, "system", TV_PHONE_WIN),
        OfficialPluginSpec(SLUG_SHARED_SESSIONS, "Shared Sessions & Guest Links", PluginKind.SYSTEM_FEATURE, "system"),
        OfficialPluginSpec(SLUG_SMTP_OUTBOUND, "SMTP Outbound", PluginKind.INTERFACE, "notifications", defaultEnabled = false),
        OfficialPluginSpec(SLUG_TIMERS_ALARMS, "Timers & Alarms", PluginKind.SYSTEM_FEATURE, "productivity"),
        OfficialPluginSpec(SLUG_VAULTWARDEN, "Vaultwarden", PluginKind.INTERFACE, "connectivity", defaultEnabled = false, engine = "js:$SLUG_VAULTWARDEN"),
        OfficialPluginSpec(SLUG_WEBHOOK_GENERIC, "Generic Webhook", PluginKind.INTERFACE, "automation", defaultEnabled = false),
        OfficialPluginSpec(SLUG_WIKI_JS, "Wiki.js", PluginKind.INTERFACE, "productivity", defaultEnabled = false, engine = "js:$SLUG_WIKI_JS"),
    )

    val ALL_SLUGS: Set<String> = ALL.map { it.slug }.toSet()

    val BY_SLUG: Map<String, OfficialPluginSpec> = ALL.associateBy { it.slug }

    fun toManifest(spec: OfficialPluginSpec): PluginManifest {
        val raw = PluginManifest(
            slug = spec.slug,
            name = spec.name,
            version = "1.0.0",
            schemaVersion = "2.1",
            builtin = true,
            removable = if (spec.coreProtected) false else spec.removable,
            coreProtected = spec.coreProtected,
            defaultEnabled = spec.defaultEnabled,
            availability = if (spec.defaultEnabled) PluginAvailability.DEFAULT_ON else PluginAvailability.OPT_IN,
            engine = spec.engine ?: "native:${spec.slug}",
            kind = spec.kind,
            platforms = spec.platforms,
            virtualAppId = spec.virtualAppId,
            category = spec.category,
            allowPrivateNetwork = spec.allowPrivateNetwork,
        )
        return raw.copy(facets = raw.resolvedFacets())
    }

    fun normalizeManifest(manifest: PluginManifest): PluginManifest {
        val spec = BY_SLUG[manifest.slug] ?: return manifest.copy(facets = manifest.resolvedFacets())
        val isCore = spec.coreProtected || manifest.coreProtected
        val resolvedDefault = if (manifest.schemaVersion == "2.1") manifest.defaultEnabled else spec.defaultEnabled
        return manifest.copy(
            builtin = true,
            coreProtected = isCore,
            removable = if (isCore) false else manifest.removable,
            defaultEnabled = resolvedDefault,
            availability = if (resolvedDefault) PluginAvailability.DEFAULT_ON else PluginAvailability.OPT_IN,
            engine = manifest.engine.ifBlank { spec.engine ?: "native:${spec.slug}" },
            facets = manifest.resolvedFacets(),
            allowPrivateNetwork = manifest.allowPrivateNetwork || spec.allowPrivateNetwork,
        )
    }
}
