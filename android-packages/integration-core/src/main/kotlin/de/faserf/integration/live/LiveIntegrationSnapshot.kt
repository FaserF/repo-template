// SPDX-License-Identifier: MIT
package de.faserf.integration.live

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Data source routing mode for a live integration snapshot. */
enum class IntegrationRoutingMode {
    DIRECT_API,
    HOME_ASSISTANT,
    MCP_HUB,
}

/** Aggregated health classification for a live integration snapshot. */
enum class LiveIntegrationHealth {
    OK,
    WARN,
    ERROR,
    OFFLINE,
}

/** Compact live state snapshot suitable for launcher cards, widgets, and screensavers. */
data class LiveIntegrationSnapshot(
    val id: String,
    val title: String,
    val headline: String,
    val subtitle: String,
    val badge: String,
    val routingMode: IntegrationRoutingMode,
    val health: LiveIntegrationHealth = LiveIntegrationHealth.OK,
    val metrics: List<String> = emptyList(),
)

/**
 * Extracts generic, keyword-matched integration snapshots and proactive insights
 * from Home Assistant `/api/states` payloads without hardcoded personal entity IDs.
 */
object LiveIntegrationFormatter {
    private const val MAX_METRICS = 4
    private const val MAX_INSIGHTS = 4

    private data class HaEntity(
        val entityId: String,
        val domain: String,
        val state: String,
        val friendlyName: String,
        val unit: String,
        val attributes: JSONObject?,
    ) {
        val isUnavailable: Boolean
            get() {
                val lowered = state.lowercase(Locale.ROOT)
                return lowered == "unavailable" || lowered == "unknown" || lowered.isBlank()
            }

        val formattedValue: String
            get() = if (unit.isNotBlank() && !isUnavailable) "$state $unit" else state
    }

    private data class IntegrationMatcher(
        val id: String,
        val titleEn: String,
        val titleDe: String,
        val keywords: List<String> = emptyList(),
        val domainOnly: String? = null,
    ) {
        fun title(german: Boolean): String = if (german) titleDe else titleEn

        fun matches(entity: HaEntity): Boolean =
            if (domainOnly != null) {
                entity.domain == domainOnly
            } else {
                keywords.any { entity.entityId.contains(it) }
            }
    }

    private val MATCHERS = listOf(
        IntegrationMatcher("finance_hub", "Finance Hub", "Finance Hub", listOf("finance", "net_worth", "budget", "cashflow", "kontostand")),
        IntegrationMatcher("openwrt", "OpenWrt", "OpenWrt", listOf("openwrt", "router", "connected_clients", "guest_wifi", "wan_")),
        IntegrationMatcher("shield_dns", "Shield DNS", "Shield DNS", listOf("shielddns", "shield_dns", "adguard", "pihole", "dns_blocked", "blocked_queries")),
        IntegrationMatcher("aegis_bot", "Aegis Bot", "Aegis Bot", listOf("aegis", "aegisbot", "security_incident", "intrusion")),
        IntegrationMatcher("paperless_ngx", "Paperless-ngx", "Paperless-ngx", listOf("paperless", "document_count", "correspondent", "inbox_documents")),
        IntegrationMatcher("tailscale", "Tailscale", "Tailscale", listOf("tailscale", "exit_node", "mesh_peers")),
        IntegrationMatcher("weather", "Weather", "Wetter", domainOnly = "weather"),
        IntegrationMatcher("calendar", "Calendar", "Kalender", domainOnly = "calendar"),
    )

    private val ERROR_TOKENS = listOf("error", "critical", "alert", "intrusion", "failed", "breach")
    private val WARN_TOKENS = listOf("warn", "warning", "degraded", "offline", "disconnected")

    /** Formats a localized badge string for a [LiveIntegrationHealth] value. */
    fun formatHealthBadge(health: LiveIntegrationHealth, german: Boolean = false): String = when (health) {
        LiveIntegrationHealth.OK -> "OK"
        LiveIntegrationHealth.WARN -> if (german) "Warnung" else "Warn"
        LiveIntegrationHealth.ERROR -> if (german) "Fehler" else "Error"
        LiveIntegrationHealth.OFFLINE -> "Offline"
    }

