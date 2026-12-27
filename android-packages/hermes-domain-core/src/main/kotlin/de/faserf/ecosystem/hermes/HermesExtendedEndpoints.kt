// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

import org.json.JSONArray
import org.json.JSONObject

/**
 * Extended canonical `/api/v1/<wildcard>` client methods for kept former Jarvis capabilities:
 * Unified Coding Fleet (Paseo + Jules + AGY), Team Agora live mutations, OpenWiki + Memory,
 * Finance Beleg-OCR / Tax / Trading Sentinel, Commute Buffer, News Bookmarks, OmniDesk,
 * Duplex Voice, and 1-Scan Bootstrap.
 */
suspend fun HermesDomainClient.getUnifiedCodingSessions(): DomainResult<List<UnifiedCodingSession>> {
    val live = hub.getJson(HermesEndpoints.CODING_SESSIONS) ?: hub.getJson(HermesEndpoints.PASEO_SESSIONS)
    if (live != null) {
        cache.put(HermesEndpoints.CODING_SESSIONS, live)
        return DomainResult(parseUnifiedCodingSessions(live), fromCache = false)
    }
    val cached = cache.get(HermesEndpoints.CODING_SESSIONS)
    return if (cached != null) {
        DomainResult(parseUnifiedCodingSessions(cached), fromCache = true, error = "offline_cache")
    } else {
        DomainResult(emptyList(), fromCache = true, error = "unreachable")
    }
}

suspend fun HermesDomainClient.dispatchCodingTask(
    prompt: String,
    repo: String = "",
    branch: String = "main",
    provider: String = "auto",
): Boolean {
    val payload = JSONObject()
        .put("prompt", prompt)
        .put("repo", repo)
        .put("branch", branch)
        .put("provider", provider)
    if (hub.postJson(HermesEndpoints.CODING_DISPATCH, payload) != null) return true
    enqueueMutation(HermesMiniAppId.CODING_FLEET, payload)
    return false
}

suspend fun HermesDomainClient.cancelCodingSession(sessionId: String): Boolean {
    val payload = JSONObject().put("session_id", sessionId).put("action", "cancel")
    if (hub.postJson("${HermesEndpoints.CODING_SESSIONS}/$sessionId/cancel", payload) != null) return true
    enqueueMutation(HermesMiniAppId.CODING_FLEET, payload)
    return false
}

suspend fun HermesDomainClient.triggerAgoraCycle(topic: String): Boolean {
    val payload = JSONObject().put("topic", topic).put("action", "cycle")
    if (hub.postJson(HermesEndpoints.AGORA_CYCLES, payload) != null) return true
    enqueueMutation(HermesMiniAppId.AGORA, payload)
    return false
}

suspend fun HermesDomainClient.updateAgoraKanbanTask(taskId: String, column: String): Boolean {
    val payload = JSONObject().put("task_id", taskId).put("column", column).put("action", "move")
    if (hub.postJson("${HermesEndpoints.AGORA_KANBAN}/$taskId", payload) != null) return true
    enqueueMutation(HermesMiniAppId.AGORA, payload)
    return false
}

suspend fun HermesDomainClient.addMemoryNote(title: String, body: String, pinned: Boolean = true, tags: List<String> = emptyList()): Boolean {
    val payload = JSONObject()
        .put("action", "add_note")
        .put("title", title)
        .put("content", body)
        .put("pinned", pinned)
        .put("tags", JSONArray(tags))
    if (hub.postJson(HermesEndpoints.MEMORY_NOTES, payload) != null) return true
    enqueueMutation(HermesMiniAppId.MEMORY, payload)
    return false
}

suspend fun HermesDomainClient.setMemoryNotePinned(noteId: String, pinned: Boolean): Boolean {
    val payload = JSONObject().put("note_id", noteId).put("pinned", pinned).put("action", "pin")
    if (hub.postJson("${HermesEndpoints.MEMORY_NOTES}/$noteId/pin", payload) != null) return true
    enqueueMutation(HermesMiniAppId.MEMORY, payload)
    return false
}

suspend fun HermesDomainClient.rollbackActionReceipt(receiptId: String): Boolean {
    val payload = JSONObject().put("receipt_id", receiptId).put("action", "rollback")
    if (hub.postJson("${HermesEndpoints.RECEIPTS}/$receiptId/rollback", payload) != null) return true
    enqueueMutation(HermesMiniAppId.MEMORY, payload)
    return false
}

suspend fun HermesDomainClient.getOpenWikiPages(repo: String = ""): DomainResult<List<OpenWikiPage>> {
    val path = if (repo.isBlank()) HermesEndpoints.MEMORY_WIKI else "${HermesEndpoints.MEMORY_WIKI}/$repo"
    val live = hub.getJson(path)
    if (live != null) {
        cache.put(path, live)
        return DomainResult(parseOpenWikiPages(live), fromCache = false)
    }
    val cached = cache.get(path)
    return if (cached != null) DomainResult(parseOpenWikiPages(cached), fromCache = true, error = "offline_cache")
    else DomainResult(emptyList(), fromCache = true, error = "unreachable")
}

