// SPDX-License-Identifier: MIT
package de.faserf.integration

/** Pure-JVM metric entry shown inside a native integration detail sheet. */
data class ConnectorDetailMetric(
    val id: String,
    val label: String,
    val value: String,
    val isAlert: Boolean = false,
)

/** Pure-JVM item section shown inside a native integration detail sheet. */
data class ConnectorDetailItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val badge: String = "",
    val metrics: List<ConnectorDetailMetric> = emptyList(),
    val actions: List<IntegrationQuickAction> = emptyList(),
)

/** Full detail snapshot returned for native integration inspection across Android and Desktop. */
data class ConnectorDetailSnapshot(
    val id: IntegrationId,
    val title: String,
    val status: HealthStatus,
    val mode: ConnectionMode,
    val summary: String = "",
    val items: List<ConnectorDetailItem> = emptyList(),
    val metrics: List<ConnectorDetailMetric> = emptyList(),
    val quickActions: List<IntegrationQuickAction> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Unified SPI implemented by every native or hybrid integration in the launcher.
 * Keeps discovery, health checks, widget feeds, detail sheets, quick actions, and PWAs uniform.
 */
interface IntegrationConnector {
    val id: IntegrationId
    val displayName: String
    val connectionMode: ConnectionMode

    fun isConfigured(): Boolean

    suspend fun healthCheck(): IntegrationHealth

    suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot

    suspend fun fetchDetailSnapshot(): ConnectorDetailSnapshot {
        val health = healthCheck()
        val widget = fetchWidgetSnapshot()
        val actions = quickActions().ifEmpty { widget.quickActions }
        val detailMetrics = widget.metrics.mapIndexed { idx, metric ->
            ConnectorDetailMetric(
                id = "${id.slug}_m_$idx",
                label = metric.label,
                value = metric.value,
                isAlert = metric.isAlert,
            )
        }
        return ConnectorDetailSnapshot(
            id = id,
            title = displayName,
            status = health.status,
            mode = health.mode,
            summary = widget.subtitle.ifBlank { health.detail },
            items = listOf(
                ConnectorDetailItem(
                    id = "${id.slug}_overview",
                    title = widget.title.ifBlank { displayName },
                    subtitle = widget.subtitle,
                    badge = widget.badge,
                    metrics = detailMetrics,
                    actions = actions,
                ),
            ),
            metrics = detailMetrics,
            quickActions = actions,
            updatedAtMs = widget.updatedAtMs,
        )
    }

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
