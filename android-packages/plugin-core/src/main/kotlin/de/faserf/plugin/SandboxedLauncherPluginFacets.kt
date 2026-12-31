// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject

internal fun buildSandboxedNotificationAssistantFacet(
    manifest: PluginManifest,
    source: String,
    runtime: SandboxedPluginRuntime,
    mergeContext: (JSONObject) -> JSONObject,
): NotificationAssistantProvider = object : NotificationAssistantProvider {
    override val providerId: String = manifest.slug
    override val displayName: String = manifest.name

    override suspend fun triageNotification(payloadJson: String): AssistantTriageResult? {
        val payload = runCatching { JSONObject(payloadJson) }.getOrDefault(JSONObject())
        val json = runtime.executeHook(manifest, source, PluginHook.ON_NOTIFICATION_TRIAGE, mergeContext(payload))
            .getOrNull() ?: return null
        if (json.length() == 0) return null
        val recommended = json.optCleanString("recommended_action")
            ?: json.optCleanString("action")
            ?: "keep"
        val priority = when {
            json.has("priority_score") && !json.isNull("priority_score") -> json.optDouble("priority_score", 0.5)
            json.has("confidence") && !json.isNull("confidence") -> json.optDouble("confidence", 0.5)
            else -> 0.5
        }
        val routineObj = json.optJSONObject("routine_suggestion")
        return AssistantTriageResult(
            pluginId = manifest.slug,
            recommendedAction = recommended,
            priorityScore = priority,
            extractedOtp = json.optCleanString("extracted_otp") ?: json.optCleanString("otp").orEmpty(),
            trackingNumber = json.optCleanString("tracking_number").orEmpty(),
            draftReply = json.optCleanString("draft_reply") ?: json.optCleanString("reply").orEmpty(),
            draftConfidence = json.optDouble("draft_confidence", json.optDouble("confidence", 0.0)),
            reflexQuestion = json.optCleanString("reflex_question").orEmpty(),
            reflexPatternId = json.optCleanString("reflex_pattern_id")
                ?: routineObj?.optCleanString("routine_id").orEmpty(),
            proposedJobAction = json.optCleanString("proposed_job_action")
                ?: routineObj?.optCleanString("routine_id").orEmpty(),
            reason = json.optCleanString("reason") ?: routineObj?.optCleanString("reason").orEmpty(),
        )
    }

    override suspend fun executeAssistantJob(jobId: String, paramsJson: String): AssistantJobResult {
        val jobObj = runCatching { JSONObject(paramsJson) }.getOrDefault(JSONObject()).apply {
            if (!has("kind")) put("kind", jobId)
            if (!has("job_id")) put("job_id", jobId)
        }
        val ctx = mergeContext(JSONObject().put("job", jobObj))
        return runtime.executeHook(manifest, source, PluginHook.ON_ASSISTANT_JOB, ctx).fold(
            onSuccess = { json ->
                val ok = if (json.has("ok")) json.optBoolean("ok", true) else json.optBoolean("success", true)
                val summary = json.optCleanString("summary")
                    ?: json.optCleanString("error")
                    ?: json.optCleanString("job")
                    ?: jobId
                AssistantJobResult(
                    ok = ok,
                    summary = summary,
                    auditEntry = json.toString(),
                    undoPayload = json.optCleanString("undo_payload").orEmpty(),
                )
            },
            onFailure = { err ->
                AssistantJobResult(ok = false, summary = err.message ?: "Assistant job failed")
            },
        )
    }

    override suspend fun onReflexFeedback(patternId: String, approved: Boolean) {
        val feedback = JSONObject()
            .put("pattern_id", patternId)
            .put("routine_id", patternId)
            .put("approved", approved)
            .put("decision", if (approved) "approve_routine" else "deny_routine")
        runtime.executeHook(manifest, source, PluginHook.ON_REFLEX_FEEDBACK, mergeContext(JSONObject().put("feedback", feedback)))
    }
}

