// SPDX-License-Identifier: MIT
package de.faserf.notify.feed

import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.TriageTier

enum class SmartChannelCategory {
    ALERT,
    NOTIFICATION_HUB,
    HOME_TELEMETRY,
    MEDIA_LIVE,
    CONTINUITY,
    CALENDAR,
    SYSTEM,
}

data class SmartChannelAction(
    val id: String,
    val label: String,
    val actionType: String,
    val target: String = "",
)

data class SmartChannelCardModel(
    val id: String,
    val eyebrow: String,
    val title: String,
    val subtitle: String,
    val metricBadge: String = "",
    val category: SmartChannelCategory,
    val accentHex: String = "#38BDF8",
    val imageUrl: String = "",
    val qrUrl: String = "",
    val actionType: String = "",
    val target: String = "",
    val actions: List<SmartChannelAction> = emptyList(),
    val priority: Int = 50,
    val unreadCount: Int = 0,
)

/**
 * Aggregates live [NotificationEnvelope] inbox items into calm, high-signal
 * Notification Hub cluster cards and removes generic AI filler suggestions.
 */
object SmartChannelNotificationAggregator {
    private val GENERIC_FILLER_IDS = setOf("omni_tip", "ai_tip_generic")
    private val GENERIC_FILLER_SUBTITLES = listOf(
        "dynamic suggestion for right now",
        "ai suggestion for right now",
        "ask anything right now",
    )

    fun isGenericFillerCard(id: String, title: String, subtitle: String): Boolean {
        if (id.lowercase() in GENERIC_FILLER_IDS) return true
        val normSub = subtitle.trim().lowercase()
        if (GENERIC_FILLER_SUBTITLES.any { normSub.contains(it) }) return true
        return title.isBlank()
    }

    fun buildClusterCards(
        items: List<NotificationEnvelope>,
        maxClusters: Int = 3,
    ): List<SmartChannelCardModel> {
        val active = items
            .filter { !it.clearNotification && (it.title.isNotBlank() || it.message.isNotBlank()) }
            .sortedWith(
                compareByDescending<NotificationEnvelope> { tierWeight(it.triageTier) }
                    .thenByDescending { it.timestampMs },
            )
        if (active.isEmpty()) return emptyList()

        val result = mutableListOf<SmartChannelCardModel>()
        val urgentCount = active.count { it.triageTier == TriageTier.CRITICAL || it.triageTier == TriageTier.URGENT }

        if (active.size >= 2) {
            val top = active.first()
            val summaryTitle = top.title.ifBlank { top.message }.take(64)
            val topicCount = active.map { it.topic.ifBlank { it.channel } }.distinct().size
            result.add(
                SmartChannelCardModel(
                    id = "hub_summary",
                    eyebrow = "NOTIFICATION HUB",
                    title = if (urgentCount > 0) "$urgentCount priority · $summaryTitle" else "${active.size} active updates",
                    subtitle = if (topicCount > 1) "Across $topicCount topics · Latest: $summaryTitle" else summaryTitle,
                    metricBadge = "${active.size}",
                    category = if (urgentCount > 0) SmartChannelCategory.ALERT else SmartChannelCategory.NOTIFICATION_HUB,
                    accentHex = if (urgentCount > 0) "#F59E0B" else "#38BDF8",
                    imageUrl = top.snapshotUrl.ifBlank { top.mediaUrl },
                    actionType = "open_notification_hub",
                    target = "",
                    actions = listOf(
                        SmartChannelAction("hub_open", "Open Hub", "open_notification_hub", ""),
                        SmartChannelAction("hub_clear", "Dismiss All", "dismiss_all_notices", ""),
                    ),
                    priority = if (urgentCount > 0) 100 else 88,
                    unreadCount = active.size,
                ),
            )
        }

        val grouped = active.groupBy { env ->
            env.topic.ifBlank { env.channel }.trim().lowercase().ifBlank { "general" }
        }
        grouped.entries
            .take(maxClusters)
            .forEach { (topicKey, group) ->
                val lead = group.first()
                val isAlert = lead.triageTier == TriageTier.CRITICAL ||
                    lead.triageTier == TriageTier.URGENT ||
                    lead.cameraEntityId.isNotBlank()
                val snoozeTarget = lead.snoozeTopic.ifBlank { lead.topic.ifBlank { topicKey } }
                val badgeLabel = when {
                    group.size > 1 -> "${group.size}"
                    isAlert -> "LIVE"
                    else -> ""
                }
                result.add(
                    SmartChannelCardModel(
                        id = "hub_cluster_$topicKey",
                        eyebrow = lead.badge.ifBlank { topicKey.uppercase() },
                        title = lead.title.ifBlank { lead.message }.take(72),
                        subtitle = lead.message.ifBlank { lead.privacyRedactedSummary }.take(96),
                        metricBadge = badgeLabel,
                        category = when {
                            isAlert -> SmartChannelCategory.ALERT
                            lead.channel.equals("calendar", ignoreCase = true) -> SmartChannelCategory.CALENDAR
                            else -> SmartChannelCategory.NOTIFICATION_HUB
                        },
                        accentHex = lead.accentHex.ifBlank { if (isAlert) "#EF4444" else "#38BDF8" },
                        imageUrl = lead.snapshotUrl.ifBlank { lead.mediaUrl },
                        qrUrl = lead.url.takeIf { it.startsWith("http") }.orEmpty(),
                        actionType = if (lead.cameraEntityId.isNotBlank()) "camera" else "open_notification_hub",
                        target = if (lead.cameraEntityId.isNotBlank()) lead.cameraEntityId else topicKey,
                        actions = listOf(
                            SmartChannelAction("open_${lead.id}", "Open", "open_notification_hub", topicKey),
                            SmartChannelAction("dismiss_${lead.id}", "Dismiss", "dismiss_notice", lead.id),
                            SmartChannelAction("snooze_${snoozeTarget}", "Snooze 2h", "snooze_topic", snoozeTarget),
                        ),
                        priority = tierWeight(lead.triageTier) * 10 + group.size,
                        unreadCount = group.size,
                    ),
                )
            }
        return result.sortedByDescending { it.priority }
    }

    private fun tierWeight(tier: TriageTier): Int = when (tier) {
        TriageTier.CRITICAL -> 6
        TriageTier.URGENT -> 5
        TriageTier.NORMAL -> 3
        TriageTier.DIGEST -> 2
        TriageTier.AMBIENT -> 1
        TriageTier.SILENT -> 0
    }
}