suspend fun HermesDomainClient.synthesizeOpenWiki(repo: String): Boolean {
    val payload = JSONObject().put("repo", repo).put("action", "synthesize")
    if (hub.postJson(HermesEndpoints.MEMORY_WIKI_SYNTHESIZE, payload) != null) return true
    enqueueMutation(HermesMiniAppId.MEMORY, payload)
    return false
}

suspend fun HermesDomainClient.setNewsBookmark(articleId: String, saved: Boolean, title: String = "", url: String = ""): Boolean {
    val payload = JSONObject()
        .put("article_id", articleId)
        .put("saved", saved)
        .put("title", title)
        .put("url", url)
    if (hub.postJson(HermesEndpoints.NEWS_BOOKMARKS, payload) != null) return true
    enqueueMutation(HermesMiniAppId.NEWS, payload)
    return false
}

suspend fun HermesDomainClient.ingestBelegOcr(documentId: String): BelegOcrResult? {
    val resp = hub.postJson(HermesEndpoints.FINANCE_OCR_INGEST, JSONObject().put("document_id", documentId)) ?: return null
    return BelegOcrResult(
        documentId = resp.optString("document_id", documentId),
        action = resp.optString("action", "processed"),
        docType = resp.optString("doc_type", ""),
        vendor = resp.optString("vendor", ""),
        amountEur = if (resp.has("amount_eur") && !resp.isNull("amount_eur")) resp.optDouble("amount_eur") else null,
        taxCategory = resp.optString("tax_category", ""),
        receiptId = resp.optString("receipt_id").takeIf { it.isNotBlank() },
    )
}

suspend fun HermesDomainClient.getTradingAlerts(): DomainResult<List<TradingAlertItem>> {
    val live = hub.getJson(HermesEndpoints.FINANCE_TRADING_ALERTS)
    if (live != null) {
        cache.put(HermesEndpoints.FINANCE_TRADING_ALERTS, live)
        return DomainResult(parseTradingAlerts(live), fromCache = false)
    }
    val cached = cache.get(HermesEndpoints.FINANCE_TRADING_ALERTS)
    return if (cached != null) DomainResult(parseTradingAlerts(cached), fromCache = true, error = "offline_cache")
    else DomainResult(emptyList(), fromCache = true, error = "unreachable")
}

suspend fun HermesDomainClient.getCommuteBuffer(): DomainResult<CommuteBufferSnapshot> {
    val live = hub.getJson(HermesEndpoints.COMMUTE_BUFFER)
    if (live != null) {
        cache.put(HermesEndpoints.COMMUTE_BUFFER, live)
        return DomainResult(parseCommuteBuffer(live), fromCache = false)
    }
    val cached = cache.get(HermesEndpoints.COMMUTE_BUFFER)
    return if (cached != null) DomainResult(parseCommuteBuffer(cached), fromCache = true, error = "offline_cache")
    else DomainResult(CommuteBufferSnapshot(), fromCache = true, error = "unreachable")
}

suspend fun HermesDomainClient.getOmniDeskState(): DomainResult<OmniDeskState> {
    val live = hub.getJson(HermesEndpoints.OMNIDESK_STATE)
    if (live != null) {
        cache.put(HermesEndpoints.OMNIDESK_STATE, live)
        return DomainResult(parseOmniDeskState(live), fromCache = false)
    }
    val cached = cache.get(HermesEndpoints.OMNIDESK_STATE)
    return if (cached != null) DomainResult(parseOmniDeskState(cached), fromCache = true, error = "offline_cache")
    else DomainResult(OmniDeskState(), fromCache = true, error = "unreachable")
}

suspend fun HermesDomainClient.sendOmniDeskCommand(state: OmniDeskState): Boolean {
    val payload = JSONObject()
        .put("keyboard_profile", state.keyboardProfile)
        .put("polling_rate_hz", state.pollingRateHz)
        .put("rapid_trigger_mm", state.rapidTriggerMm.toDouble())
        .put("desk_glow_enabled", state.deskGlowEnabled)
        .put("desk_glow_brightness", state.deskGlowBrightness.toDouble())
        .put("desk_glow_scene", state.deskGlowScene)
        .put("ambilight_enabled", state.ambilightEnabled)
        .put("ambilight_mode", state.ambilightMode)
    if (hub.postJson(HermesEndpoints.OMNIDESK_COMMAND, payload) != null) return true
    enqueueMutation(HermesMiniAppId.OMNIDESK, payload)
    return false
}

