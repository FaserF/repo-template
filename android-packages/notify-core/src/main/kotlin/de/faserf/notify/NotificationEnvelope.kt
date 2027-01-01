// SPDX-License-Identifier: MIT
package de.faserf.notify

import org.json.JSONArray
import org.json.JSONObject

enum class TriageTier(val wireName: String) {
    SILENT("silent"), AMBIENT("ambient"), NORMAL("normal"), DIGEST("digest"), URGENT("urgent"), CRITICAL("critical");

    companion object {
        fun fromWire(raw: String?): TriageTier =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: NORMAL
    }
}

data class ChecklistItem(val id: String, val label: String, val checked: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("label", label).put("checked", checked)

    companion object {
        fun fromJson(obj: JSONObject): ChecklistItem =
            ChecklistItem(obj.optString("id").trim(), obj.optString("label").ifBlank { obj.optString("text") }.trim(), obj.optBoolean("checked", false))
    }
}

data class NotifyAction(
    val id: String,
    val label: String,
    val url: String = "",
    val callbackUrl: String = "",
    val callbackData: String = "",
    val destructive: Boolean = false,
    val undo: Boolean = false,
    val isInlineReply: Boolean = false,
    val replyHint: String = "",
    val semanticAction: String = "",
    val copyText: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("label", label).put("url", url)
        .put("callback_url", callbackUrl).put("callback_data", callbackData)
        .put("destructive", destructive).put("undo", undo)
        .put("is_inline_reply", isInlineReply).put("reply_hint", replyHint)
        .put("semantic_action", semanticAction).put("copy_text", copyText)

    companion object {
        fun fromJson(obj: JSONObject): NotifyAction = NotifyAction(
            id = obj.str("id", "action"),
            label = obj.str("label", "title"),
            url = obj.optString("url").trim(),
            callbackUrl = obj.str("callback_url", "callbackUrl"),
            callbackData = obj.str("callback_data", "callbackData"),
            destructive = obj.optBoolean("destructive", false),
            undo = obj.optBoolean("undo", false),
            isInlineReply = obj.optBoolean("is_inline_reply", obj.optBoolean("isInlineReply", obj.optBoolean("reply", false))),
            replyHint = obj.str("reply_hint", "replyHint"),
            semanticAction = obj.str("semantic_action", "semanticAction"),
            copyText = obj.str("copy_text", "copyText"),
        )
    }
}

data class LiveCardSpec(
    val progress: Int? = null, val etaText: String = "", val statusText: String = "",
    val checklist: List<ChecklistItem> = emptyList(), val undoActionId: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (progress != null) put("progress", progress.coerceIn(0, 100))
        put("eta_text", etaText).put("status_text", statusText).put("undo_action_id", undoActionId)
        put("checklist", JSONArray(checklist.map { it.toJson() }))
    }

    companion object {
        fun fromJson(obj: JSONObject): LiveCardSpec = LiveCardSpec(
            progress = obj.optIntOrNull("progress")?.coerceIn(0, 100),
            etaText = obj.str("eta_text", "etaText"),
            statusText = obj.str("status_text", "statusText"),
            undoActionId = obj.str("undo_action_id", "undoActionId"),
            checklist = obj.optJSONArray("checklist").toObjectList().map(ChecklistItem::fromJson).filter { it.id.isNotBlank() },
        )
    }
}

