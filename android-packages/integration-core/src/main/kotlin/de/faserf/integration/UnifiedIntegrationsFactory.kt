// SPDX-License-Identifier: MIT
package de.faserf.integration

import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitReachability
import de.faserf.network.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import kotlin.math.max

/** Per-connector endpoint and HA-bridge configuration (pure JVM, zero hardcoded hostnames). */
data class IntegrationEndpointConfig(
    val directUrl: String = "",
    val apiKey: String = "",
    val haDomain: String = "",
    val haPanelPath: String? = null,
    val healthPath: String = "/health",
    val localEnabled: Boolean = false,
)

/** Unified commute-buffer advice computed from walk time, live delay, and rain probability. */
data class CommuteBufferAdvice(
    val station: String,
    val walkMinutes: Int,
    val delayMinutes: Int,
    val rainProbabilityPct: Int,
    val weatherBufferMinutes: Int,
    val departureInMinutes: Int,
    val leaveInMinutes: Int,
    val reachability: TransitReachability,
    val summary: String,
)

/**
 * Pure-JVM factory registering all 13 canonical [IntegrationId] connectors with dual-mode
 * Direct / Home Assistant bridge / Local OS resolution and native detail snapshots.
 */
object UnifiedIntegrationsFactory {
    data class Spec(
        val id: IntegrationId,
        val displayName: String,
        val defaultHaDomain: String,
        val defaultHaPanelPath: String?,
        val defaultHealthPath: String,
        val supportsLocalOs: Boolean = false,
        val actions: List<IntegrationQuickAction> = emptyList(),
    )

    val ALL_SPECS: List<Spec> = listOf(
        Spec(
            id = IntegrationId.TAILSCALE,
            displayName = "Tailscale",
            defaultHaDomain = "",
            defaultHaPanelPath = null,
            defaultHealthPath = "/api/v2/tailnet/-/devices",
            actions = listOf(IntegrationQuickAction("refresh", "Refresh Mesh", "sync")),
        ),
        Spec(
            id = IntegrationId.DBF,
            displayName = "DBF Transit",
            defaultHaDomain = "",
            defaultHaPanelPath = null,
            defaultHealthPath = "/_auto",
            actions = listOf(IntegrationQuickAction("commute_buffer", "Commute Buffer", "train")),
        ),
        Spec(
            id = IntegrationId.FINANCE_HUB,
            displayName = "Finance Hub",
            defaultHaDomain = "finance_hub",
            defaultHaPanelPath = "/finance-hub",
            defaultHealthPath = "/api/health",
            actions = listOf(IntegrationQuickAction("refresh_portfolio", "Refresh Portfolio", "wallet")),
        ),
        Spec(
            id = IntegrationId.MAIL_HUB,
            displayName = "Mail Hub",
            defaultHaDomain = "ha_mail_hub_notify",
            defaultHaPanelPath = "/mail-hub",
            defaultHealthPath = "/api/health",
            actions = listOf(IntegrationQuickAction("check_inbox", "Check Inbox", "mail")),
        ),
        Spec(
            id = IntegrationId.OPENWRT,
            displayName = "OpenWrt",
            defaultHaDomain = "openwrt",
            defaultHaPanelPath = "/openwrt",
            defaultHealthPath = "/cgi-bin/luci/rpc/sys",
            actions = listOf(IntegrationQuickAction("refresh_clients", "Refresh Clients", "router")),
        ),
        Spec(
            id = IntegrationId.SHIELD_DNS,
            displayName = "ShieldDNS",
            defaultHaDomain = "shielddns",
            defaultHaPanelPath = "/shielddns",
            defaultHealthPath = "/api/status",
            actions = listOf(IntegrationQuickAction("toggle_filter", "Toggle Filter", "shield")),
        ),
        Spec(
            id = IntegrationId.AEGIS_BOT,
            displayName = "AegisBot",
            defaultHaDomain = "aegisbot",
            defaultHaPanelPath = "/aegisbot",
            defaultHealthPath = "/api/status",
            actions = listOf(IntegrationQuickAction("scan_status", "Scan Status", "security")),
        ),
        Spec(
            id = IntegrationId.PAPERLESS_NGX,
            displayName = "Paperless-ngx",
            defaultHaDomain = "",
            defaultHaPanelPath = null,
            defaultHealthPath = "/api/documents/?page_size=1",
            actions = listOf(IntegrationQuickAction("ocr_inbox", "OCR Inbox", "document")),
        ),
        Spec(
            id = IntegrationId.VIRTUAL_ANDROID,
            displayName = "Virtual Android",
            defaultHaDomain = "",
            defaultHaPanelPath = null,
            defaultHealthPath = "/api/status",
            actions = listOf(IntegrationQuickAction("screenshot", "Capture Screen", "phone_android")),
        ),
        Spec(
            id = IntegrationId.SEERR,
            displayName = "Seerr",
            defaultHaDomain = "",
            defaultHaPanelPath = null,
            defaultHealthPath = "/api/v1/status",
            actions = listOf(IntegrationQuickAction("recent_requests", "Recent Requests", "movie")),
        ),
        Spec(
            id = IntegrationId.JELLYFIN,
            displayName = "Jellyfin",
            defaultHaDomain = "",
            defaultHaPanelPath = null,
            defaultHealthPath = "/System/Info/Public",
            actions = listOf(IntegrationQuickAction("refresh_library", "Refresh Library", "play")),
        ),
        Spec(
            id = IntegrationId.PRIVATE_DNS,
            displayName = "Private DNS",
            defaultHaDomain = "",
            defaultHaPanelPath = null,
            defaultHealthPath = "",
            supportsLocalOs = true,
            actions = listOf(IntegrationQuickAction("inspect_dns", "Inspect DNS", "dns")),
        ),
        Spec(
            id = IntegrationId.GEMINI,
            displayName = "Gemini",
            defaultHaDomain = "",
            defaultHaPanelPath = null,
            defaultHealthPath = "/v1beta/models",
            actions = listOf(IntegrationQuickAction("probe_models", "Probe Models", "sparkles")),
        ),
    )

