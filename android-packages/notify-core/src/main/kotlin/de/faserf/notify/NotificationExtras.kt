// SPDX-License-Identifier: MIT
package de.faserf.notify

import org.json.JSONArray
import org.json.JSONObject

enum class NotificationSource(val wireName: String) {
    NATIVE("native"), HA("ha"), REDROID("redroid"), WINDOWS("windows"), HUB("hub"), WELLBEING("wellbeing"), SYSTEM("system");

    companion object {
        fun fromWire(raw: String?): NotificationSource =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: NATIVE
    }
}

enum class SyncState(val wireName: String) {
    ACTIVE("active"), AI_DIGEST("ai_digest"), SNOOZED("snoozed"), DISMISSED_AI("dismissed_ai"), DISMISSED_USER("dismissed_user");

    val isDismissed: Boolean get() = this == DISMISSED_AI || this == DISMISSED_USER

    companion object {
        fun fromWire(raw: String?): SyncState =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: ACTIVE
    }
}

enum class NotificationStyle(val wireName: String) {
    DEFAULT("default"), BIG_TEXT("big_text"), BIG_PICTURE("big_picture"), INBOX("inbox"),
    MESSAGING("messaging"), CALL("call"), MEDIA("media"), PROGRESS("progress");

    companion object {
        fun fromWire(raw: String?): NotificationStyle =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}

enum class EscalationTier(val wireName: String, val level: Int) {
    AMBIENT("ambient", 0), STANDARD("standard", 1), NAGGING("nagging", 2), CRITICAL_OVERLAY("critical_overlay", 3);

    companion object {
        fun fromWire(raw: String?): EscalationTier =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: STANDARD
    }
}

enum class EscalationPreset(val wireName: String) {
    DEFAULT("default"), SHORTS_AGGRESSIVE("shorts_aggressive"),
    EYE_CARE_FIRM("eye_care_firm"), STAND_UP_GENTLE_TO_FIRM("stand_up_gentle_to_firm");

    companion object {
        fun fromWire(raw: String?): EscalationPreset =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: DEFAULT
    }
}

data class EscalationSpec(
    val tier: EscalationTier = EscalationTier.STANDARD,
    val preset: EscalationPreset = EscalationPreset.DEFAULT,
    val stepIndex: Int = 0,
    val snoozeCount: Int = 0,
    val maxSnoozes: Int = 2,
    val holdToDismissMs: Long = 0L,
    val repromptAfterSeconds: Int = 0,
    val requireAck: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("tier", tier.wireName).put("preset", preset.wireName)
        .put("step_index", stepIndex).put("snooze_count", snoozeCount)
        .put("max_snoozes", maxSnoozes).put("hold_to_dismiss_ms", holdToDismissMs)
        .put("reprompt_after_s", repromptAfterSeconds).put("require_ack", requireAck)

    companion object {
        fun fromJson(obj: JSONObject): EscalationSpec = EscalationSpec(
            tier = EscalationTier.fromWire(obj.optString("tier")),
            preset = EscalationPreset.fromWire(obj.optString("preset")),
            stepIndex = obj.optInt("step_index", 0).coerceAtLeast(0),
            snoozeCount = obj.optInt("snooze_count", 0).coerceAtLeast(0),
            maxSnoozes = obj.optInt("max_snoozes", 2).coerceAtLeast(0),
            holdToDismissMs = obj.optLong("hold_to_dismiss_ms", 0L).coerceAtLeast(0L),
            repromptAfterSeconds = obj.optInt("reprompt_after_s", 0).coerceAtLeast(0),
            requireAck = obj.optBoolean("require_ack", false),
        )
    }
}

data class AiDraftReplySpec(
    val text: String, val confidence: Double = 0.7, val contextSummary: String = "", val modelTier: String = "aicore_nano",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("text", text).put("confidence", confidence.coerceIn(0.0, 1.0))
        .put("context_summary", contextSummary).put("model_tier", modelTier)

    companion object {
        fun fromJson(obj: JSONObject): AiDraftReplySpec? {
            val t = obj.optString("text").trim()
            if (t.isEmpty()) return null
            return AiDraftReplySpec(
                text = t,
                confidence = obj.optDouble("confidence", 0.7).coerceIn(0.0, 1.0),
                contextSummary = obj.optString("context_summary").trim(),
                modelTier = obj.optString("model_tier", "aicore_nano").trim(),
            )
        }
    }
}

data class AiReflexPromptSpec(val patternId: String, val question: String, val proposedAction: String) {
    fun toJson(): JSONObject = JSONObject()
        .put("pattern_id", patternId).put("question", question).put("proposed_action", proposedAction)

