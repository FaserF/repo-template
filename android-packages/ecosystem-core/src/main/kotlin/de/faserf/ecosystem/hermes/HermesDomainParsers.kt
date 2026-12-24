// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

import org.json.JSONArray
import org.json.JSONObject

/** Pure `org.json` parsers supporting both canonical `/api/v1` and Jarvis backend shapes. */
object HermesDomainParsers {
    internal fun JSONObject.str(vararg keys: String, default: String = ""): String =
        keys.firstNotNullOfOrNull { k -> opt(k)?.toString()?.takeIf { it.isNotBlank() && it != "null" } } ?: default

    internal fun JSONObject.arrayOf(vararg keys: String): JSONArray =
        keys.firstNotNullOfOrNull { k -> optJSONArray(k) } ?: JSONArray()

    internal fun JSONArray.objects(): List<JSONObject> =
        (0 until length()).mapNotNull { optJSONObject(it) }

    fun parseCapabilities(json: JSONObject): HermesCapabilities {
        val enabled = mutableSetOf<String>()
        json.optJSONArray("enabled_list")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).trim().lowercase().takeIf(String::isNotEmpty)?.let(enabled::add)
        }
        json.optJSONObject("capabilities")?.let { map ->
            val keys = map.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (map.optBoolean(key, false)) enabled.add(key.trim().lowercase())
            }
        }
        return HermesCapabilities(enabled = enabled, mcphubConnected = json.optBoolean("mcphub_connected", false))
    }

    fun parseThreads(json: JSONObject): List<HermesChatThread> =
        json.arrayOf("threads", "items").objects().map { o ->
            HermesChatThread(
                id = o.str("id", "thread_id"),
                title = o.str("title", "name", default = "Thread"),
                specialist = o.str("specialist", "persona", default = "hermes"),
                unreadCount = o.optInt("unread_count", o.optInt("unread", 0)),
                lastMessage = o.str("last_message", "preview"),
                updatedAtMs = o.optLong("updated_at_ms", 0L),
                badge = o.str("badge"),
                pinnedCard = o.str("pinned_card", "pinnedCard").ifBlank { null },
                roleLevel = o.optInt("role_level", o.optInt("roleLevel", 10)),
            )
        }

    fun parseChatActions(arr: JSONArray?): List<HermesChatAction> =
        arr?.objects()?.map { a ->
            HermesChatAction(
                actionId = a.str("action_id", "id"),
                label = a.str("label", "text", default = "Aktion"),
                destructive = a.optBoolean("destructive", false),
                copyText = a.str("copy_text", "copyText").ifBlank { null },
                confirmToken = a.str("confirm_token", "confirmToken").ifBlank { null },
                resolvedBy = a.str("resolved_by", "resolvedBy").ifBlank { null },
                resolvedStatus = a.str("resolved_status", "resolvedStatus").ifBlank { null },
            )
        } ?: emptyList()

    fun parseMessages(json: JSONObject, threadId: String = "main"): List<HermesChatMessage> =
        json.arrayOf("messages", "items").objects().map { o ->
            HermesChatMessage(
                id = o.str("id", "message_id", default = "${o.hashCode()}"),
                threadId = o.str("thread_id", default = threadId),
                role = o.str("role", "sender", default = "assistant"),
                content = o.str("content", "message", "text"),
                createdAtMs = o.optLong("created_at_ms", 0L),
                queuedOffline = o.optBoolean("queued_offline", false),
                expandableDetails = o.str("expandable_details", "expandableDetails").ifBlank { null },
                actions = parseChatActions(o.optJSONArray("actions")),
                resolvedBy = o.str("resolved_by", "resolvedBy").ifBlank { null },
                occurrenceCount = o.optInt("occurrence_count", o.optInt("occurrenceCount", 1)),
            )
        }

    fun parseFleetStatus(json: JSONObject): HermesFleetStatus {
        val services = json.arrayOf("services", "stacks", "components").objects().map { o ->
            FleetServiceHealth(
                id = o.str("id", "name"),
                name = o.str("name", "title", default = "Service"),
                group = o.str("group", "category", default = "core"),
                status = o.str("status", "state", default = "unknown").lowercase(),
                latencyMs = if (o.has("latency_ms")) o.optInt("latency_ms") else null,
                detail = o.str("detail", "summary"),
            )
        }
        val crons = json.arrayOf("crons", "schedules").objects().map { o ->
            FleetCronJob(
                id = o.str("id", "name"),
                name = o.str("name", "title", default = "Schedule"),
                schedule = o.str("schedule", "cron", default = "—"),
                lastStatus = o.str("last_status", "status", default = "ok"),
                nextRun = o.str("next_run"),
            )
        }
        return HermesFleetStatus(
            services = services,
            crons = crons,
            containersRunning = json.optInt("containers_running", services.count { it.status == "healthy" || it.status == "running" }),
            containersTotal = json.optInt("containers_total", services.size),
        )
    }

    fun parseAgyOverview(json: JSONObject): AgyOverview {
        val nodes = mutableListOf<AgyNodeQuota>()
        val nodesObj = json.optJSONObject("nodes")
        if (nodesObj != null) {
            val keys = nodesObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                nodesObj.optJSONObject(key)?.let { nodes.add(parseAgyNode(key, it)) }
            }
        } else {
            json.arrayOf("nodes").objects().forEach { o ->
                nodes.add(parseAgyNode(o.str("node", "id", default = "default"), o))
            }
        }
        val tasks = json.arrayOf("tasks", "active_tasks").objects().map { o ->
            AgyTaskItem(o.str("id", "task_id"), o.str("node", default = nodes.firstOrNull()?.node.orEmpty()), o.str("title", "prompt", default = "Task"), o.str("status", default = "running"), o.str("summary"))
        }
        return AgyOverview(nodes = nodes, tasks = tasks, cliVersion = json.str("cli_version", "version"))
    }

    private fun parseAgyNode(name: String, o: JSONObject): AgyNodeQuota = AgyNodeQuota(
        node = name,
        activeAccount = o.str("active_account", "account"),
        running = o.optBoolean("running", false),
        agentsRunning = o.optInt("agents_running", 0),
        geminiWeeklyRem = o.optInt("gemini_weekly_rem", o.optInt("gemini_rem", 0)),
        geminiWeeklyReset = o.str("gemini_weekly_reset", "gemini_reset"),
        gemini5hRem = o.optInt("gemini_5h_rem", 0),
        gemini5hReset = o.str("gemini_5h_reset"),
        claudeWeeklyRem = o.optInt("claude_weekly_rem", o.optInt("claude_rem", 0)),
        claude5hRem = o.optInt("claude_5h_rem", 0),
        tosStatus = o.str("tos_status", default = "ok"),
    )

    fun parseRoutines(json: JSONObject): Pair<List<HermesRoutine>, List<HermesTimerItem>> =
        HermesDomainExtraParsers.parseRoutines(json)

    fun parseNews(json: JSONObject): NewsBundle = HermesDomainExtraParsers.parseNews(json)
    fun parseCodingFleet(json: JSONObject): CodingFleetSnapshot = HermesDomainExtraParsers.parseCodingFleet(json)
    fun parseAgora(json: JSONObject): AgoraSnapshot = HermesDomainExtraParsers.parseAgora(json)
    fun parseMemory(json: JSONObject): MemorySnapshot = HermesDomainExtraParsers.parseMemory(json)
    fun parseFinance(json: JSONObject): FinanceSummary = HermesDomainExtraParsers.parseFinance(json)
    fun parseGames(json: JSONObject): List<GameDiscoverItem> = HermesDomainExtraParsers.parseGames(json)
    fun parseShopDrafts(json: JSONObject): List<ShopDraftItem> = HermesDomainExtraParsers.parseShopDrafts(json)
    fun parsePwaApps(json: JSONObject): List<PwaAppEntry> = HermesDomainExtraParsers.parsePwaApps(json)
}