    /** Builds an [IntegrationRegistry] containing all 13 canonical [IntegrationId] connectors. */
    fun buildRegistry(
        configs: Map<IntegrationId, IntegrationEndpointConfig> = emptyMap(),
        haBridge: HaPanelAuthBridge? = null,
        availableHaDomains: Set<String> = emptySet(),
        httpClient: OkHttpClient = defaultClient,
    ): IntegrationRegistry {
        val connectors = ALL_SPECS.map { spec ->
            val cfg = configs[spec.id] ?: IntegrationEndpointConfig()
            UnifiedIntegrationConnector(
                spec = spec,
                configProvider = { cfg },
                haBridge = haBridge,
                availableHaDomains = availableHaDomains,
                httpClient = httpClient,
            )
        }
        return IntegrationRegistry(connectors)
    }

    /**
     * Computes proactive `LEAVE_NOW` / `LEAVE_IN_X` commute advice combining Haversine/configured
     * walk duration, live DBF delay minutes, and a weather rain buffer.
     */
    fun computeCommuteBuffer(
        station: String,
        walkMinutes: Int,
        scheduledDepartureInMinutes: Int,
        delayMinutes: Int = 0,
        rainProbabilityPct: Int = 0,
    ): CommuteBufferAdvice {
        val safeWalk = walkMinutes.coerceIn(1, 45)
        val safeDelay = max(0, delayMinutes)
        val safeRain = rainProbabilityPct.coerceIn(0, 100)
        val weatherBuffer = when {
            safeRain >= 70 -> 4
            safeRain >= 40 -> 2
            else -> 0
        }
        val effectiveDeparture = max(0, scheduledDepartureInMinutes) + safeDelay
        val leaveIn = effectiveDeparture - safeWalk - weatherBuffer
        val reachability = when {
            leaveIn < -1 -> TransitReachability.UNREACHABLE
            leaveIn <= 2 -> TransitReachability.LEAVE_NOW
            else -> TransitReachability.LEAVE_IN_X
        }
        val summary = when (reachability) {
            TransitReachability.UNREACHABLE -> "Missed $station — check next departure"
            TransitReachability.LEAVE_NOW -> "LEAVE_NOW for $station (${safeWalk}m walk + ${weatherBuffer}m buffer)"
            TransitReachability.LEAVE_IN_X -> "Leave in ${leaveIn}m for $station"
            TransitReachability.UNKNOWN -> "No live departure data for $station"
        }
        return CommuteBufferAdvice(
            station = station.trim(),
            walkMinutes = safeWalk,
            delayMinutes = safeDelay,
            rainProbabilityPct = safeRain,
            weatherBufferMinutes = weatherBuffer,
            departureInMinutes = effectiveDeparture,
            leaveInMinutes = leaveIn,
            reachability = reachability,
            summary = summary,
        )
    }

    /** Estimates walk minutes for a station distance in meters using [TransitLocationResolver]. */
    fun estimateStationWalkMinutes(distanceMeters: Int): Int =
        TransitLocationResolver.estimateWalkMinutes(distanceMeters)

    private val defaultClient: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 5_000L, readTimeoutMs = 7_000L)
}