    companion object {
        fun fromJson(obj: JSONObject): AiReflexPromptSpec? {
            val pid = obj.optString("pattern_id").trim()
            val q = obj.optString("question").trim()
            val a = obj.optString("proposed_action").trim()
            return if (pid.isEmpty() || q.isEmpty() || a.isEmpty()) null else AiReflexPromptSpec(pid, q, a)
        }
    }
}

data class ProgressSegment(val length: Int, val colorHex: String = "") {
    fun toJson(): JSONObject = JSONObject().put("length", length.coerceAtLeast(1)).put("color_hex", colorHex)

    companion object {
        fun fromJson(obj: JSONObject): ProgressSegment =
            ProgressSegment(obj.optInt("length", 1).coerceAtLeast(1), obj.optString("color_hex").trim())
    }
}

data class ProgressPoint(val position: Int, val colorHex: String = "") {
    fun toJson(): JSONObject = JSONObject().put("position", position.coerceAtLeast(0)).put("color_hex", colorHex)

    companion object {
        fun fromJson(obj: JSONObject): ProgressPoint =
            ProgressPoint(obj.optInt("position", 0).coerceAtLeast(0), obj.optString("color_hex").trim())
    }
}

data class MessagingItem(val sender: String, val text: String, val timestampMs: Long = 0L, val isSelf: Boolean = false) {
    fun toJson(): JSONObject = JSONObject()
        .put("sender", sender).put("text", text).put("timestamp_ms", timestampMs).put("is_self", isSelf)

    companion object {
        fun fromJson(obj: JSONObject): MessagingItem = MessagingItem(
            obj.optString("sender").trim(), obj.optString("text").trim(),
            obj.optLong("timestamp_ms", 0L), obj.optBoolean("is_self", false),
        )
    }
}

data class AndroidNotificationExtras(
    val style: NotificationStyle = NotificationStyle.DEFAULT,
    val channelId: String = "",
    val groupKey: String = "",
    val isGroupSummary: Boolean = false,
    val shortcutId: String = "",
    val bubble: Boolean = false,
    val chronometerMs: Long? = null,
    val chronometerCountdown: Boolean = false,
    val sticky: Boolean = false,
    val persistent: Boolean = false,
    val colorized: Boolean = false,
    val sensitive: Boolean = false,
    val promotedLiveUpdate: Boolean = false,
    val shortCriticalText: String = "",
    val progress: Int? = null,
    val progressMax: Int = 100,
    val progressIndeterminate: Boolean = false,
    val progressSegments: List<ProgressSegment> = emptyList(),
    val progressPoints: List<ProgressPoint> = emptyList(),
    val inboxLines: List<String> = emptyList(),
    val messages: List<MessagingItem> = emptyList(),
    val callerName: String = "",
    val isVideoCall: Boolean = false,
    val replyHint: String = "",
    val semanticAction: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("style", style.wireName).put("channel_id", channelId).put("group_key", groupKey)
        put("is_group_summary", isGroupSummary).put("shortcut_id", shortcutId).put("bubble", bubble)
        if (chronometerMs != null) put("chronometer_ms", chronometerMs)
        put("chronometer_countdown", chronometerCountdown).put("sticky", sticky).put("persistent", persistent)
        put("colorized", colorized).put("sensitive", sensitive).put("promoted_live_update", promotedLiveUpdate)
        put("short_critical_text", shortCriticalText).put("progress_max", progressMax.coerceAtLeast(1))
        if (progress != null) put("progress", progress)
        put("progress_indeterminate", progressIndeterminate)
        put("progress_segments", JSONArray(progressSegments.map { it.toJson() }))
        put("progress_points", JSONArray(progressPoints.map { it.toJson() }))
        put("inbox_lines", JSONArray(inboxLines))
        put("messages", JSONArray(messages.map { it.toJson() }))
        put("caller_name", callerName).put("is_video_call", isVideoCall)
        put("reply_hint", replyHint).put("semantic_action", semanticAction)
    }

