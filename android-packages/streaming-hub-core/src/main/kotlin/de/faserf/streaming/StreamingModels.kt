// SPDX-License-Identifier: MIT
package de.faserf.streaming

/**
 * Supported external subscription streaming services unified by Streaming Hub.
 */
enum class StreamingService(
    val id: String,
    val displayName: String,
    val tmdbProviderIds: Set<Int>,
    val tvPackages: List<String>,
    val phonePackages: List<String>,
    val webHomeUrl: String,
    val accentHex: Long,
    val windowsTargets: List<String> = listOf(webHomeUrl),
) {
    DISNEY_PLUS(
        id = "disney_plus",
        displayName = "Disney+",
        tmdbProviderIds = setOf(337),
        tvPackages = listOf("com.disney.disneyplus"),
        phonePackages = listOf("com.disney.disneyplus"),
        webHomeUrl = "https://www.disneyplus.com/home",
        accentHex = 0xFF113CCFL,
        windowsTargets = listOf("disneyplus://", "https://www.disneyplus.com/home"),
    ),
    PRIME_VIDEO(
        id = "prime_video",
        displayName = "Prime Video",
        tmdbProviderIds = setOf(9, 119),
        tvPackages = listOf("com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"),
        phonePackages = listOf("com.amazon.avod.thirdpartyclient", "com.amazon.amazonvideo.livingroom"),
        webHomeUrl = "https://www.primevideo.com/",
        accentHex = 0xFF00A8E1L,
        windowsTargets = listOf("primevideo://", "https://www.primevideo.com/"),
    ),
    NETFLIX(
        id = "netflix",
        displayName = "Netflix",
        tmdbProviderIds = setOf(8),
        tvPackages = listOf("com.netflix.ninja", "com.netflix.mediaclient"),
        phonePackages = listOf("com.netflix.mediaclient", "com.netflix.ninja"),
        webHomeUrl = "https://www.netflix.com/browse",
        accentHex = 0xFFE50914L,
        windowsTargets = listOf("netflix://", "https://www.netflix.com/browse"),
    ),
    ;

    val allPackages: Set<String>
        get() = (tvPackages + phonePackages).toSet()

    fun packagesFor(platform: StreamingPlatform): List<String> = when (platform) {
        StreamingPlatform.ANDROID_TV -> tvPackages
        StreamingPlatform.ANDROID_PHONE -> phonePackages
        StreamingPlatform.WINDOWS_DESKTOP -> windowsTargets
    }

    companion object {
        fun fromPackage(packageName: String?): StreamingService? {
            val clean = packageName?.trim()?.lowercase().orEmpty()
            if (clean.isEmpty()) return null
            return entries.firstOrNull { svc -> svc.allPackages.any { it == clean } }
        }

        fun fromId(id: String?): StreamingService? {
            val clean = id?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == clean }
        }

        fun fromTmdbProviderId(providerId: Int): StreamingService? =
            entries.firstOrNull { providerId in it.tmdbProviderIds }
    }
}

/**
 * Target device platform used to resolve launch intents and deep links.
 */
enum class StreamingPlatform {
    ANDROID_TV,
    ANDROID_PHONE,
    WINDOWS_DESKTOP,
}

/**
 * High-level catalog item category.
 */
enum class StreamingContentType(val wireName: String) {
    MOVIE("movie"),
    SERIES("tv"),
    EPISODE("episode"),
    UNKNOWN("unknown"),
    ;

    companion object {
        fun fromWire(value: String?): StreamingContentType = when (value?.trim()?.lowercase()) {
            "movie", "film" -> MOVIE
            "tv", "series", "show" -> SERIES
            "episode" -> EPISODE
            else -> UNKNOWN
        }
    }
}

/**
 * Origin of a streaming catalog entry, ordered conceptually by freshness/intent strength.
 */
enum class StreamingSource(val baseWeight: Double) {
    MEDIA_SESSION(130.0),
    WATCH_NEXT(90.0),
    PREVIEW_CHANNEL(70.0),
    TMDB_SEARCH(60.0),
    TMDB_TRENDING(40.0),
    DEEP_LINK_CURATED(25.0),
}

/**
 * Availability metadata indicating where a title can be streamed in a region.
 */
data class ProviderAvailability(
    val service: StreamingService,
    val region: String,
    val deepLinkUrl: String? = null,
    val isFlatrate: Boolean = true,
    val isRentOrBuy: Boolean = false,
)

/**
 * Unified streaming title record shared across Android TV, Android Phone, and Desktop.
 */
data class StreamingTitle(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val service: StreamingService,
    val contentType: StreamingContentType = StreamingContentType.UNKNOWN,
    val source: StreamingSource = StreamingSource.TMDB_TRENDING,
    val tmdbId: Int? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val deepLinkUri: String? = null,
    val webUrl: String? = null,
    val rating: Double? = null,
    val year: Int? = null,
    val progressRatio: Float? = null,
    val lastInteractionMs: Long = 0L,
    val availabilities: List<ProviderAvailability> = emptyList(),
    val rankScore: Double = 0.0,
) {
    val isInProgress: Boolean
        get() = source == StreamingSource.MEDIA_SESSION ||
            source == StreamingSource.WATCH_NEXT ||
            (progressRatio != null && progressRatio in 0.01f..0.98f)
}

/**
 * Curated horizontal shelf returned by the catalog merger and plugin SPI.
 */
data class StreamingShelf(
    val id: String,
    val title: String,
    val service: StreamingService? = null,
    val items: List<StreamingTitle> = emptyList(),
)

/**
 * Runtime configuration for Streaming Hub discovery and provider filtering.
 */
data class StreamingConfig(
    val enabled: Boolean = true,
    val enableDisneyPlus: Boolean = true,
    val enablePrimeVideo: Boolean = true,
    val enableNetflix: Boolean = true,
    val regionCode: String = "DE",
    val useSeerrProxy: Boolean = true,
    val enableTvContract: Boolean = true,
    val seerrUrl: String = "",
    val seerrApiKey: String = "",
    val tmdbApiToken: String = "",
    val mediaHubUrl: String = "",
    val mediaHubToken: String = "",
) {
    fun enabledServices(): Set<StreamingService> = buildSet {
        if (enableDisneyPlus) add(StreamingService.DISNEY_PLUS)
        if (enablePrimeVideo) add(StreamingService.PRIME_VIDEO)
        if (enableNetflix) add(StreamingService.NETFLIX)
    }

    fun normalizedRegion(): String = regionCode.trim().uppercase().ifEmpty { "DE" }

    fun effectiveProxyBaseUrl(): String =
        seerrUrl.trim().trimEnd('/').ifEmpty { mediaHubUrl.trim().trimEnd('/') }
}
