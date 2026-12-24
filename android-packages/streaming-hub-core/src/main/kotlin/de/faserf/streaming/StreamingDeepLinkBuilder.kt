// SPDX-License-Identifier: MIT
package de.faserf.streaming

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Resolved launch plan for opening a streaming service, title, or search query on a target platform.
 */
data class StreamingLaunchTarget(
    val service: StreamingService,
    val platform: StreamingPlatform,
    val primaryUri: String,
    val fallbackUri: String,
    val preferredPackages: List<String>,
    val storeUri: String? = null,
)

/**
 * Pure JVM deep-link and package resolver for Disney+, Prime Video, and Netflix
 * across Android TV, Android Phone, and Windows Desktop.
 */
object StreamingDeepLinkBuilder {

    fun buildForTitle(
        title: StreamingTitle,
        platform: StreamingPlatform,
    ): StreamingLaunchTarget {
        val service = title.service
        val explicitDeepLink = title.deepLinkUri?.trim()?.takeIf { it.isNotEmpty() }
        val explicitWeb = title.webUrl?.trim()?.takeIf { it.isNotEmpty() }
        val defaultSearch = buildSearchUrl(service, title.title)
        val fallbackUri = explicitWeb ?: defaultSearch
        val primaryUri = when (platform) {
            StreamingPlatform.WINDOWS_DESKTOP -> explicitWeb ?: normalizeHttpsOrFallback(explicitDeepLink, defaultSearch)
            StreamingPlatform.ANDROID_TV,
            StreamingPlatform.ANDROID_PHONE,
            -> explicitDeepLink ?: fallbackUri
        }
        val pkgs = service.packagesFor(platform)
        return StreamingLaunchTarget(
            service = service,
            platform = platform,
            primaryUri = primaryUri,
            fallbackUri = fallbackUri,
            preferredPackages = pkgs,
            storeUri = pkgs.firstOrNull()?.let { "market://details?id=$it" },
        )
    }

    fun buildForServiceHome(
        service: StreamingService,
        platform: StreamingPlatform,
    ): StreamingLaunchTarget {
        val pkgs = service.packagesFor(platform)
        return StreamingLaunchTarget(
            service = service,
            platform = platform,
            primaryUri = service.webHomeUrl,
            fallbackUri = service.webHomeUrl,
            preferredPackages = pkgs,
            storeUri = pkgs.firstOrNull()?.let { "market://details?id=$it" },
        )
    }

    fun buildForSearch(
        service: StreamingService,
        query: String,
        platform: StreamingPlatform,
    ): StreamingLaunchTarget {
        val searchUrl = buildSearchUrl(service, query)
        val pkgs = service.packagesFor(platform)
        return StreamingLaunchTarget(
            service = service,
            platform = platform,
            primaryUri = searchUrl,
            fallbackUri = searchUrl,
            preferredPackages = pkgs,
            storeUri = pkgs.firstOrNull()?.let { "market://details?id=$it" },
        )
    }

    fun buildSearchUrl(service: StreamingService, query: String): String {
        val clean = query.trim()
        if (clean.isEmpty()) return service.webHomeUrl
        val encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8.name())
        return when (service) {
            StreamingService.NETFLIX -> "https://www.netflix.com/search?q=$encoded"
            StreamingService.DISNEY_PLUS -> "https://www.disneyplus.com/search?q=$encoded"
            StreamingService.PRIME_VIDEO -> "https://www.primevideo.com/search/ref=atv_nb_sr?phrase=$encoded"
        }
    }

    fun buildTitleUrl(service: StreamingService, externalId: String): String {
        val clean = externalId.trim()
        if (clean.isEmpty()) return service.webHomeUrl
        val encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8.name())
        return when (service) {
            StreamingService.NETFLIX -> "https://www.netflix.com/title/$encoded"
            StreamingService.DISNEY_PLUS -> "https://www.disneyplus.com/video/$encoded"
            StreamingService.PRIME_VIDEO -> "https://www.primevideo.com/detail/$encoded"
        }
    }

    fun normalizeHttpsOrFallback(candidate: String?, fallback: String): String {
        val clean = candidate?.trim().orEmpty()
        return if (clean.startsWith("https://", ignoreCase = true) || clean.startsWith("http://", ignoreCase = true)) {
            clean
        } else {
            fallback
        }
    }
}
