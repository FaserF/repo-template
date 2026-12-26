// SPDX-License-Identifier: MIT
package de.faserf.agy.client

import de.faserf.network.FaserfHttpPool

import de.faserf.agy.model.AgyAccountQuota
import de.faserf.agy.model.AgyExecutionMode
import de.faserf.agy.model.AgyModesConfig
import de.faserf.agy.model.AgyNodeInstance
import de.faserf.agy.model.AgyPaseoWorker
import de.faserf.agy.model.AgyRelayFallback
import de.faserf.agy.model.AgySnapshot
import de.faserf.agy.quota.AgyQuotaSmartRanker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Hybrid Hermes Hub bridge client supplying:
 * - Fallback AGY fleet quota snapshot & node controls (`/api/agy/quotas`, `/api/agy/switch`, `/api/agy/nodes`)
 * - Paseo / Code Agent worker discovery, dispatch & stop (`/api/paseo/agents`, `/api/hmas/dispatch`)
 */
class AgyHubBridgeClient(
    private val httpClient: OkHttpClient = defaultClient(),
) {
    suspend fun fetchAgyQuotas(
        hubUrl: String,
        token: String,
    ): Result<AgySnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBase(hubUrl)
            val req = requestBuilder("$base/api/agy/quotas", token).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub /api/agy/quotas returned HTTP ${resp.code}")
                parseHubQuotasToSnapshot(resp.body?.string().orEmpty())
            }
        }
    }

    suspend fun nodeAction(
        hubUrl: String,
        token: String,
        node: String,
        action: String,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBase(hubUrl)
            val cleanNode = node.trim().lowercase()
            val cleanAction = action.trim().lowercase()
            val req = requestBuilder("$base/api/agy/nodes/$cleanNode/$cleanAction", token)
                .post("{}".toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub /api/agy/nodes/$cleanNode/$cleanAction returned HTTP ${resp.code}")
                true
            }
        }
    }

    suspend fun switchAccount(
        hubUrl: String,
        token: String,
        email: String,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBase(hubUrl)
            val body = JSONObject().put("account", email.trim()).put("email", email.trim())
            val req = requestBuilder("$base/api/agy/switch", token)
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub /api/agy/switch returned HTTP ${resp.code}")
                true
            }
        }
    }

    suspend fun fetchPaseoAgents(
        hubUrl: String,
        token: String,
    ): Result<List<AgyPaseoWorker>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBase(hubUrl)
            val req = requestBuilder("$base/api/paseo/agents", token).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub /api/paseo/agents returned HTTP ${resp.code}")
                parsePaseoWorkers(resp.body?.string().orEmpty())
            }
        }
    }

    suspend fun dispatchPaseoTask(
        hubUrl: String,
        token: String,
        prompt: String,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBase(hubUrl)
            val body = JSONObject().put("prompt", prompt.trim())
            val req = requestBuilder("$base/api/hmas/dispatch", token)
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub /api/hmas/dispatch returned HTTP ${resp.code}")
                true
            }
        }
    }

    suspend fun stopPaseoAgent(
        hubUrl: String,
        token: String,
        agentId: String,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBase(hubUrl)
            val req = requestBuilder("$base/api/paseo/agents/${agentId.trim()}/stop", token)
                .post("{}".toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub /api/paseo/agents/$agentId/stop returned HTTP ${resp.code}")
                true
            }
        }
    }

    suspend fun fetchModes(
        hubUrl: String,
        token: String,
    ): Result<AgyModesConfig> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBase(hubUrl)
            val req = requestBuilder("$base/api/agy/modes", token).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub /api/agy/modes returned HTTP ${resp.code}")
                parseModesConfig(resp.body?.string().orEmpty())
            }
        }
    }

    suspend fun saveModes(
        hubUrl: String,
        token: String,
        defaultMode: String,
        relayFallback: String,
    ): Result<AgyModesConfig> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizeBase(hubUrl)
            val normMode = AgyExecutionMode.fromId(defaultMode)
            val normRelay = AgyRelayFallback.fromId(relayFallback)
            val body = JSONObject()
                .put("default_mode", normMode.id)
                .put("relay_fallback", normRelay.id)
            val req = requestBuilder("$base/api/agy/modes", token)
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub POST /api/agy/modes returned HTTP ${resp.code}")
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) {
                    AgyModesConfig(defaultMode = normMode, relayFallback = normRelay)
                } else {
                    parseModesConfig(raw, fallbackMode = normMode, fallbackRelay = normRelay)
                }
            }
        }
    }

    private fun normalizeBase(url: String): String = url.trim().trimEnd('/').also {
        require(it.isNotBlank()) { "Hermes Hub URL is blank" }
    }

    private fun requestBuilder(url: String, token: String): Request.Builder =
        Request.Builder().url(url).apply {
            if (token.isNotBlank()) header("Authorization", "Bearer $token")
        }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        private fun defaultClient(): OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 8_000L, readTimeoutMs = 15_000L)

        fun parseHubQuotasToSnapshot(rawJson: String, nowMs: Long = System.currentTimeMillis()): AgySnapshot {
            if (rawJson.isBlank()) return AgySnapshot(fetchedAtMs = nowMs)
            val root = JSONObject(rawJson)
            val activeGlobal = root.optString("active_account", "").trim()
            val instances = ArrayList<AgyNodeInstance>()

            val nodesObj = root.optJSONObject("nodes")
            if (nodesObj != null) {
                val keys = nodesObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val obj = nodesObj.optJSONObject(key) ?: continue
                    instances.add(parseHubNode(key, obj, activeGlobal))
                }
            } else {
                val arr = root.optJSONArray("instances") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val key = obj.optString("node", obj.optString("entry_id", "node-$i"))
                    instances.add(parseHubNode(key, obj, activeGlobal))
                }
            }

            val accounts = ArrayList<AgyAccountQuota>()
            val accArr = root.optJSONArray("accounts") ?: JSONArray()
            for (i in 0 until accArr.length()) {
                val obj = accArr.optJSONObject(i) ?: continue
                val email = obj.optString("email", obj.optString("account", "")).trim()
                if (email.isBlank()) continue
                val tier = obj.optString("plan_tier", "unknown").lowercase()
                val g5 = optDoubleOrNull(obj, "gemini_5h_pct") ?: optDoubleOrNull(obj, "gemini_rem")
                val gw = optDoubleOrNull(obj, "gemini_weekly_pct") ?: optDoubleOrNull(obj, "gemini_weekly_rem")
                val eff = optDoubleOrNull(obj, "effective_pct") ?: AgyQuotaSmartRanker.effectiveRemaining(g5, gw)
                accounts.add(
                    AgyAccountQuota(
                        email = email,
                        planTier = tier,
                        tierLabel = obj.optString("tier_label", tier.replaceFirstChar { it.uppercase() }),
                        rankTier = obj.optInt("rank_tier", AgyQuotaSmartRanker.tierPriority(tier)),
                        gemini5hPct = g5,
                        geminiWeeklyPct = gw,
                        claude5hPct = optDoubleOrNull(obj, "claude_5h_pct"),
                        claudeWeeklyPct = optDoubleOrNull(obj, "claude_weekly_pct"),
                        effectivePct = eff,
                        status = obj.optString("status", "ok"),
                        isActive = obj.optBoolean("is_active", false) || (activeGlobal.isNotBlank() && email.equals(activeGlobal, ignoreCase = true)),
                    ),
                )
            }

            return AgySnapshot(
                instances = instances,
                accounts = AgyQuotaSmartRanker.rank(accounts),
                runningCount = instances.count { it.running },
                attentionCount = instances.count { it.needsAttention },
                fetchedAtMs = nowMs,
            )
        }

        fun parsePaseoWorkers(rawJson: String): List<AgyPaseoWorker> {
            if (rawJson.isBlank()) return emptyList()
            val trimmed = rawJson.trim()
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                root.optJSONArray("agents") ?: root.optJSONArray("workers") ?: JSONArray()
            }
            val out = ArrayList<AgyPaseoWorker>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", obj.optString("agent_id", "")).trim()
                if (id.isBlank()) continue
                out.add(
                    AgyPaseoWorker(
                        id = id,
                        title = obj.optString("title", obj.optString("task", id)).trim().ifBlank { id },
                        status = obj.optString("status", "running").trim().ifBlank { "running" },
                        node = obj.optString("node", "").trim(),
                        repo = obj.optString("repo", obj.optString("project", "")).trim(),
                    ),
                )
            }
            return out
        }

        fun parseModesConfig(
            rawJson: String,
            fallbackMode: AgyExecutionMode = AgyExecutionMode.STANDARD,
            fallbackRelay: AgyRelayFallback = AgyRelayFallback.OFF,
        ): AgyModesConfig {
            if (rawJson.isBlank()) return AgyModesConfig(defaultMode = fallbackMode, relayFallback = fallbackRelay)
            val root = JSONObject(rawJson)
            val rawMode = when {
                root.has("default_mode") && !root.isNull("default_mode") -> root.optString("default_mode")
                root.has("defaultMode") && !root.isNull("defaultMode") -> root.optString("defaultMode")
                root.has("mode") && !root.isNull("mode") -> root.optString("mode")
                else -> fallbackMode.id
            }
            val rawRelay = when {
                root.has("relay_fallback") && !root.isNull("relay_fallback") -> root.optString("relay_fallback")
                root.has("relayFallback") && !root.isNull("relayFallback") -> root.optString("relayFallback")
                root.has("relay_mode") && !root.isNull("relay_mode") -> root.optString("relay_mode")
                else -> fallbackRelay.id
            }
            val reviewArr = root.optJSONArray("swarm_review_modes") ?: root.optJSONArray("swarmReviewModes")
            val reviewModes = ArrayList<String>(reviewArr?.length() ?: 0)
            if (reviewArr != null) {
                for (i in 0 until reviewArr.length()) {
                    val item = reviewArr.optString(i).trim()
                    if (item.isNotEmpty()) reviewModes.add(item)
                }
            }
            return AgyModesConfig(
                defaultMode = AgyExecutionMode.fromId(rawMode),
                relayFallback = AgyRelayFallback.fromId(rawRelay),
                swarmReviewModes = reviewModes,
            )
        }

        private fun parseHubNode(key: String, obj: JSONObject, activeGlobal: String): AgyNodeInstance {
            val online = obj.optBoolean("online", obj.optString("state") != "offline")
            val runningCount = obj.optInt("agents_running", if (obj.optBoolean("running")) 1 else 0)
            val state = obj.optString("state", if (runningCount > 0) "running" else if (online) "idle" else "offline")
            return AgyNodeInstance(
                entryId = obj.optString("entry_id", key),
                name = obj.optString("name", key.replaceFirstChar { it.uppercase() }),
                node = obj.optString("node", key),
                remoteName = obj.optString("remote_name", obj.optString("name", key.replaceFirstChar { it.uppercase() })),
                runtime = obj.optString("runtime", "antigravity-headless-$key"),
                online = online,
                running = runningCount > 0 || state == "running",
                state = state,
                activeAccount = obj.optString("active_account", activeGlobal),
                gemini5hPct = optDoubleOrNull(obj, "gemini_5h_remaining_pct") ?: optDoubleOrNull(obj, "gemini_5h_pct"),
                geminiWeeklyPct = optDoubleOrNull(obj, "gemini_weekly_remaining_pct") ?: optDoubleOrNull(obj, "gemini_weekly_pct"),
                version = obj.optString("version", ""),
                cliVersion = obj.optString("cli_version", ""),
                tosHealthy = obj.optBoolean("tos_healthy", true),
                quotaExhausted = obj.optBoolean("quota_exhausted", false),
            )
        }

        private fun optDoubleOrNull(obj: JSONObject, key: String): Double? =
            if (obj.has(key) && !obj.isNull(key)) obj.optDouble(key).takeIf { it.isFinite() } else null
    }
}