suspend fun HermesDomainClient.sendDuplexVoiceQuery(text: String, surface: String = "launcher"): DuplexVoiceReply? {
    val resp = hub.postJson(
        HermesEndpoints.VOICE_TALKER,
        JSONObject().put("text", text).put("surface", surface),
    ) ?: return null
    val rObj = resp.optJSONObject("receipt")
    val receipt = rObj?.let {
        ActionReceipt(
            id = it.optString("id"),
            action = it.optString("action"),
            status = it.optString("status", "ok"),
            timestamp = it.optString("timestamp"),
            reversible = it.optBoolean("reversible", false),
        )
    }
    val reply = resp.optString("reply").ifBlank { resp.optString("text") }
    return DuplexVoiceReply(
        replyText = reply,
        spokenText = resp.optString("spoken_text", reply),
        actionId = resp.optString("action_id").takeIf { it.isNotBlank() },
        receipt = receipt,
        callHandoffUrl = resp.optString("call_handoff_url").takeIf { it.isNotBlank() },
    )
}

suspend fun HermesDomainClient.fetchBootstrapConfig(): UnifiedBootstrapConfig? {
    val resp = hub.getJson(HermesEndpoints.DISCOVERY_BOOTSTRAP) ?: return null
    val caps = buildSet {
        resp.optJSONArray("capabilities")?.let { arr -> for (i in 0 until arr.length()) add(arr.optString(i)) }
    }
    val connectors = buildMap {
        resp.optJSONObject("connectors")?.let { o -> for (k in o.keys()) put(k, o.optString(k)) }
    }
    return UnifiedBootstrapConfig(
        hubUrl = resp.optString("hub_url"),
        haUrl = resp.optString("ha_url"),
        omniRouteUrl = resp.optString("omniroute_url"),
        voiceWsUrl = resp.optString("voice_ws_url"),
        eventsSseUrl = resp.optString("events_sse_url"),
        pluginSyncUrl = resp.optString("plugin_sync_url"),
        enabledCapabilities = caps,
        connectors = connectors,
    )
}

private fun parseUnifiedCodingSessions(json: JSONObject): List<UnifiedCodingSession> {
    val arr = json.optJSONArray("sessions") ?: json.optJSONArray("agents") ?: return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            add(
                UnifiedCodingSession(
                    id = o.optString("id"),
                    title = o.optString("title", o.optString("repo", "Session")),
                    provider = o.optString("provider", "paseo"),
                    node = o.optString("node", ""),
                    repo = o.optString("repo", ""),
                    branch = o.optString("branch", "main"),
                    status = o.optString("status", "idle"),
                    lastOutput = o.optString("last_output", ""),
                    prUrl = o.optString("pr_url", ""),
                    ciStatus = o.optString("ci_status", ""),
                ),
            )
        }
    }
}

private fun parseOpenWikiPages(json: JSONObject): List<OpenWikiPage> {
    val arr = json.optJSONArray("pages") ?: json.optJSONArray("repos") ?: return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            add(
                OpenWikiPage(
                    repo = o.optString("repo"),
                    title = o.optString("title", o.optString("repo")),
                    summary = o.optString("summary", ""),
                    markdown = o.optString("markdown", ""),
                    updatedAt = o.optString("updated_at", ""),
                ),
            )
        }
    }
}

private fun parseTradingAlerts(json: JSONObject): List<TradingAlertItem> {
    val arr = json.optJSONArray("alerts") ?: return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            add(
                TradingAlertItem(
                    id = o.optString("id", "alert_$i"),
                    symbol = o.optString("symbol"),
                    signal = o.optString("signal", "watch"),
                    price = o.optDouble("price", 0.0),
                    changePct = o.optDouble("change_pct", 0.0),
                    message = o.optString("message", ""),
                    timestamp = o.optString("timestamp", ""),
                ),
            )
        }
    }
}

private fun parseCommuteBuffer(json: JSONObject): CommuteBufferSnapshot = CommuteBufferSnapshot(
    line = json.optString("line", ""),
    stopName = json.optString("stop_name", ""),
    delayMinutes = json.optInt("delay_minutes", 0),
    rainProbabilityPct = json.optInt("rain_probability_pct", 0),
    earlyBufferMinutes = json.optInt("early_buffer_minutes", 0),
    leaveNow = json.optBoolean("leave_now", false),
    scheduledDeparture = json.optString("scheduled_departure", ""),
    recommendedDeparture = json.optString("recommended_departure", ""),
    advisoryText = json.optString("advisory_text", ""),
)

private fun parseOmniDeskState(json: JSONObject): OmniDeskState = OmniDeskState(
    keyboardProfile = json.optString("keyboard_profile", "Gaming"),
    pollingRateHz = json.optInt("polling_rate_hz", 8000),
    rapidTriggerMm = json.optDouble("rapid_trigger_mm", 0.3).toFloat(),
    deskGlowEnabled = json.optBoolean("desk_glow_enabled", true),
    deskGlowBrightness = json.optDouble("desk_glow_brightness", 0.7).toFloat(),
    deskGlowScene = json.optString("desk_glow_scene", "Focus"),
    ambilightEnabled = json.optBoolean("ambilight_enabled", true),
    ambilightMode = json.optString("ambilight_mode", "Screen Sync"),
)
