// SPDX-License-Identifier: MIT
package de.faserf.notify.feed

import de.faserf.notify.LiveCardSpec
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotifyAction
import de.faserf.notify.ScreensaverApplianceCard
import de.faserf.notify.TriageTier

enum class AmbientSurfaceKind(val wireName: String) {
    NOTIFICATION("notification"),
    LIVE_APPLIANCE("live_appliance"),
    CAMERA_ALERT("camera_alert"),
    WEATHER_WARNING("weather_warning"),
    AI_BRIEFING("ai_briefing"),
    COMMUTE("commute"),
    CALENDAR("calendar"),
    MEDIA_PICK("media_pick"),
    NEWS("news"),
    FLEET_CRITICAL("fleet_critical"),
    ;

    val isPinnableKind: Boolean
        get() = this == CAMERA_ALERT || this == LIVE_APPLIANCE || this == WEATHER_WARNING || this == FLEET_CRITICAL
}

data class AmbientStatusPill(
    val id: String,
    val label: String,
    val accentHex: String = "#94A3B8",
    val isFleetPill: Boolean = false,
)

data class SurfaceSourceToggles(
    val showNotifications: Boolean = true,
    val showAiBriefing: Boolean = true,
    val showAppliances: Boolean = true,
    val showTransit: Boolean = true,
    val showCalendar: Boolean = true,
    val showNews: Boolean = true,
    val showMediaPicks: Boolean = true,
    val showFleetPill: Boolean = true,
    val livingRoomChatPrivacy: Boolean = true,
)

data class AmbientSurfaceItem(
    val id: String,
    val kind: AmbientSurfaceKind,
    val triageTier: TriageTier = TriageTier.AMBIENT,
    val badge: String,
    val icon: String,
    val title: String,
    val subtitle: String = "",
    val accentHex: String = "#38BDF8",
    val qrUrl: String = "",
    val qrCaption: String = "",
    val imageUrl: String = "",
    val cameraEntityId: String = "",
    val liveCard: LiveCardSpec? = null,
    val actions: List<NotifyAction> = emptyList(),
    val createdAtMs: Long = 0L,
    val dwellMultiplier: Float = 1f,
    val targetActionType: String = "",
    val targetPayload: String = "",
    val score: Float = 0f,
) {
    val isPinnable: Boolean
        get() = triageTier == TriageTier.CRITICAL ||
            triageTier == TriageTier.URGENT ||
            (kind.isPinnableKind && triageTier != TriageTier.SILENT)
}

data class ScreensaverStageSelection(
    val primaryCard: AmbientSurfaceItem? = null,
    val secondaryCard: AmbientSurfaceItem? = null,
    val rotatingItems: List<AmbientSurfaceItem> = emptyList(),
    val allItems: List<AmbientSurfaceItem> = emptyList(),
    val statusPills: List<AmbientStatusPill> = emptyList(),
    val hasPinnedAlert: Boolean = false,
)

/**
 * Pure cross-platform ranking, deduplication, privacy redaction, and adaptive 1-to-2
 * spotlight projection engine shared by Screensaver, SmartFeed, SmartSpace, and Hub.
 */
object UnifiedSurfaceFeedEngine {
    const val MAX_STATUS_PILLS = 3
    private val COMMUTE_HOURS = setOf(6, 7, 8, 9, 16, 17, 18, 19)

    fun fromEnvelope(
        envelope: NotificationEnvelope,
        livingRoomPrivacy: Boolean = true,
    ): AmbientSurfaceItem? {
        if (envelope.topic.equals("infra", true) && envelope.triageTier != TriageTier.CRITICAL) return null
        val safe = envelope.redactedForSharedScreen(livingRoomPrivacy)
        val kind = when {
            safe.cameraEntityId.isNotBlank() || safe.snapshotUrl.isNotBlank() -> AmbientSurfaceKind.CAMERA_ALERT
            safe.topic.equals("infra", true) -> AmbientSurfaceKind.FLEET_CRITICAL
            else -> AmbientSurfaceKind.NOTIFICATION
        }
        val icon = when (kind) {
            AmbientSurfaceKind.CAMERA_ALERT -> "📷"
            AmbientSurfaceKind.FLEET_CRITICAL -> "⚠️"
            else -> if (safe.isUrgentOrCritical) "⚠️" else "🔔"
        }
        val isAlert = kind.isPinnableKind || safe.isUrgentOrCritical
        return AmbientSurfaceItem(
            id = safe.effectiveId,
            kind = kind,
            triageTier = safe.triageTier,
            badge = safe.badge.ifBlank { safe.topic.uppercase() },
            icon = icon,
            title = safe.title.ifBlank { safe.message },
            subtitle = if (safe.title.isNotBlank()) safe.message else safe.expandableDetails,
            accentHex = safe.resolvedAccentHex,
            qrUrl = safe.url,
            imageUrl = safe.snapshotUrl.ifBlank { safe.mediaUrl },
            cameraEntityId = safe.cameraEntityId,
            liveCard = safe.liveCard,
            actions = safe.actions,
            createdAtMs = safe.timestampMs,
            dwellMultiplier = if (isAlert) 2f else 1f,
            targetActionType = if (safe.cameraEntityId.isNotBlank()) "camera" else "notice",
            targetPayload = safe.cameraEntityId.ifBlank { safe.effectiveId },
        )
    }