data class NotificationEnvelope(
    val id: String,
    val replaceTag: String = "",
    val dismissId: String = "",
    val clearNotification: Boolean = false,
    val threadId: String = "",
    val topic: String = "smarthome",
    val snoozeTopic: String = "",
    val title: String = "",
    val message: String = "",
    val badge: String = "",
    val occurrenceCount: Int = 1,
    val triageTier: TriageTier = TriageTier.NORMAL,
    val silent: Boolean = false,
    val badgeCount: Int? = null,
    val expandableDetails: String = "",
    val accentHex: String = "",
    val mediaUrl: String = "",
    val cameraEntityId: String = "",
    val snapshotUrl: String = "",
    val privacyRedactedSummary: String = "",
    val sourceSurface: String = "",
    val expiresAtMs: Long = 0L,
    val url: String = "",
    val callbackUrl: String = "",
    val channel: String = "alerts",
    val position: String = "top_end",
    val durationSeconds: Int = 8,
    val postSystemNotification: Boolean = true,
    val timestampMs: Long = 0L,
    val actions: List<NotifyAction> = emptyList(),
    val liveCard: LiveCardSpec? = null,
    val source: NotificationSource = NotificationSource.NATIVE,
    val sourceDeviceId: String = "",
    val sourcePackage: String = "",
    val sourcePluginId: String = "",
    val sourceCapabilities: NotificationSourceCapabilities? = null,
    val meshDedupKey: String = "",
    val originOsKeys: Map<String, String> = emptyMap(),
    val syncState: SyncState = SyncState.ACTIVE,
    val dismissedAtMs: Long = 0L,
    val dismissedExpiresAtMs: Long = 0L,
    val aiDraftReply: AiDraftReplySpec? = null,
    val aiReflexPrompt: AiReflexPromptSpec? = null,
    val escalation: EscalationSpec? = null,
    val androidExtras: AndroidNotificationExtras? = null,
    val tvExtras: TvNotificationExtras? = null,
    val windowsExtras: WindowsNotificationExtras? = null,
) {
    val effectiveId: String get() = replaceTag.ifBlank { id }
    val effectiveSnoozeTopic: String get() = snoozeTopic.trim().ifBlank { topic.trim().ifBlank { "general" } }
    val isSilentHud: Boolean get() = silent || triageTier == TriageTier.SILENT
    val isUrgentOrCritical: Boolean get() = triageTier == TriageTier.URGENT || triageTier == TriageTier.CRITICAL
    val isMessagingTopic: Boolean
        get() = topic.equals("comms", true) || topic.equals("messaging", true) || topic.equals("chat", true) ||
            channel.contains("chat", true) || channel.contains("message", true)
    val isSensitiveFinanceNotice: Boolean
        get() {
            val meta = "$topic $badge $sourcePackage $sourcePluginId $channel".lowercase()
            if (FINANCE_META_TOKENS.any { it in meta }) return true
            val text = "$id $replaceTag $title $message $expandableDetails $privacyRedactedSummary $url"
            if (text.isBlank()) return false
            return IBAN_RE.containsMatchIn(text.uppercase()) || FINANCE_TEXT_RE.containsMatchIn(text)
        }
    val allowSnooze: Boolean get() = !isSilentHud && (triageTier == TriageTier.AMBIENT || triageTier == TriageTier.NORMAL || triageTier == TriageTier.DIGEST)

    fun isExpired(nowMs: Long): Boolean = expiresAtMs > 0L && expiresAtMs <= nowMs

    fun redactedForSharedScreen(livingRoomPrivacy: Boolean): NotificationEnvelope {
        if (!livingRoomPrivacy || !isMessagingTopic) return this
        val count = maxOf(occurrenceCount, badgeCount ?: 1).coerceAtLeast(1)
        val safeSummary = privacyRedactedSummary.trim().ifBlank {
            if (count == 1) "1 new message" else "$count new messages"
        }
        val safeTitle = badge.trim().ifBlank { title.trim() }.ifBlank { "Messages" }
        return copy(title = safeTitle, message = safeSummary, expandableDetails = "")
    }
    val resolvedAccentHex: String
        get() = accentHex.ifBlank {
            when (triageTier) {
                TriageTier.CRITICAL -> "#EF4444"
                TriageTier.URGENT -> "#F97316"
                TriageTier.SILENT, TriageTier.AMBIENT -> "#94A3B8"
                TriageTier.DIGEST -> "#A78BFA"
                TriageTier.NORMAL -> "#38BDF8"
            }
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id).put("replace_tag", replaceTag).put("dismiss_id", dismissId)
        put("clear_notification", clearNotification).put("thread_id", threadId)
        put("topic", topic).put("snooze_topic", snoozeTopic).put("title", title).put("message", message).put("badge", badge)
        put("occurrence_count", occurrenceCount.coerceAtLeast(1)).put("triage_tier", triageTier.wireName)
        put("silent", isSilentHud).put("expandable_details", expandableDetails).put("accent_hex", accentHex)
        put("media_url", mediaUrl).put("camera_entity_id", cameraEntityId).put("snapshot_url", snapshotUrl)
        put("privacy_redacted_summary", privacyRedactedSummary).put("source_surface", sourceSurface)
        if (expiresAtMs > 0L) put("expires_at_ms", expiresAtMs)
        put("url", url).put("callback_url", callbackUrl).put("channel", channel)
        put("position", position).put("duration_s", durationSeconds).put("timestamp_ms", timestampMs)
        put("post_system_notification", postSystemNotification)
        put("source", source.wireName).put("source_device_id", sourceDeviceId).put("source_package", sourcePackage)
        put("source_plugin_id", sourcePluginId)
        if (sourceCapabilities != null) put("source_capabilities", sourceCapabilities.toJson())
        put("mesh_dedup_key", meshDedupKey).put("sync_state", syncState.wireName)
        put("dismissed_at_ms", dismissedAtMs).put("dismissed_expires_at_ms", dismissedExpiresAtMs)
        put("origin_os_keys", JSONObject(originOsKeys))
        put("actions", JSONArray(actions.map { it.toJson() }))
        if (badgeCount != null) put("badge_count", badgeCount)
        if (liveCard != null) put("live_card", liveCard.toJson())
        if (aiDraftReply != null) put("ai_draft_reply", aiDraftReply.toJson())
        if (aiReflexPrompt != null) put("ai_reflex_prompt", aiReflexPrompt.toJson())
        if (escalation != null) put("escalation", escalation.toJson())
        if (androidExtras != null) put("android", androidExtras.toJson())
        if (tvExtras != null) put("tv", tvExtras.toJson())
        if (windowsExtras != null) put("windows", windowsExtras.toJson())
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        fun fromJson(raw: String): NotificationEnvelope = fromJson(JSONObject(raw))
        fun fromJson(obj: JSONObject): NotificationEnvelope {
            val tier = TriageTier.fromWire(obj.str("triage_tier", "triageTier"))
            val tag = obj.str("replace_tag", "replaceTag", "tag")
            val originObj = obj.optJSONObject("origin_os_keys") ?: obj.optJSONObject("originOsKeys")
            val originMap = buildMap<String, String> {
                if (originObj != null) {
                    val keys = originObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = originObj.optString(k).trim()
                        if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                    }
                }
            }
            return NotificationEnvelope(
                id = obj.optString("id").trim().ifBlank { tag }.ifBlank { "notice_${System.currentTimeMillis()}" },
                replaceTag = tag,
                dismissId = obj.str("dismiss_id", "dismissId"),
                clearNotification = obj.optBoolean("clear_notification", obj.optBoolean("clearNotification", false)),
                threadId = obj.str("thread_id", "threadId"),
                topic = obj.optString("topic").trim().ifBlank { "smarthome" },
                snoozeTopic = obj.str("snooze_topic", "snoozeTopic"),
                title = obj.optString("title").trim(),
                message = obj.str("message", "body"),
                badge = obj.str("badge", "source_label"),
                occurrenceCount = obj.optInt("occurrence_count", obj.optInt("occurrenceCount", 1)).coerceAtLeast(1),
                triageTier = tier,
                silent = obj.optBoolean("silent", false) || tier == TriageTier.SILENT,
                badgeCount = obj.optIntOrNull("badge_count") ?: obj.optIntOrNull("badgeCount"),
                expandableDetails = obj.str("expandable_details", "expandableDetails", "details"),
                accentHex = obj.str("accent_hex", "accentHex"),
                mediaUrl = obj.str("media_url", "mediaUrl"),
                cameraEntityId = obj.str("camera_entity_id", "cameraEntityId"),
                snapshotUrl = obj.str("snapshot_url", "snapshotUrl"),
                privacyRedactedSummary = obj.str("privacy_redacted_summary", "privacyRedactedSummary"),
                sourceSurface = obj.str("source_surface", "sourceSurface"),
                expiresAtMs = obj.optLong("expires_at_ms", obj.optLong("expiresAtMs", 0L)).coerceAtLeast(0L),
                url = obj.optString("url").trim(),
                callbackUrl = obj.str("callback_url", "callbackUrl"),
                channel = obj.optString("channel").trim().ifBlank { "alerts" },
                position = obj.optString("position").trim().ifBlank { "top_end" },
                durationSeconds = obj.optInt("duration_s", obj.optInt("durationSeconds", 8)).coerceIn(2, 120),
                postSystemNotification = obj.optBoolean("post_system_notification", obj.optBoolean("postSystemNotification", true)),
                timestampMs = obj.optLong("timestamp_ms", obj.optLong("timestampMs", 0L)),
                actions = obj.optJSONArray("actions").toObjectList().map(NotifyAction::fromJson).filter { it.id.isNotBlank() && it.label.isNotBlank() },
                liveCard = (obj.optJSONObject("live_card") ?: obj.optJSONObject("liveCard"))?.let(LiveCardSpec::fromJson),
                source = NotificationSource.fromWire(obj.optString("source")),
                sourceDeviceId = obj.str("source_device_id", "sourceDeviceId"),
                sourcePackage = obj.str("source_package", "sourcePackage"),
                sourcePluginId = obj.str("source_plugin_id", "sourcePluginId"),
                sourceCapabilities = (obj.optJSONObject("source_capabilities") ?: obj.optJSONObject("sourceCapabilities"))?.let(NotificationSourceCapabilities::fromJson),
                meshDedupKey = obj.str("mesh_dedup_key", "meshDedupKey"),
                originOsKeys = originMap,
                syncState = SyncState.fromWire(obj.str("sync_state", "syncState")),
                dismissedAtMs = obj.optLong("dismissed_at_ms", obj.optLong("dismissedAtMs", 0L)),
                dismissedExpiresAtMs = obj.optLong("dismissed_expires_at_ms", obj.optLong("dismissedExpiresAtMs", 0L)),
                aiDraftReply = (obj.optJSONObject("ai_draft_reply") ?: obj.optJSONObject("aiDraftReply"))?.let(AiDraftReplySpec::fromJson),
                aiReflexPrompt = (obj.optJSONObject("ai_reflex_prompt") ?: obj.optJSONObject("aiReflexPrompt"))?.let(AiReflexPromptSpec::fromJson),
                escalation = obj.optJSONObject("escalation")?.let(EscalationSpec::fromJson),
                androidExtras = obj.optJSONObject("android")?.let(AndroidNotificationExtras::fromJson),
                tvExtras = obj.optJSONObject("tv")?.let(TvNotificationExtras::fromJson),
                windowsExtras = obj.optJSONObject("windows")?.let(WindowsNotificationExtras::fromJson),
            )
        }
    }
}