    /** Extracts keyed integration snapshots from a Home Assistant `/api/states` array. */
    fun extractFromHaStates(states: JSONArray, german: Boolean = false): Map<String, LiveIntegrationSnapshot> {
        val entities = parseEntities(states)
        if (entities.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, LiveIntegrationSnapshot>()
        val activeWarning = RichWeatherWarningParser.parseFromHaStates(states, german)
        for (matcher in MATCHERS) {
            val matched = entities.filter(matcher::matches)
            if (matched.isEmpty()) continue
            result[matcher.id] = buildSnapshot(matcher, matched, activeWarning, german)
        }
        return result
    }

    /** Returns up to 4 concise, urgency-ordered actionable insight snapshots. */
    fun buildProactiveInsights(states: JSONArray, german: Boolean = false): List<LiveIntegrationSnapshot> {
        val snapshots = extractFromHaStates(states, german)
        if (snapshots.isEmpty()) return emptyList()
        val prioritized = snapshots.values.sortedBy { insightPriority(it) }
        return prioritized.take(MAX_INSIGHTS).map { snap ->
            snap.copy(id = "insight_${snap.id}")
        }
    }

    private fun insightPriority(snapshot: LiveIntegrationSnapshot): Int = when (snapshot.health) {
        LiveIntegrationHealth.ERROR -> 0
        LiveIntegrationHealth.WARN -> 1
        LiveIntegrationHealth.OFFLINE -> 2
        LiveIntegrationHealth.OK -> when (snapshot.id) {
            "calendar" -> 3
            "aegis_bot" -> 4
            "weather" -> 5
            "finance_hub" -> 6
            else -> 7
        }
    }

    private fun buildSnapshot(
        matcher: IntegrationMatcher,
        matched: List<HaEntity>,
        activeWarning: RichWeatherWarning?,
        german: Boolean,
    ): LiveIntegrationSnapshot {
        val health = evaluateHealth(matcher.id, matched)
        val badge = formatHealthBadge(health, german)
        val title = matcher.title(german)
        val active = matched.filterNot(HaEntity::isUnavailable)
        val primary = active.firstOrNull() ?: matched.first()

        return when (matcher.id) {
            "weather" -> buildWeatherSnapshot(matcher.id, title, primary, activeWarning, badge, health, german)
            "calendar" -> buildCalendarSnapshot(matcher.id, title, matched, active.size, matched.size, badge, health, german)
            else -> {
                val headline = if (primary.isUnavailable) {
                    if (german) "Keine Daten" else "No data"
                } else {
                    "${shortLabel(primary)}: ${primary.formattedValue}"
                }
                val metrics = matched.take(MAX_METRICS).map { "${shortLabel(it)}: ${it.formattedValue}" }
                val contextualSub = active.drop(1).take(2)
                    .joinToString(" · ") { "${shortLabel(it)}: ${it.formattedValue}" }
                val subtitle = contextualSub.ifBlank {
                    if (german) "${active.size}/${matched.size} aktiv" else "${active.size}/${matched.size} active"
                }
                LiveIntegrationSnapshot(
                    id = matcher.id,
                    title = title,
                    headline = headline,
                    subtitle = subtitle,
                    badge = badge,
                    routingMode = IntegrationRoutingMode.HOME_ASSISTANT,
                    health = health,
                    metrics = metrics,
                )
            }
        }
    }

    private fun buildWeatherSnapshot(
        id: String,
        title: String,
        entity: HaEntity,
        activeWarning: RichWeatherWarning?,
        badge: String,
        baseHealth: LiveIntegrationHealth,
        german: Boolean,
    ): LiveIntegrationSnapshot {
        val attrs = entity.attributes
        val temp = attrs?.opt("temperature")?.takeIf { it != JSONObject.NULL }?.toString()
        val tempUnit = attrs?.optString("temperature_unit", "").orEmpty().ifBlank { "°C" }
        val condition = entity.state.replace('_', ' ').replaceFirstChar { it.titlecase(Locale.ROOT) }
        val headline = when {
            entity.isUnavailable -> if (german) "Keine Wetterdaten" else "No weather data"
            temp != null -> "$temp$tempUnit · $condition"
            else -> condition
        }
        val health = when {
            activeWarning != null && activeWarning.level >= 3 -> LiveIntegrationHealth.ERROR
            activeWarning != null -> maxOf(baseHealth, LiveIntegrationHealth.WARN)
            else -> baseHealth
        }
        val resolvedBadge = if (activeWarning != null) activeWarning.compactBanner(german) else formatHealthBadge(health, german)
        val metrics = buildList {
            activeWarning?.let { add(it.fullDetailText(german)) }
            attrs?.opt("humidity")?.takeIf { it != JSONObject.NULL }?.let {
                add((if (german) "Luftfeuchte: " else "Humidity: ") + "$it%")
            }
            attrs?.opt("wind_speed")?.takeIf { it != JSONObject.NULL }?.let {
                val windUnit = attrs.optString("wind_speed_unit", "km/h").ifBlank { "km/h" }
                add((if (german) "Wind: " else "Wind: ") + "$it $windUnit")
            }
            attrs?.opt("pressure")?.takeIf { it != JSONObject.NULL }?.let {
                val pUnit = attrs.optString("pressure_unit", "hPa").ifBlank { "hPa" }
                add((if (german) "Luftdruck: " else "Pressure: ") + "$it $pUnit")
            }
        }.take(MAX_METRICS)
        val subtitle = activeWarning?.fullDetailText(german)
            ?: listOfNotNull(
                entity.friendlyName.takeIf { it.isNotBlank() },
                metrics.firstOrNull(),
            ).joinToString(" · ").ifBlank { entity.entityId }
        return LiveIntegrationSnapshot(
            id = id,
            title = title,
            headline = headline,
            subtitle = subtitle,
            badge = resolvedBadge,
            routingMode = IntegrationRoutingMode.HOME_ASSISTANT,
            health = health,
            metrics = metrics,
        )
    }

    private fun buildCalendarSnapshot(
        id: String,
        title: String,
        matched: List<HaEntity>,
        activeCount: Int,
        totalCount: Int,
        badge: String,
        health: LiveIntegrationHealth,
        german: Boolean,
    ): LiveIntegrationSnapshot {
        val relevant = matched.filterNot { ent ->
            ent.entityId.contains("workday") || ent.entityId.contains("feiertag")
        }.ifEmpty { matched }
        data class CalItem(val message: String, val start: String, val end: String, val location: String, val description: String)
        val events = relevant.mapNotNull { ent ->
            val attrs = ent.attributes ?: return@mapNotNull null
            val msg = attrs.optString("message", "").trim()
            if (msg.isEmpty()) return@mapNotNull null
            CalItem(
                message = msg,
                start = attrs.optString("start_time", "").trim(),
                end = attrs.optString("end_time", "").trim(),
                location = attrs.optString("location", "").trim(),
                description = attrs.optString("description", "").trim(),
            )
        }.sortedBy { it.start.ifBlank { "9999" } }

        val primary = events.firstOrNull()
        val fallbackEntity = relevant.firstOrNull() ?: matched.first()
        val headline = when {
            primary != null -> primary.message
            fallbackEntity.isUnavailable -> if (german) "Nicht verfügbar" else "Unavailable"
            fallbackEntity.state.equals("on", ignoreCase = true) -> if (german) "Aktiver Termin" else "Active event"
            else -> if (german) "Keine anstehenden Termine" else "No upcoming events"
        }
        val subtitle = if (primary != null) {
            val startTime = primary.start.substringAfter(' ').substringAfter('T').take(5)
            val endTime = primary.end.substringAfter(' ').substringAfter('T').take(5)
            val timeRange = when {
                startTime.isNotEmpty() && endTime.isNotEmpty() && startTime != endTime -> "$startTime–$endTime"
                startTime.isNotEmpty() -> startTime
                else -> primary.start.take(10)
            }
            listOf(timeRange, primary.location, primary.description.take(80))
                .filter { it.isNotBlank() }
                .joinToString(" · ")
        } else {
            if (german) "$activeCount/$totalCount Kalender aktiv" else "$activeCount/$totalCount calendars active"
        }
        val metrics = events.take(MAX_METRICS).map { ev ->
            val extra = listOf(ev.start.take(16), ev.location).filter { it.isNotBlank() }.joinToString(" · ")
            if (extra.isNotEmpty()) "${ev.message} ($extra)" else ev.message
        }
        return LiveIntegrationSnapshot(
            id = id,
            title = title,
            headline = headline,
            subtitle = subtitle,
            badge = badge,
            routingMode = IntegrationRoutingMode.HOME_ASSISTANT,
            health = health,
            metrics = metrics,
        )
    }

    private fun evaluateHealth(id: String, entities: List<HaEntity>): LiveIntegrationHealth {
        if (entities.all(HaEntity::isUnavailable)) return LiveIntegrationHealth.OFFLINE
        val loweredStates = entities.map { it.state.lowercase(Locale.ROOT) }
        if (loweredStates.any { state -> ERROR_TOKENS.any { state.contains(it) } }) {
            return LiveIntegrationHealth.ERROR
        }
        if (entities.any(HaEntity::isUnavailable) ||
            loweredStates.any { state -> WARN_TOKENS.any { state.contains(it) } }
        ) {
            return LiveIntegrationHealth.WARN
        }
        if (id == "aegis_bot") {
            val hasIncidents = entities.any { entity ->
                entity.entityId.contains("incident") && (entity.state.trim().toIntOrNull() ?: 0) > 0
            }
            if (hasIncidents) return LiveIntegrationHealth.WARN
        }
        return LiveIntegrationHealth.OK
    }

    private fun shortLabel(entity: HaEntity): String {
        val raw = entity.friendlyName.ifBlank { entity.entityId.substringAfter('.') }
        return raw.replace('_', ' ').trim()
    }

    private fun parseEntities(states: JSONArray): List<HaEntity> = (0 until states.length()).mapNotNull { i ->
        val obj = states.optJSONObject(i) ?: return@mapNotNull null
        val entityId = obj.optString("entity_id", "").trim().lowercase(Locale.ROOT)
        if (entityId.isEmpty()) return@mapNotNull null
        val attrs = obj.optJSONObject("attributes")
        HaEntity(
            entityId = entityId,
            domain = entityId.substringBefore('.'),
            state = obj.optString("state", "").trim(),
            friendlyName = attrs?.optString("friendly_name", "").orEmpty().trim(),
            unit = attrs?.optString("unit_of_measurement", "").orEmpty().trim(),
            attributes = attrs,
        )
    }
}