    fun fromAppliance(card: ScreensaverApplianceCard, nowMs: Long = System.currentTimeMillis()): AmbientSurfaceItem {
        val progress = card.progressPercent?.let { "$it%" }.orEmpty()
        val eta = card.etaLabel.ifBlank { card.etaMinutes?.let { "${it}m" }.orEmpty() }
        val subtitle = listOf(card.stateLabel, progress, eta).filter(String::isNotBlank).joinToString(" · ")
        val tier = if (card.urgent) TriageTier.URGENT else TriageTier.NORMAL
        return AmbientSurfaceItem(
            id = "appliance_${card.id.ifBlank { card.name }}",
            kind = AmbientSurfaceKind.LIVE_APPLIANCE,
            triageTier = tier,
            badge = if (card.urgent) "TIMER DONE" else "LIVE TIMER",
            icon = card.icon.ifBlank { "⏱️" },
            title = card.name,
            subtitle = subtitle,
            accentHex = if (card.urgent) "#EF4444" else card.accentHex,
            liveCard = LiveCardSpec(progress = card.progressPercent, etaText = eta, statusText = card.stateLabel),
            createdAtMs = nowMs,
            dwellMultiplier = 2f,
            targetActionType = "tab_ha",
            targetPayload = card.id,
        )
    }

    fun rankAndDeduplicate(
        candidates: List<AmbientSurfaceItem>,
        toggles: SurfaceSourceToggles = SurfaceSourceToggles(),
        excludedIds: Set<String> = emptySet(),
        excludedTitles: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        localHour: Int = 12,
    ): List<AmbientSurfaceItem> {
        val normExcludedTitles = excludedTitles.map { it.trim().lowercase() }.filter(String::isNotEmpty).toSet()
        val seenKeys = mutableSetOf<String>()
        return candidates
            .asSequence()
            .filter { item -> isEnabled(item, toggles) }
            .filterNot { item -> item.id in excludedIds || item.title.trim().lowercase() in normExcludedTitles }
            .filter { item -> item.title.isNotBlank() }
            .filter { item -> seenKeys.add("${item.kind.wireName}:${item.title.trim().lowercase()}") }
            .map { item ->
                val scored = computeScore(item, nowMs, localHour)
                item.copy(score = scored, dwellMultiplier = if (item.isPinnable) 2f else 1f)
            }
            .sortedWith(compareByDescending<AmbientSurfaceItem> { it.score }.thenByDescending { it.createdAtMs })
            .toList()
    }

    fun selectScreensaverStage(
        notices: List<NotificationEnvelope> = emptyList(),
        appliances: List<ScreensaverApplianceCard> = emptyList(),
        extraItems: List<AmbientSurfaceItem> = emptyList(),
        statusPills: List<AmbientStatusPill> = emptyList(),
        fleetPillLabel: String = "",
        toggles: SurfaceSourceToggles = SurfaceSourceToggles(),
        excludedIds: Set<String> = emptySet(),
        excludedTitles: Set<String> = emptySet(),
        rotationIndex: Int = 0,
        nowMs: Long = System.currentTimeMillis(),
        localHour: Int = 12,
    ): ScreensaverStageSelection {
        val merged = buildList {
            if (toggles.showNotifications) {
                notices.mapNotNull { fromEnvelope(it, toggles.livingRoomChatPrivacy) }.forEach(::add)
            }
            if (toggles.showAppliances) {
                appliances.map { fromAppliance(it, nowMs) }.forEach(::add)
            }
            addAll(extraItems)
        }
        val ranked = rankAndDeduplicate(merged, toggles, excludedIds, excludedTitles, nowMs, localHour)
        val pinned = ranked.firstOrNull { it.isPinnable }
        val rotating = if (pinned != null) ranked.filter { it.id != pinned.id } else ranked
        val primary = pinned ?: rotating.getOrNull(rotationIndex.mod(rotating.size.coerceAtLeast(1)))
        val secondary = if (pinned != null && rotating.isNotEmpty()) {
            rotating[rotationIndex.mod(rotating.size)]
        } else {
            null
        }
        val finalPills = buildList<AmbientStatusPill> {
            statusPills.forEach { if (it.label.isNotBlank() && none { existing -> existing.label == it.label }) add(it) }
            val fp = fleetPillLabel.trim()
            if (toggles.showFleetPill && fp.isNotBlank() && none { it.label == fp }) {
                add(AmbientStatusPill(id = "fleet_pill", label = fp, accentHex = "#38BDF8", isFleetPill = true))
            }
        }.take(MAX_STATUS_PILLS)

        return ScreensaverStageSelection(
            primaryCard = primary,
            secondaryCard = secondary,
            rotatingItems = rotating,
            allItems = ranked,
            statusPills = finalPills,
            hasPinnedAlert = pinned != null,
        )
    }