    companion object {
        fun fromJson(obj: JSONObject): AndroidNotificationExtras = AndroidNotificationExtras(
            style = NotificationStyle.fromWire(obj.optString("style")),
            channelId = obj.optString("channel_id").trim(),
            groupKey = obj.optString("group_key").trim(),
            isGroupSummary = obj.optBoolean("is_group_summary", false),
            shortcutId = obj.optString("shortcut_id").trim(),
            bubble = obj.optBoolean("bubble", false),
            chronometerMs = if (obj.has("chronometer_ms") && !obj.isNull("chronometer_ms")) obj.optLong("chronometer_ms") else null,
            chronometerCountdown = obj.optBoolean("chronometer_countdown", false),
            sticky = obj.optBoolean("sticky", false),
            persistent = obj.optBoolean("persistent", false),
            colorized = obj.optBoolean("colorized", false),
            sensitive = obj.optBoolean("sensitive", false),
            promotedLiveUpdate = obj.optBoolean("promoted_live_update", false),
            shortCriticalText = obj.optString("short_critical_text").trim(),
            progress = if (obj.has("progress") && !obj.isNull("progress")) obj.optInt("progress") else null,
            progressMax = obj.optInt("progress_max", 100).coerceAtLeast(1),
            progressIndeterminate = obj.optBoolean("progress_indeterminate", false),
            progressSegments = obj.optJSONArray("progress_segments")?.let { arr -> (0 until arr.length()).mapNotNull(arr::optJSONObject).map(ProgressSegment::fromJson) }.orEmpty(),
            progressPoints = obj.optJSONArray("progress_points")?.let { arr -> (0 until arr.length()).mapNotNull(arr::optJSONObject).map(ProgressPoint::fromJson) }.orEmpty(),
            inboxLines = obj.optJSONArray("inbox_lines")?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) } }.orEmpty(),
            messages = obj.optJSONArray("messages")?.let { arr -> (0 until arr.length()).mapNotNull(arr::optJSONObject).map(MessagingItem::fromJson) }.orEmpty(),
            callerName = obj.optString("caller_name").trim(),
            isVideoCall = obj.optBoolean("is_video_call", false),
            replyHint = obj.optString("reply_hint").trim(),
            semanticAction = obj.optString("semantic_action").trim(),
        )
    }
}

data class TvNotificationExtras(
    val overscanSafe: Boolean = true,
    val keepScreenOn: Boolean = false,
    val focusMode: String = "auto",
    val suppressStockToast: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("overscan_safe", overscanSafe).put("keep_screen_on", keepScreenOn)
        .put("focus_mode", focusMode).put("suppress_stock_toast", suppressStockToast)

    companion object {
        fun fromJson(obj: JSONObject): TvNotificationExtras = TvNotificationExtras(
            overscanSafe = obj.optBoolean("overscan_safe", true),
            keepScreenOn = obj.optBoolean("keep_screen_on", false),
            focusMode = obj.optString("focus_mode", "auto").trim().ifBlank { "auto" },
            suppressStockToast = obj.optBoolean("suppress_stock_toast", true),
        )
    }
}

data class WindowsNotificationExtras(
    val scenario: String = "default",
    val heroImageUrl: String = "",
    val appLogoUrl: String = "",
    val attribution: String = "",
    val suppressPopup: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("scenario", scenario).put("hero_image_url", heroImageUrl)
        .put("app_logo_url", appLogoUrl).put("attribution", attribution)
        .put("suppress_popup", suppressPopup)

    companion object {
        fun fromJson(obj: JSONObject): WindowsNotificationExtras = WindowsNotificationExtras(
            scenario = obj.optString("scenario", "default").trim().ifBlank { "default" },
            heroImageUrl = obj.optString("hero_image_url").trim(),
            appLogoUrl = obj.optString("app_logo_url").trim(),
            attribution = obj.optString("attribution").trim(),
            suppressPopup = obj.optBoolean("suppress_popup", false),
        )
    }
}
