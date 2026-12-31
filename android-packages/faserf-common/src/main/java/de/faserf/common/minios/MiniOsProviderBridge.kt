// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common.minios

import de.faserf.plugin.AudioSourceProvider
import de.faserf.plugin.AutomationProvider
import de.faserf.plugin.ConnectorInterfaceProvider
import de.faserf.plugin.InlinePreviewProvider
import de.faserf.plugin.MediaCatalogProvider
import de.faserf.plugin.NotificationAssistantProvider
import de.faserf.plugin.NotificationSourceProvider
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.plugin.SmartHomeInterfaceProvider
import de.faserf.plugin.UpdateSourceProvider
import de.faserf.plugin.VirtualAppContribution

/**
 * Lightweight cross-module runtime bridge exposing [MiniOsKernel] plugin state and
 * all typed provider facets to feature modules (`:feature:cinema`, `:feature:media-hub-ecosystem`,
 * `:feature:integrations`, `:app`, `:app-desktop`) without coupling them to `:feature:plugin-store`.
 */
object MiniOsProviderBridge {
    private val alwaysActiveSlugs = setOf("app-store", "settings")

    @Volatile
    private var activeChecker: (String) -> Boolean = { true }

    @Volatile
    private var virtualAppsProvider: () -> List<Pair<String, VirtualAppContribution>> = { emptyList() }

    @Volatile
    private var mediaCatalogsProvider: () -> List<Pair<String, MediaCatalogProvider>> = { emptyList() }

    @Volatile
    private var audioSourcesProvider: () -> List<Pair<String, AudioSourceProvider>> = { emptyList() }

    @Volatile
    private var smartHomeProvider: () -> List<Pair<String, SmartHomeInterfaceProvider>> = { emptyList() }

    @Volatile
    private var connectorsProvider: () -> List<Pair<String, ConnectorInterfaceProvider>> = { emptyList() }

    @Volatile
    private var automationsProvider: () -> List<Pair<String, AutomationProvider>> = { emptyList() }

    @Volatile
    private var notificationAssistantsProvider: () -> List<Pair<String, NotificationAssistantProvider>> = { emptyList() }

    @Volatile
    private var notificationSourcesProvider: () -> List<Pair<String, NotificationSourceProvider>> = { emptyList() }

    @Volatile
    private var updateSourcesProvider: () -> List<Pair<String, UpdateSourceProvider>> = { emptyList() }

    @Volatile
    private var settingsProvidersProvider: () -> List<Pair<String, PluginSettingsProvider>> = { emptyList() }

    @Volatile
    private var inlinePreviewsProvider: () -> List<Pair<String, InlinePreviewProvider>> = { emptyList() }

    fun bind(
        isPluginActive: (String) -> Boolean,
        mediaCatalogs: () -> List<Pair<String, MediaCatalogProvider>> = { emptyList() },
        audioSources: () -> List<Pair<String, AudioSourceProvider>> = { emptyList() },
        smartHomeInterfaces: () -> List<Pair<String, SmartHomeInterfaceProvider>> = { emptyList() },
        connectorInterfaces: () -> List<Pair<String, ConnectorInterfaceProvider>> = { emptyList() },
        automationProviders: () -> List<Pair<String, AutomationProvider>> = { emptyList() },
        virtualApps: () -> List<Pair<String, VirtualAppContribution>> = { emptyList() },
        notificationAssistants: () -> List<Pair<String, NotificationAssistantProvider>> = { emptyList() },
        notificationSources: () -> List<Pair<String, NotificationSourceProvider>> = { emptyList() },
        updateSources: () -> List<Pair<String, UpdateSourceProvider>> = { emptyList() },
        settingsProviders: () -> List<Pair<String, PluginSettingsProvider>> = { emptyList() },
        inlinePreviews: () -> List<Pair<String, InlinePreviewProvider>> = { emptyList() },
    ) {
        activeChecker = isPluginActive
        virtualAppsProvider = virtualApps
        mediaCatalogsProvider = mediaCatalogs
        audioSourcesProvider = audioSources
        smartHomeProvider = smartHomeInterfaces
        connectorsProvider = connectorInterfaces
        automationsProvider = automationProviders
        notificationAssistantsProvider = notificationAssistants
        notificationSourcesProvider = notificationSources
        updateSourcesProvider = updateSources
        settingsProvidersProvider = settingsProviders
        inlinePreviewsProvider = inlinePreviews
    }

    /** Returns `true` if [slug] is currently installed, enabled, and supported on this platform. */
    fun isPluginActive(slug: String): Boolean {
        val clean = slug.trim().lowercase()
        if (clean.isEmpty() || clean in alwaysActiveSlugs) return true
        return activeChecker(clean)
    }

    fun virtualApps(): List<Pair<String, VirtualAppContribution>> = virtualAppsProvider()
    fun mediaCatalogs(): List<Pair<String, MediaCatalogProvider>> = mediaCatalogsProvider()
    fun audioSources(): List<Pair<String, AudioSourceProvider>> = audioSourcesProvider()
    fun smartHomeInterfaces(): List<Pair<String, SmartHomeInterfaceProvider>> = smartHomeProvider()
    fun connectorInterfaces(): List<Pair<String, ConnectorInterfaceProvider>> = connectorsProvider()
    fun automationProviders(): List<Pair<String, AutomationProvider>> = automationsProvider()
    fun notificationAssistants(): List<Pair<String, NotificationAssistantProvider>> = notificationAssistantsProvider()
    fun notificationSources(): List<Pair<String, NotificationSourceProvider>> = notificationSourcesProvider()
    fun updateSources(): List<Pair<String, UpdateSourceProvider>> = updateSourcesProvider()
    fun settingsProviders(): List<Pair<String, PluginSettingsProvider>> = settingsProvidersProvider()
    fun inlinePreviews(): List<Pair<String, InlinePreviewProvider>> = inlinePreviewsProvider()

    fun resetForTests() {
        activeChecker = { true }
        virtualAppsProvider = { emptyList() }
        mediaCatalogsProvider = { emptyList() }
        audioSourcesProvider = { emptyList() }
        smartHomeProvider = { emptyList() }
        connectorsProvider = { emptyList() }
        automationsProvider = { emptyList() }
        notificationAssistantsProvider = { emptyList() }
        notificationSourcesProvider = { emptyList() }
        updateSourcesProvider = { emptyList() }
        settingsProvidersProvider = { emptyList() }
        inlinePreviewsProvider = { emptyList() }
    }
}