    fun inferKind(category: String): AmbientSurfaceKind {
        val c = category.uppercase()
        return when {
            "WARN" in c || "WETTER" in c -> AmbientSurfaceKind.WEATHER_WARNING
            "CAMERA" in c || "DOORBELL" in c -> AmbientSurfaceKind.CAMERA_ALERT
            "COMMUTE" in c || "TRANSIT" in c || "BAHN" in c -> AmbientSurfaceKind.COMMUTE
            "CALENDAR" in c || "TERMIN" in c -> AmbientSurfaceKind.CALENDAR
            "NEWS" in c || "NACHRICHT" in c -> AmbientSurfaceKind.NEWS
            "MEDIA" in c || "EMPFEHLUNG" in c || "PLAYING" in c -> AmbientSurfaceKind.MEDIA_PICK
            "KÜCHE" in c || "TIMER" in c || "APPLIANCE" in c -> AmbientSurfaceKind.LIVE_APPLIANCE
            "FLEET" in c || "SWARM" in c || "CONTAINER" in c || "INFRA" in c -> AmbientSurfaceKind.FLEET_CRITICAL
            else -> AmbientSurfaceKind.AI_BRIEFING
        }
    }

    private fun isEnabled(item: AmbientSurfaceItem, toggles: SurfaceSourceToggles): Boolean = when (item.kind) {
        AmbientSurfaceKind.NOTIFICATION, AmbientSurfaceKind.CAMERA_ALERT -> toggles.showNotifications
        AmbientSurfaceKind.LIVE_APPLIANCE -> toggles.showAppliances
        AmbientSurfaceKind.AI_BRIEFING -> toggles.showAiBriefing
        AmbientSurfaceKind.COMMUTE -> toggles.showTransit
        AmbientSurfaceKind.CALENDAR -> toggles.showCalendar
        AmbientSurfaceKind.NEWS -> toggles.showNews
        AmbientSurfaceKind.MEDIA_PICK -> toggles.showMediaPicks
        AmbientSurfaceKind.WEATHER_WARNING -> true
        AmbientSurfaceKind.FLEET_CRITICAL -> item.triageTier == TriageTier.CRITICAL
    }

    private fun computeScore(item: AmbientSurfaceItem, nowMs: Long, localHour: Int): Float {
        var score = when (item.triageTier) {
            TriageTier.CRITICAL -> 100f
            TriageTier.URGENT -> 85f
            TriageTier.NORMAL -> 55f
            TriageTier.DIGEST -> 40f
            TriageTier.AMBIENT -> 35f
            TriageTier.SILENT -> 15f
        }
        score += when (item.kind) {
            AmbientSurfaceKind.CAMERA_ALERT -> 40f
            AmbientSurfaceKind.FLEET_CRITICAL -> 35f
            AmbientSurfaceKind.WEATHER_WARNING -> 30f
            AmbientSurfaceKind.LIVE_APPLIANCE -> 28f
            AmbientSurfaceKind.COMMUTE -> if (localHour in COMMUTE_HOURS) 25f else 6f
            AmbientSurfaceKind.CALENDAR -> 14f
            AmbientSurfaceKind.AI_BRIEFING -> 12f
            AmbientSurfaceKind.MEDIA_PICK -> 8f
            AmbientSurfaceKind.NEWS -> 4f
            AmbientSurfaceKind.NOTIFICATION -> 10f
        }
        if (item.createdAtMs > 0L && item.kind in setOf(
                AmbientSurfaceKind.NEWS,
                AmbientSurfaceKind.AI_BRIEFING,
                AmbientSurfaceKind.MEDIA_PICK,
                AmbientSurfaceKind.NOTIFICATION,
            )
        ) {
            val ageHours = ((nowMs - item.createdAtMs).coerceAtLeast(0L)) / 3_600_000f
            score -= (ageHours * 1.8f).coerceAtMost(22f)
        }
        return score
    }
}