/** Config-driven pure-JVM connector supporting Direct HTTP, HA Bridge, Hybrid, and Local OS modes. */
class UnifiedIntegrationConnector(
    private val spec: UnifiedIntegrationsFactory.Spec,
    private val configProvider: () -> IntegrationEndpointConfig,
    private val haBridge: HaPanelAuthBridge?,
    private val availableHaDomains: Set<String>,
    private val httpClient: OkHttpClient,
) : IntegrationConnector {
    override val id: IntegrationId = spec.id
    override val displayName: String = spec.displayName

    override val connectionMode: ConnectionMode
        get() {
            val cfg = configProvider()
            if (spec.supportsLocalOs && cfg.directUrl.isBlank() && cfg.localEnabled) {
                return ConnectionMode.LOCAL_OS
            }
            val haDomain = cfg.haDomain.ifBlank { spec.defaultHaDomain }
            val haActive = haDomain.isNotBlank() && availableHaDomains.any { it.equals(haDomain, ignoreCase = true) }
            val haUrl = haBridge?.normalizedBaseUrl().orEmpty()
            return resolveConnectionMode(cfg.directUrl, haUrl, haActive)
        }

    override fun isConfigured(): Boolean = connectionMode != ConnectionMode.UNCONFIGURED

    override suspend fun healthCheck(): IntegrationHealth = withContext(Dispatchers.IO) {
        val mode = connectionMode
        val cfg = configProvider()
        when (mode) {
            ConnectionMode.UNCONFIGURED -> IntegrationHealth(HealthStatus.UNCONFIGURED, mode, detail = "Not configured")
            ConnectionMode.LOCAL_OS -> IntegrationHealth(HealthStatus.OK, mode, detail = "Local OS provider active")
            ConnectionMode.HA_BRIDGE -> haBridge?.pingHealth()?.copy(mode = ConnectionMode.HA_BRIDGE)
                ?: IntegrationHealth(HealthStatus.OFFLINE, mode, detail = "HA bridge unavailable")
            ConnectionMode.DIRECT, ConnectionMode.HYBRID -> {
                val base = cfg.directUrl.trim().trimEnd('/')
                val path = cfg.healthPath.ifBlank { spec.defaultHealthPath }
                val started = System.currentTimeMillis()
                runCatching {
                    val req = Request.Builder()
                        .url("$base$path")
                        .header("Accept", "application/json")
                        .apply {
                            if (cfg.apiKey.isNotBlank()) header("Authorization", "Bearer ${cfg.apiKey.trim()}")
                        }
                        .get()
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val latency = System.currentTimeMillis() - started
                        val status = when {
                            resp.isSuccessful -> HealthStatus.OK
                            resp.code in 401..403 -> HealthStatus.DEGRADED
                            else -> HealthStatus.OFFLINE
                        }
                        IntegrationHealth(status, mode, latencyMs = latency, detail = "HTTP ${resp.code}")
                    }
                }.getOrElse { err ->
                    if (mode == ConnectionMode.HYBRID && haBridge != null) {
                        haBridge.pingHealth().copy(mode = ConnectionMode.HA_BRIDGE, detail = "Fallback via HA")
                    } else {
                        IntegrationHealth(HealthStatus.OFFLINE, mode, detail = err.message.orEmpty().ifBlank { "Unreachable" })
                    }
                }
            }
        }
    }

    override suspend fun fetchWidgetSnapshot(): IntegrationWidgetSnapshot {
        val health = healthCheck()
        val modeLabel = health.mode.name.replace('_', ' ')
        val latencyLabel = if (health.latencyMs >= 0L) "${health.latencyMs} ms" else "—"
        return IntegrationWidgetSnapshot(
            id = id,
            title = displayName,
            subtitle = health.detail.ifBlank { modeLabel },
            badge = health.status.name,
            isAlert = health.status == HealthStatus.DEGRADED || health.status == HealthStatus.OFFLINE,
            metrics = listOf(
                IntegrationMetric("Mode", modeLabel),
                IntegrationMetric("Latency", latencyLabel),
            ),
            quickActions = quickActions(),
        )
    }

    override fun pwaLaunchSpec(): PwaLaunchSpec? {
        val cfg = configProvider()
        val direct = cfg.directUrl.trim()
        if (direct.startsWith("http://") || direct.startsWith("https://")) {
            return PwaLaunchSpec(url = direct, title = displayName, allowEmbedded = true)
        }
        val panel = cfg.haPanelPath?.takeIf { it.isNotBlank() } ?: spec.defaultHaPanelPath
        return panel?.let { haBridge?.buildPanelLaunchSpec(it, displayName, allowEmbedded = true) }
    }

    override fun quickActions(): List<IntegrationQuickAction> = spec.actions

    override suspend fun executeQuickAction(actionId: String): Result<String> {
        val cfg = configProvider()
        val haDomain = cfg.haDomain.ifBlank { spec.defaultHaDomain }
        if (haDomain.isNotBlank() && haBridge?.isReady() == true) {
            return haBridge.callService(haDomain, actionId, JSONObject())
        }
        return Result.success("$displayName: queued '$actionId'")
    }
}