data class AutopilotStatusBadge(
    val mode: String, val label: String, val active: Boolean,
    val pendingApprovals: Int = 0, val summary: String = "", val accentHex: String = "#38BDF8",
) {
    fun toJson(): JSONObject = JSONObject().put("mode", mode).put("label", label).put("active", active)
        .put("pending_approvals", pendingApprovals).put("summary", summary).put("accent_hex", accentHex)

    companion object {
        fun fromJson(obj: JSONObject): AutopilotStatusBadge = AutopilotStatusBadge(
            mode = obj.optString("mode", "idle").trim(), label = obj.optString("label").trim(),
            active = obj.optBoolean("active", false),
            pendingApprovals = obj.optInt("pending_approvals", obj.optInt("pendingApprovals", 0)).coerceAtLeast(0),
            summary = obj.optString("summary").trim(), accentHex = obj.str("accent_hex", "accentHex").ifBlank { "#38BDF8" },
        )
    }
}

data class ScreensaverApplianceCard(
    val id: String, val name: String, val stateLabel: String,
    val progressPercent: Int? = null, val etaMinutes: Int? = null,
    val etaLabel: String = "", val icon: String = "", val accentHex: String = "#38BDF8", val urgent: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("state_label", stateLabel)
        .put("eta_label", etaLabel).put("icon", icon).put("accent_hex", accentHex).put("urgent", urgent).apply {
            if (progressPercent != null) put("progress_percent", progressPercent.coerceIn(0, 100))
            if (etaMinutes != null) put("eta_minutes", etaMinutes.coerceAtLeast(0))
        }

    companion object {
        fun fromJson(obj: JSONObject): ScreensaverApplianceCard = ScreensaverApplianceCard(
            id = obj.optString("id").trim(),
            name = obj.optString("name").trim(),
            stateLabel = obj.str("state_label", "stateLabel"),
            progressPercent = (obj.optIntOrNull("progress_percent") ?: obj.optIntOrNull("progressPercent"))?.coerceIn(0, 100),
            etaMinutes = (obj.optIntOrNull("eta_minutes") ?: obj.optIntOrNull("etaMinutes"))?.coerceAtLeast(0),
            etaLabel = obj.str("eta_label", "etaLabel"),
            icon = obj.optString("icon").trim(),
            accentHex = obj.str("accent_hex", "accentHex").ifBlank { "#38BDF8" },
            urgent = obj.optBoolean("urgent", false),
        )
    }
}

