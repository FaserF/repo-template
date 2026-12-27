// SPDX-License-Identifier: MIT
package de.faserf.appstore

/**
 * Curated cross-platform catalog covering Android TV, Android Phone, and Windows Desktop.
 * Uses only public package identifiers, public repositories, and official WinGet IDs.
 */
object CuratedStoreCatalog {
    private val TV_AND_PHONE = setOf(StorePlatform.ANDROID_TV, StorePlatform.ANDROID_PHONE)
    private val ALL_PLATFORMS = StorePlatform.entries.toSet()

    val entries: List<StoreAppListing> = listOf(
        // Streaming
        StoreAppListing(
            id = "com.netflix.ninja",
            title = "Netflix",
            developer = "Netflix, Inc.",
            summary = "Movies, series, and originals across TV, phone, and desktop.",
            backend = StoreBackend.PLAY_MARKET,
            category = StoreCategory.STREAMING,
            platforms = setOf(StorePlatform.ANDROID_TV, StorePlatform.WINDOWS_DESKTOP),
            iconUrl = "https://github.com/Netflix.png?size=128",
            webUrl = "https://www.netflix.com",
            wingetId = "9WZDNCRFJ3TJ",
            featured = true,
            rating = 4.4,
        ),
        StoreAppListing(
            id = "com.netflix.mediaclient",
            title = "Netflix (Mobile)",
            developer = "Netflix, Inc.",
            summary = "Mobile streaming with offline downloads and Cast control.",
            backend = StoreBackend.PLAY_MARKET,
            category = StoreCategory.STREAMING,
            platforms = setOf(StorePlatform.ANDROID_PHONE),
            iconUrl = "https://github.com/Netflix.png?size=128",
            webUrl = "https://www.netflix.com",
            featured = false,
            rating = 4.3,
        ),
        StoreAppListing(
            id = "com.disney.disneyplus",
            title = "Disney+",
            developer = "Disney",
            summary = "Disney, Pixar, Marvel, Star Wars, and National Geographic.",
            backend = StoreBackend.PLAY_MARKET,
            category = StoreCategory.STREAMING,
            platforms = ALL_PLATFORMS,
            iconUrl = "https://github.com/disney.png?size=128",
            webUrl = "https://www.disneyplus.com",
            wingetId = "9NXQXXLFST89",
            featured = true,
            rating = 4.4,
        ),
        StoreAppListing(
            id = "com.amazon.amazonvideo.livingroom",
            title = "Prime Video",
            developer = "Amazon Mobile LLC",
            summary = "Stream Prime originals, films, and live sports on TV and desktop.",
            backend = StoreBackend.PLAY_MARKET,
            category = StoreCategory.STREAMING,
            platforms = setOf(StorePlatform.ANDROID_TV, StorePlatform.WINDOWS_DESKTOP),
            iconUrl = "https://github.com/amzn.png?size=128",
            webUrl = "https://www.primevideo.com",
            wingetId = "9P6RC76MSMMJ",
            featured = true,
            rating = 4.2,
        ),
        // Media & Players
        StoreAppListing(
            id = "org.jellyfin.androidtv",
            title = "Jellyfin for Android TV",
            developer = "Jellyfin",
            summary = "Open-source self-hosted media streaming client for TV.",
            backend = StoreBackend.GITHUB_RELEASES,
            category = StoreCategory.MEDIA,
            platforms = setOf(StorePlatform.ANDROID_TV),
            githubRepo = "jellyfin/jellyfin-androidtv",
            iconUrl = "https://github.com/jellyfin.png?size=128",
            webUrl = "https://jellyfin.org",
            featured = true,
            rating = 4.7,
        ),
        StoreAppListing(
            id = "org.jellyfin.mobile",
            title = "Jellyfin Media Player",
            developer = "Jellyfin",
            summary = "Open-source Jellyfin client for mobile and Windows desktop.",
            backend = StoreBackend.FDROID,
            category = StoreCategory.MEDIA,
            platforms = setOf(StorePlatform.ANDROID_PHONE, StorePlatform.WINDOWS_DESKTOP),
            githubRepo = "jellyfin/jellyfin-media-player",
            iconUrl = "https://github.com/jellyfin.png?size=128",
            wingetId = "Jellyfin.JellyfinMediaPlayer",
            webUrl = "https://jellyfin.org",
            featured = true,
            rating = 4.6,
        ),
        StoreAppListing(
            id = "org.videolan.vlc",
            title = "VLC Media Player",
            developer = "VideoLAN",
            summary = "Universal open-source audio and video player.",
            backend = StoreBackend.FDROID,
            category = StoreCategory.MEDIA,
            platforms = ALL_PLATFORMS,
            iconUrl = "https://github.com/videolan.png?size=128",
            wingetId = "VideoLAN.VLC",
            webUrl = "https://www.videolan.org/vlc/",
            featured = true,
            rating = 4.8,
        ),
        StoreAppListing(
            id = "com.spotify.tv.android",
            title = "Spotify",
            developer = "Spotify AB",
            summary = "Music, podcasts, and Spotify Connect across living room and desk.",
            backend = StoreBackend.PLAY_MARKET,
            category = StoreCategory.MEDIA,
            platforms = ALL_PLATFORMS,
            iconUrl = "https://github.com/spotify.png?size=128",
            wingetId = "Spotify.Spotify",
            webUrl = "https://open.spotify.com",
            featured = true,
            rating = 4.5,
        ),
        // Smart Home
        StoreAppListing(
            id = "io.homeassistant.companion.android",
            title = "Home Assistant Companion",
            developer = "Home Assistant",
            summary = "Native smart home dashboard, sensors, and notifications.",
            backend = StoreBackend.GITHUB_RELEASES,
            category = StoreCategory.SMART_HOME,
            platforms = ALL_PLATFORMS,
            githubRepo = "home-assistant/android",
            iconUrl = "https://github.com/home-assistant.png?size=128",
            wingetId = "HomeAssistant.Desktop",
            webUrl = "https://www.home-assistant.io",
            featured = true,
            rating = 4.7,
        ),
        StoreAppListing(
            id = "com.mqttexplorer.desktop",
            title = "MQTT Explorer",
            developer = "Thomas Nordquist",
            summary = "Visual MQTT topic inspector for smart home diagnostics.",
            backend = StoreBackend.WINGET,
            category = StoreCategory.SMART_HOME,
            platforms = setOf(StorePlatform.WINDOWS_DESKTOP),
            githubRepo = "thomasnordquist/MQTT-Explorer",
            iconUrl = "https://github.com/thomasnordquist.png?size=128",
            wingetId = "ThomasNordquist.MQTT-Explorer",
            webUrl = "https://mqtt-explorer.com",
            featured = false,
            rating = 4.6,
        ),
        // Messaging
        StoreAppListing(
            id = "org.telegram.messenger",
            title = "Telegram",
            developer = "Telegram FZ-LLC",
            summary = "Fast, cloud-synced messaging with bots and channels.",
            backend = StoreBackend.GITHUB_RELEASES,
            category = StoreCategory.MESSAGING,
            platforms = setOf(StorePlatform.ANDROID_PHONE, StorePlatform.WINDOWS_DESKTOP),
            githubRepo = "DrKLO/Telegram",
            iconUrl = "https://github.com/TelegramDesktop.png?size=128",
            wingetId = "Telegram.TelegramDesktop",
            webUrl = "https://telegram.org",
            featured = true,
            rating = 4.6,
        ),
        StoreAppListing(
            id = "com.whatsapp",
            title = "WhatsApp",
            developer = "WhatsApp LLC",
            summary = "End-to-end encrypted messaging and calls.",
            backend = StoreBackend.PLAY_MARKET,
            category = StoreCategory.MESSAGING,
            platforms = setOf(StorePlatform.ANDROID_PHONE, StorePlatform.WINDOWS_DESKTOP),
            iconUrl = "https://github.com/WhatsApp.png?size=128",
            wingetId = "9NKSQGP7F2NH",
            webUrl = "https://www.whatsapp.com",
            featured = true,
            rating = 4.4,
        ),
        StoreAppListing(
            id = "org.thoughtcrime.securesms",
            title = "Signal",
            developer = "Signal Foundation",
            summary = "Privacy-first encrypted messaging and voice/video calling.",
            backend = StoreBackend.GITHUB_RELEASES,
            category = StoreCategory.MESSAGING,
            platforms = setOf(StorePlatform.ANDROID_PHONE, StorePlatform.WINDOWS_DESKTOP),
            githubRepo = "signalapp/Signal-Android",
            iconUrl = "https://github.com/signalapp.png?size=128",
            wingetId = "OpenWhisperSystems.Signal",
            webUrl = "https://signal.org",
            featured = false,
            rating = 4.7,
        ),
        // Utilities
        StoreAppListing(
            id = "org.fdroid.fdroid",
            title = "F-Droid",
            developer = "F-Droid Contributors",
            summary = "Free and open-source Android app repository client.",
            backend = StoreBackend.FDROID,
            category = StoreCategory.UTILITIES,
            platforms = TV_AND_PHONE,
            iconUrl = "https://github.com/f-droid.png?size=128",
            webUrl = "https://f-droid.org",
            featured = true,
            rating = 4.8,
        ),
        StoreAppListing(
            id = "com.tailscale.ipn",
            title = "Tailscale",
            developer = "Tailscale Inc.",
            summary = "Zero-config WireGuard mesh VPN for secure device connectivity.",
            backend = StoreBackend.PLAY_MARKET,
            category = StoreCategory.UTILITIES,
            platforms = ALL_PLATFORMS,
            iconUrl = "https://github.com/tailscale.png?size=128",
            wingetId = "Tailscale.Tailscale",
            webUrl = "https://tailscale.com",
            featured = false,
            rating = 4.7,
        ),
        StoreAppListing(
            id = "moe.shizuku.privileged.api",
            title = "Shizuku",
            developer = "RikkaApps",
            summary = "Provides privileged system APIs for silent app installs without root.",
            backend = StoreBackend.GITHUB_RELEASES,
            category = StoreCategory.UTILITIES,
            platforms = TV_AND_PHONE,
            githubRepo = "RikkaApps/Shizuku",
            iconUrl = "https://github.com/RikkaApps.png?size=128",
            webUrl = "https://shizuku.rikka.app",
            featured = false,
            rating = 4.8,
        ),
        // Gaming (curated open-source Android games)
        StoreAppListing(id = "org.lichess.mobileapp", title = "Lichess", developer = "Lichess Contributors", summary = "Free open-source chess, puzzles, and tournaments.", backend = StoreBackend.FDROID, category = StoreCategory.GAMING, platforms = TV_AND_PHONE, iconUrl = "https://github.com/lichess-org.png?size=128", webUrl = "https://lichess.org", featured = true, rating = 4.9),
        StoreAppListing(id = "com.shatteredpixel.shatteredpixeldungeon", title = "Shattered Pixel Dungeon", developer = "00-Evan", summary = "Traditional roguelike RPG with pixel art and deep replayability.", backend = StoreBackend.GITHUB_RELEASES, category = StoreCategory.GAMING, platforms = TV_AND_PHONE, githubRepo = "00-Evan/shattered-pixel-dungeon", iconUrl = "https://github.com/00-Evan.png?size=128", webUrl = "https://shatteredpixel.com", featured = true, rating = 4.9),
        StoreAppListing(id = "org.supertuxkart.stk", title = "SuperTuxKart", developer = "SuperTuxKart Team", summary = "Open-source 3D arcade kart racer with controller support.", backend = StoreBackend.FDROID, category = StoreCategory.GAMING, platforms = ALL_PLATFORMS, iconUrl = "https://github.com/supertuxkart.png?size=128", webUrl = "https://supertuxkart.net", rating = 4.6),
        StoreAppListing(id = "com.unciv.app", title = "Unciv", developer = "yairm210", summary = "Open-source 4X turn-based strategy game inspired by Civ V.", backend = StoreBackend.GITHUB_RELEASES, category = StoreCategory.GAMING, platforms = TV_AND_PHONE, githubRepo = "yairm210/Unciv", iconUrl = "https://github.com/yairm210.png?size=128", webUrl = "https://github.com/yairm210/Unciv", rating = 4.8),
        StoreAppListing(id = "io.anuke.mindustry", title = "Mindustry", developer = "Anuken", summary = "Automation tower-defense sandbox strategy game.", backend = StoreBackend.GITHUB_RELEASES, category = StoreCategory.GAMING, platforms = ALL_PLATFORMS, githubRepo = "Anuken/Mindustry", iconUrl = "https://github.com/Anuken.png?size=128", webUrl = "https://mindustrygame.github.io", rating = 4.8),
        StoreAppListing(id = "name.boyle.chris.sgtpuzzles", title = "Simon Tatham's Puzzles", developer = "Chris Boyle", summary = "40+ offline logic puzzles with clean touch and D-Pad support.", backend = StoreBackend.FDROID, category = StoreCategory.GAMING, platforms = TV_AND_PHONE, iconUrl = "https://github.com/chrisboyle.png?size=128", webUrl = "https://www.chiark.greenend.org.uk/~sgtatham/puzzles/", rating = 4.7),
    )

    fun forPlatform(
        platform: StorePlatform,
        category: StoreCategory? = null,
        featuredOnly: Boolean = false,
    ): List<StoreAppListing> = entries.filter { item ->
        platform in item.platforms &&
            (category == null || item.category == category) &&
            (!featuredOnly || item.featured)
    }

    fun search(
        query: String,
        platform: StorePlatform? = null,
        limit: Int = 25,
    ): List<StoreAppListing> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return entries.filter { item ->
            (platform == null || platform in item.platforms) && (
                item.title.lowercase().contains(needle) ||
                    item.id.lowercase().contains(needle) ||
                    item.developer.lowercase().contains(needle) ||
                    item.summary.lowercase().contains(needle) ||
                    item.category.label.lowercase().contains(needle)
                )
        }.take(limit.coerceAtLeast(1))
    }

    fun findById(id: String): StoreAppListing? =
        entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
}
