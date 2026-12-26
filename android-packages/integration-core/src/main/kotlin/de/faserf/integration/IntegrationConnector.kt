// SPDX-License-Identifier: MIT
package de.faserf.integration

/**
 * Unified SPI implemented by every native or hybrid integration in the launcher.
 * Keeps discovery, health checks, widget feeds, quick actions, and embedded PWAs uniform.
 */
interface IntegrationConnector {
    val id: IntegrationId
    val displayName: String
    val connectionMode: ConnectionMode

    fun isConfigured(): Boolean

    suspend fun healthCheck(): IntegrationHealth

    suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot

    fun pwaLaunchSpec(): PwaLaunchSpec? = null

    fun quickActions(): List<IntegrationQuickAction> = emptyList()

    suspend fun executeQuickAction(actionId: String): Result<String> =
        Result.failure(UnsupportedOperationException("Action $actionId not supported by ${id.slug}"))
}

/** In-memory registry of active connectors for UI, widget ranking, and Settings. */
class IntegrationRegistry(connectors: List<IntegrationConnector> = emptyList()) {
    private val map = linkedMapOf<IntegrationId, IntegrationConnector>()

    init {
        connectors.forEach { register(it) }
    }

    fun register(connector: IntegrationConnector) {
        map[connector.id] = connector
    }

    fun get(id: IntegrationId): IntegrationConnector? = map[id]

    fun byPluginSlug(slug: String): IntegrationConnector? =
        map.values.firstOrNull { it.id.pluginSlug.equals(slug.trim(), ignoreCase = true) }

    fun all(): List<IntegrationConnector> = map.values.toList()

    fun configured(): List<IntegrationConnector> = map.values.filter { it.isConfigured() }
}