data class ScreensaverLivePayload(
    val timestampMs: Long = 0L,
    val scenarioLabel: String = "",
    val haOnline: Boolean = true,
    val autopilot: AutopilotStatusBadge? = null,
    val appliances: List<ScreensaverApplianceCard> = emptyList(),
    val activeNotices: List<NotificationEnvelope> = emptyList(),
    val kpiPills: List<String> = emptyList(),
    val weatherWarning: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("timestamp_ms", timestampMs).put("scenario_label", scenarioLabel)
        .put("ha_online", haOnline).put("weather_warning", weatherWarning)
        .put("appliances", JSONArray(appliances.map { it.toJson() }))
        .put("active_notices", JSONArray(activeNotices.map { it.toJson() }))
        .put("kpi_pills", JSONArray(kpiPills)).apply { if (autopilot != null) put("autopilot", autopilot.toJson()) }

    fun toJsonString(): String = toJson().toString()

    companion object {
        fun fromJson(raw: String): ScreensaverLivePayload = fromJson(JSONObject(raw))
        fun fromJson(obj: JSONObject): ScreensaverLivePayload = ScreensaverLivePayload(
            timestampMs = obj.optLong("timestamp_ms", obj.optLong("timestampMs", 0L)),
            scenarioLabel = obj.str("scenario_label", "scenarioLabel"),
            haOnline = obj.optBoolean("ha_online", obj.optBoolean("haOnline", true)),
            autopilot = obj.optJSONObject("autopilot")?.let(AutopilotStatusBadge::fromJson),
            appliances = obj.optJSONArray("appliances").toObjectList().map(ScreensaverApplianceCard::fromJson),
            activeNotices = (obj.optJSONArray("active_notices") ?: obj.optJSONArray("activeNotices")).toObjectList().map(NotificationEnvelope::fromJson),
            kpiPills = (obj.optJSONArray("kpi_pills") ?: obj.optJSONArray("kpiPills")).toStringList(),
            weatherWarning = obj.str("weather_warning", "weatherWarning"),
        )
    }
}

