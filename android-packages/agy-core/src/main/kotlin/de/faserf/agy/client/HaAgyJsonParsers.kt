// SPDX-License-Identifier: MIT
package de.faserf.agy.client

import de.faserf.agy.model.AgyAccountQuota
import de.faserf.agy.model.AgyAlertEvent
import de.faserf.agy.model.AgyChatMessage
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyNodeInstance
import de.faserf.agy.model.AgySessionsPayload
import de.faserf.agy.model.AgySnapshot
import de.faserf.agy.quota.AgyQuotaSmartRanker
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JSON parsers for `ha-agy-headless` WebSocket responses and HA REST `/api/states` fallback.
 */
internal object HaAgyJsonParsers {
    fun parseSnapshot(resultObj: JSONObject, nowMs: Long = System.currentTimeMillis()): AgySnapshot {
        val rawInstances = resultObj.optJSONArray("instances") ?: JSONArray()
        val instances = ArrayList<AgyNodeInstance>(rawInstances.length())
        val mergedAccounts = LinkedHashMap<String, AgyAccountQuota>()

        for (i in 0 until rawInstances.length()) {
            val obj = rawInstances.optJSONObject(i) ?: continue
            val inst = parseInstance(obj)
            instances.add(inst)
            val accArr = obj.optJSONArray("accounts") ?: JSONArray()
            for (j in 0 until accArr.length()) {
                val accObj = accArr.optJSONObject(j) ?: continue
                val acc = parseAccount(accObj, inst.activeAccount)
                if (acc.email.isNotBlank()) {
                    val prev = mergedAccounts[acc.email]
                    mergedAccounts[acc.email] = if (prev == null) acc else prev.copy(
                        isActive = prev.isActive || acc.isActive,
                        effectivePct = acc.effectivePct ?: prev.effectivePct,
                        gemini5hPct = acc.gemini5hPct ?: prev.gemini5hPct,
                        geminiWeeklyPct = acc.geminiWeeklyPct ?: prev.geminiWeeklyPct,
                    )
                }
            }
        }

        val topAccArr = resultObj.optJSONArray("accounts") ?: JSONArray()
        for (i in 0 until topAccArr.length()) {
            val accObj = topAccArr.optJSONObject(i) ?: continue
            val acc = parseAccount(accObj, "")
            if (acc.email.isNotBlank() && acc.email !in mergedAccounts) {
                mergedAccounts[acc.email] = acc
            }
        }

        val running = instances.count { it.running }
        val attention = instances.count { it.needsAttention }
        return AgySnapshot(
            instances = instances,
            accounts = AgyQuotaSmartRanker.rank(mergedAccounts.values.toList()),
            runningCount = running,
            attentionCount = attention,
            fetchedAtMs = nowMs,
        )
    }

    private fun parseInstance(obj: JSONObject): AgyNodeInstance {
        val name = obj.optString("remote_name").ifBlank { obj.optString("name", "Node") }
        val g5 = obj.optDoubleOrNull("gemini_5h_remaining_pct") ?: obj.optDoubleOrNull("gemini_5h_pct")
        val gw = obj.optDoubleOrNull("gemini_weekly_remaining_pct") ?: obj.optDoubleOrNull("gemini_weekly_pct")
        val c5 = obj.optDoubleOrNull("claude_5h_remaining_pct") ?: obj.optDoubleOrNull("claude_5h_pct")
        val cw = obj.optDoubleOrNull("claude_weekly_remaining_pct") ?: obj.optDoubleOrNull("claude_weekly_pct")
        val state = obj.optString("state", if (obj.optBoolean("online")) "idle" else "offline")
        return AgyNodeInstance(
            entryId = obj.optString("entry_id", ""),
            name = obj.optString("name", name),
            node = obj.optString("node", ""),
            remoteName = name,
            instanceType = obj.optString("instance_type", "remote"),
            runtime = obj.optString("runtime", "docker"),
            online = obj.optBoolean("online", state != "offline"),
            running = obj.optBoolean("running", state == "running"),
            state = state,
            sleepingIdle = state.equals("sleeping_idle", ignoreCase = true) || obj.optBoolean("sleeping_idle"),
            version = obj.optString("version", ""),
            cliVersion = obj.optString("cli_version", ""),
            activeAccount = obj.optString("active_account", ""),
            gemini5hPct = g5,
            geminiWeeklyPct = gw,
            claude5hPct = c5,
            claudeWeeklyPct = cw,
            geminiResetIso = obj.optStringOrNull("gemini_reset"),
            weeklyResetIso = obj.optStringOrNull("gemini_weekly_reset"),
            quotaExhausted = obj.optBoolean("quota_exhausted", false),
            tosHealthy = obj.optBoolean("tos_healthy", true),
            activeSessionId = obj.optStringOrNull("active_session_id"),
            waitingForUser = obj.optBoolean("waiting_for_user", false),
            waitingPrompt = obj.optString("waiting_prompt", ""),
            unfinishedTasksCount = obj.optInt("unfinished_tasks_count", 0),
            batteryPct = if (obj.has("battery_pct") && !obj.isNull("battery_pct")) obj.optInt("battery_pct") else null,
            charging = if (obj.has("charging") && !obj.isNull("charging")) obj.optBoolean("charging") else null,
            tempC = obj.optDoubleOrNull("temp_c"),
            powerProfile = obj.optString("power_profile", ""),
            clusterEnabled = obj.optBoolean("cluster_enabled", false),
            webUrl = obj.optString("web_url", ""),
        )
    }