internal fun buildSandboxedNotificationSourceFacet(
    manifest: PluginManifest,
    source: String,
    runtime: SandboxedPluginRuntime,
    mergeContext: (JSONObject) -> JSONObject,
): NotificationSourceProvider = object : NotificationSourceProvider {
    override val sourcePluginId: String = manifest.slug
    override val displayName: String = manifest.name

    override suspend fun pollNotifications(userContextJson: String): List<String> {
        val extra = runCatching { JSONObject(userContextJson) }.getOrDefault(JSONObject())
        val json = runtime.executeHook(manifest, source, PluginHook.ON_NOTIFICATION_SOURCE_POLL, mergeContext(extra))
            .getOrNull() ?: return emptyList()
        val arr = json.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(it.toString()) }
            }
        }
    }

    override suspend fun dismissRemote(notificationId: String, osKey: String): NotificationSourceOpResult {
        val item = JSONObject().put("id", notificationId).put("os_key", osKey.ifBlank { notificationId })
        val ctx = mergeContext(JSONObject().put("item", item))
        return runtime.executeHook(manifest, source, PluginHook.ON_NOTIFICATION_SOURCE_DISMISS, ctx).fold(
            onSuccess = { json ->
                val ok = if (json.has("ok")) json.optBoolean("ok", true) else json.optBoolean("success", true)
                NotificationSourceOpResult(
                    ok = ok,
                    error = if (ok) "" else (json.optCleanString("error") ?: "dismiss_failed"),
                    detail = json.toString(),
                )
            },
            onFailure = { err -> NotificationSourceOpResult(ok = false, error = err.message ?: "dismiss_failed") },
        )
    }

    override suspend fun executeRemoteAction(
        notificationId: String,
        actionId: String,
        paramsJson: String,
    ): NotificationSourceOpResult {
        val actionObj = runCatching { JSONObject(paramsJson) }.getOrDefault(JSONObject()).apply {
            if (!has("item_id")) put("item_id", notificationId)
            if (!has("os_key")) put("os_key", notificationId)
            if (!has("action_id")) put("action_id", actionId)
        }
        val ctx = mergeContext(JSONObject().put("action", actionObj))
        return runtime.executeHook(manifest, source, PluginHook.ON_NOTIFICATION_SOURCE_ACT, ctx).fold(
            onSuccess = { json ->
                val ok = if (json.has("ok")) json.optBoolean("ok", true) else json.optBoolean("success", true)
                NotificationSourceOpResult(
                    ok = ok,
                    error = if (ok) "" else (json.optCleanString("error") ?: "action_failed"),
                    detail = json.toString(),
                )
            },
            onFailure = { err -> NotificationSourceOpResult(ok = false, error = err.message ?: "action_failed") },
        )
    }

    override suspend fun replyRemote(notificationId: String, replyText: String): NotificationSourceOpResult =
        executeRemoteAction(notificationId, "reply", JSONObject().put("reply_text", replyText).toString())

    override suspend fun markReadRemote(notificationId: String): NotificationSourceOpResult =
        executeRemoteAction(notificationId, "mark_read", "{}")
}

internal fun JSONArray?.toPluginShelfItems(): List<PluginShelfItem> {
    if (this == null) return emptyList()
    return buildList {
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            val id = o.optCleanString("id") ?: continue
            add(
                PluginShelfItem(
                    id = id,
                    title = o.optCleanString("title") ?: id,
                    subtitle = o.optCleanString("subtitle"),
                    imageUrl = o.optCleanString("image_url") ?: o.optCleanString("imageUrl"),
                    deepLink = o.optCleanString("deep_link") ?: o.optCleanString("deepLink"),
                    badge = o.optCleanString("badge"),
                ),
            )
        }
    }
}

internal fun JSONArray?.toPluginSearchHits(slug: String): List<PluginSearchHit> {
    if (this == null) return emptyList()
    return buildList {
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            val id = o.optCleanString("id") ?: continue
            add(
                PluginSearchHit(
                    id = id,
                    pluginSlug = slug,
                    title = o.optCleanString("title") ?: id,
                    subtitle = o.optCleanString("subtitle") ?: o.optCleanString("description"),
                    imageUrl = o.optCleanString("image_url") ?: o.optCleanString("imageUrl"),
                    deepLink = o.optCleanString("deep_link") ?: o.optCleanString("deepLink") ?: o.optCleanString("path"),
                    kind = o.optCleanString("kind") ?: o.optCleanString("type") ?: "item",
                    score = o.optDouble("score", 0.0),
                ),
            )
        }
    }
}

internal fun JSONArray?.toPluginMediaItems(defaultLibraryId: String): List<PluginMediaItem> {
    if (this == null) return emptyList()
    return buildList {
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            val id = o.optCleanString("id") ?: continue
            add(
                PluginMediaItem(
                    id = id,
                    libraryId = o.optCleanString("library_id") ?: defaultLibraryId,
                    title = o.optCleanString("title") ?: id,
                    subtitle = o.optCleanString("subtitle"),
                    kind = o.optCleanString("kind") ?: "movie",
                    imageUrl = o.optCleanString("image_url") ?: o.optCleanString("imageUrl"),
                    deepLink = o.optCleanString("deep_link") ?: o.optCleanString("deepLink"),
                    previewRequest = o.optJSONObject("preview_request")?.let(InlinePreviewRequest::fromJson),
                ),
            )
        }
    }
}

internal fun JSONArray?.toPluginAudioTracks(slug: String): List<PluginAudioTrack> {
    if (this == null) return emptyList()
    return buildList {
        for (i in 0 until length()) {
            val o = optJSONObject(i) ?: continue
            val id = o.optCleanString("id") ?: continue
            add(
                PluginAudioTrack(
                    id = id,
                    title = o.optCleanString("title") ?: id,
                    artist = o.optCleanString("artist").orEmpty(),
                    album = o.optCleanString("album"),
                    durationMs = o.optLong("duration_ms", 0L),
                    artworkUrl = o.optCleanString("artwork_url") ?: o.optCleanString("artworkUrl"),
                    sourcePlugin = slug,
                ),
            )
        }
    }
}

internal fun JSONObject.toPluginAnyMap(): Map<String, Any?> = buildMap {
    for (k in keys()) {
        val v = opt(k)
        put(k, if (v === JSONObject.NULL) null else v)
    }
}