private val FINANCE_META_TOKENS = listOf(
    "finance", "banking", "bank", "money", "payment", "wallet", "crypto", "depot",
    "portfolio", "moneymanager", "trade_republic", "traderepublic", "finanz", "konto",
    "rechnung", "budget", "transaction", "transaktion", "steuer", "salary", "gehalt",
)
private val IBAN_RE = Regex("""\b[A-Z]{2}\d{2}(?:\s?[A-Z0-9]{4}){2,7}(?:\s?[A-Z0-9]{1,4})?\b""")
private val FINANCE_TEXT_RE = Regex(
    """\b(?:iban|bic|swift|sepa|giro(?:konto)?|tagesgeld|festgeld|sparkasse|volksbank|raiffeisenbank|commerzbank|deutsche\s+bank|postbank|dkb|n26|revolut|ing-?diba|consorsbank|comdirect|trade\s?republic|scalable\s?capital|moneymanager|paypal|klarna|visa|mastercard|amex|kreditkarte|kontostand|saldo|depotwert|depot|aktien?|etfs?|dividende|umsatz|umsätze|umsaetze|abbuchung|lastschrift|überweisung|ueberweisung|gutschrift|einzahlung|auszahlung|gehalt|kontoauszug|bankdaten|bankverbindung|banktermin|bankkonto|bank\s+account|credit\s+card|bank\s+transfer|finanz\w*|bank(?:ing|en|s)?|payment|transaction|transaktion)\b""",
    RegexOption.IGNORE_CASE,
)

private fun JSONObject.str(vararg keys: String): String = keys.firstNotNullOfOrNull { optString(it).trim().takeIf(String::isNotEmpty) }.orEmpty()
private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key) else null
private fun JSONArray?.toObjectList(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)
private fun JSONArray?.toStringList(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).trim().takeIf(String::isNotEmpty) }