    private fun parseAccount(obj: JSONObject, activeEmail: String): AgyAccountQuota {
        val email = obj.optString("email", obj.optString("account", "")).trim()
        val g5 = obj.optDoubleOrNull("gemini_5h_pct") ?: obj.optDoubleOrNull("gemini_rem")
        val gw = obj.optDoubleOrNull("gemini_weekly_pct") ?: obj.optDoubleOrNull("gemini_weekly_rem")
        val c5 = obj.optDoubleOrNull("claude_5h_pct") ?: obj.optDoubleOrNull("claude_rem")
        val cw = obj.optDoubleOrNull("claude_weekly_pct") ?: obj.optDoubleOrNull("claude_weekly_rem")
        val eff = obj.optDoubleOrNull("effective_pct") ?: AgyQuotaSmartRanker.effectiveRemaining(g5, gw)
        val tier = obj.optString("plan_tier", "unknown").lowercase()
        val status = obj.optString("status", if (obj.optBoolean("quota_exhausted")) "quota_exhausted" else "ok")
        return AgyAccountQuota(
            email = email,
            planTier = tier,
            tierLabel = obj.optString("tier_label", tier.replaceFirstChar { it.uppercase() }),
            rankTier = obj.optInt("rank_tier", AgyQuotaSmartRanker.tierPriority(tier)),
            gemini5hPct = g5,
            geminiWeeklyPct = gw,
            claude5hPct = c5,
            claudeWeeklyPct = cw,
            effectivePct = eff,
            status = status,
            cooldownUntilIso = obj.optStringOrNull("cooldown_until"),
            weeklyResetIso = obj.optStringOrNull("weekly_reset"),
            availableAtIso = obj.optStringOrNull("available_at"),
            isActive = obj.optBoolean("is_active", false) || (activeEmail.isNotBlank() && email.equals(activeEmail, true)),
        )
    }

    fun parseSessions(resultObj: JSONObject, entryId: String): List<AgyChatSession> =
        parseSessionsPayload(resultObj, entryId).sessions

    fun parseSessionsPayload(resultObj: JSONObject, entryId: String): AgySessionsPayload {
        val arr = resultObj.optJSONArray("sessions") ?: JSONArray()
        val sessions = buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", obj.optString("session_id", "")).trim()
                if (id.isEmpty()) continue
                add(
                    AgyChatSession(
                        id = id,
                        title = obj.optString("title", id).ifBlank { id },
                        project = obj.optString("project", obj.optString("cwd", "")),
                        updatedAt = obj.optString("updated_at", obj.optString("timestamp", "")),
                        pinned = obj.optBoolean("pinned", false),
                        status = obj.optString("status", "idle"),
                        messageCount = obj.optInt("message_count", obj.optInt("turns", 0)),
                        entryId = entryId,
                    ),
                )
            }
        }
        val projArr = resultObj.optJSONArray("projects") ?: JSONArray()
        val projects = buildList(projArr.length()) {
            for (i in 0 until projArr.length()) {
                val item = projArr.opt(i)
                val name = when (item) {
                    is JSONObject -> item.optString("name", item.optString("path", "")).trim()
                    is String -> item.trim()
                    else -> ""
                }
                if (name.isNotEmpty()) add(name)
            }
        }.distinct()
        return AgySessionsPayload(sessions = sessions, projects = projects)
    }

    fun parseMessages(resultObj: JSONObject): List<AgyChatMessage> {
        val arr = resultObj.optJSONArray("messages") ?: resultObj.optJSONArray("history") ?: JSONArray()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val content = obj.optString("content", obj.optString("text", "")).trim()
                if (content.isEmpty()) continue
                add(
                    AgyChatMessage(
                        id = obj.optString("id", "msg_$i"),
                        role = obj.optString("role", "assistant"),
                        content = content,
                        timestamp = obj.optString("timestamp", obj.optString("created_at", "")),
                    ),
                )
            }
        }
    }

    fun parseApprovalEvent(data: JSONObject, nowMs: Long = System.currentTimeMillis()): AgyAlertEvent =
        AgyAlertEvent(
            entryId = data.optString("entry_id", ""),
            nodeName = data.optString("node_name", data.optString("node", "Agent")),
            sessionId = data.optStringOrNull("session_id"),
            kind = "approval_required",
            title = data.optString("title", "Approval required"),
            prompt = data.optString("prompt", data.optString("question", "")),
            isDestructive = data.optBoolean("is_destructive", false),
            timestampMs = nowMs,
        )

    private fun JSONObject.optDoubleOrNull(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val v = optDouble(key, Double.NaN)
        return if (v.isNaN()) null else v
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").trim().ifEmpty { null }
    }
}
