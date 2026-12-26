// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

data class HeroSlideAction(
    val id: String,
    val label: String,
    val deepLink: String,
    val isPrimary: Boolean = false,
)

data class HeroSlide(
    val id: String,
    val providerId: String,
    val sourceLabel: String,
    val title: String,
    val subtitle: String = "",
    val overview: String = "",
    val backdropUrl: String,
    val logoUrl: String = "",
    val libraryName: String = "",
    val rating: String = "",
    val year: String = "",
    val qualityBadges: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val continuityMilestone: String = "",
    val continuityBadge: String = "",
    val accentHex: String = "#38BDF8",
    val priority: Int = 50,
    val ttlMs: Long = 3_600_000L,
    val deepLink: String = "",
    val trailerUrl: String = "",
    val actions: List<HeroSlideAction> = emptyList(),
    val metadata: Map<String, String> = emptyMap(),
)

interface HeroCarouselProvider {
    val providerId: String
    val displayName: String
    val defaultPriority: Int
    suspend fun fetchSlides(limit: Int = 6): List<HeroSlide>
}

/**
 * Thread-safe registry merging [HeroSlide] items contributed by built-in providers
 * and external `hero_carousel` launcher plugins, ordered by priority and deduplicated.
 */
class HeroCarouselRegistry {
    private val providers = ConcurrentHashMap<String, HeroCarouselProvider>()
    private val disabledIds = ConcurrentHashMap.newKeySet<String>()

    fun register(provider: HeroCarouselProvider) {
        providers[provider.providerId] = provider
    }

    fun unregister(providerId: String) {
        providers.remove(providerId)
        disabledIds.remove(providerId)
    }

    fun setEnabled(providerId: String, enabled: Boolean) {
        if (enabled) disabledIds.remove(providerId) else disabledIds.add(providerId)
    }

    fun isEnabled(providerId: String): Boolean = providerId !in disabledIds

    fun registeredProviders(): List<HeroCarouselProvider> =
        providers.values.sortedByDescending { it.defaultPriority }

    suspend fun collectSlides(
        perProviderLimit: Int = 6,
        totalLimit: Int = 18,
        activeProviderFilter: String? = null,
    ): List<HeroSlide> {
        val active = providers.values
            .filter { it.providerId !in disabledIds }
            .filter { activeProviderFilter == null || it.providerId.equals(activeProviderFilter, ignoreCase = true) }
            .sortedByDescending { it.defaultPriority }

        val merged = mutableListOf<HeroSlide>()
        val seenIds = mutableSetOf<String>()
        val seenTitles = mutableSetOf<String>()
        for (provider in active) {
            val slides = try {
                provider.fetchSlides(perProviderLimit)
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                emptyList()
            }
            for (slide in slides) {
                if (slide.backdropUrl.isBlank()) continue
                val normTitle = slide.title.trim().lowercase()
                if (!seenIds.add(slide.id)) continue
                if (normTitle.isNotEmpty() && !seenTitles.add(normTitle)) continue
                merged.add(slide)
            }
        }
        return merged.sortedByDescending { it.priority }.take(totalLimit)
    }
}
