// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

import org.json.JSONArray
import org.json.JSONObject

data class AutomationFlow(
    val id: String,
    val name: String,
    val trigger: String = "manual",
    val enabled: Boolean = true,
    val nodeCount: Int = 0,
    val lastRun: String = "",
)

data class AutomationRunItem(
    val id: String,
    val flowId: String,
    val name: String,
    val status: String = "ok",
    val timestamp: String = "",
    val detail: String = "",
)

data class HermesCronJobItem(
    val id: String,
    val name: String,
    val schedule: String,
    val paused: Boolean = false,
    val lastStatus: String = "ok",
    val nextRun: String = "",
)

data class HaAutomationEntity(
    val entityId: String,
    val name: String,
    val domain: String,
    val enabled: Boolean = true,
    val lastTriggered: String = "",
    val activeOverride: String = "",
)

data class WindowsAutomationRule(
    val id: String,
    val name: String,
    val trigger: String = "",
    val enabled: Boolean = true,
    val lastStatus: String = "idle",
)

data class WindowsPermissionStatus(
    val id: String,
    val label: String,
    val granted: Boolean,
    val detail: String = "",
)

data class WindowsAutomationsSnapshot(
    val rules: List<WindowsAutomationRule> = emptyList(),
    val permissions: List<WindowsPermissionStatus> = emptyList(),
    val telegramApprovalRequired: Boolean = true,
    val hostOnline: Boolean = false,
)

/** Pure `org.json` parsers for Hub Flows, Cron Watchdogs, HA Automations, and Windows/OmniDesk. */
object HermesAutomationParsers {
    private fun JSONObject.str(vararg keys: String, default: String = ""): String =
        keys.firstNotNullOfOrNull { k -> opt(k)?.toString()?.takeIf { it.isNotBlank() && it != "null" } } ?: default

    private fun JSONObject.arr(vararg keys: String): JSONArray =
        keys.firstNotNullOfOrNull { k -> optJSONArray(k) } ?: JSONArray()

    private fun JSONArray.objs(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    fun parseFlows(json: JSONObject): List<AutomationFlow> =
        json.arr("flows", "items").objs().map { o ->
            AutomationFlow(
                id = o.str("id", "flow_id"),
                name = o.str("name", "title", default = "Flow"),
                trigger = o.str("trigger", "schedule", default = "manual"),
                enabled = o.optBoolean("enabled", true),
                nodeCount = o.optInt("node_count", o.optJSONArray("nodes")?.length() ?: o.optJSONArray("steps")?.length() ?: 0),
                lastRun = o.str("last_run"),
            )
        }

    fun parseRuns(json: JSONObject): List<AutomationRunItem> =
        json.arr("runs", "items").objs().map { o ->
            AutomationRunItem(
                id = o.str("id", "run_id"),
                flowId = o.str("flow_id", "id"),
                name = o.str("name", "flow_name", default = "Run"),
                status = o.str("status", default = "ok").lowercase(),
                timestamp = o.str("timestamp", "started_at"),
                detail = o.str("detail", "error"),
            )
        }

    fun parseCronJobs(json: JSONObject): List<HermesCronJobItem> =
        json.arr("jobs", "crons", "items").objs().map { o ->
            HermesCronJobItem(
                id = o.str("id", "job_id"),
                name = o.str("name", "title", default = "Job"),
                schedule = o.str("schedule", "cron", default = "manual"),
                paused = o.optBoolean("paused", !o.optBoolean("enabled", true)),
                lastStatus = o.str("last_status", "status", default = "ok").lowercase(),
                nextRun = o.str("next_run"),
            )
        }

    fun parseHaAutomations(json: JSONObject): List<HaAutomationEntity> =
        json.arr("automations", "entities", "items").objs().map { o ->
            val entityId = o.str("entity_id", "id")
            val inferredDomain = entityId.substringBefore('.', "automation").lowercase()
            HaAutomationEntity(
                entityId = entityId,
                name = o.str("name", "friendly_name", default = entityId),
                domain = o.str("domain", default = inferredDomain).lowercase(),
                enabled = o.optBoolean("enabled", o.str("state") != "off"),
                lastTriggered = o.str("last_triggered"),
                activeOverride = o.str("active_override"),
            )
        }

    fun parseWindowsAutomations(json: JSONObject): WindowsAutomationsSnapshot {
        val rules = json.arr("rules", "items").objs().map { o ->
            WindowsAutomationRule(
                id = o.str("id", "rule_id"),
                name = o.str("name", "title", default = "Rule"),
                trigger = o.str("trigger", "type"),
                enabled = o.optBoolean("enabled", true),
                lastStatus = o.str("last_status", "status", default = "idle").lowercase(),
            )
        }
        val perms = json.arr("permissions").objs().map { o ->
            WindowsPermissionStatus(
                id = o.str("id", "key"),
                label = o.str("label", "name", default = "Permission"),
                granted = o.optBoolean("granted", false),
                detail = o.str("detail", "note"),
            )
        }
        return WindowsAutomationsSnapshot(
            rules = rules,
            permissions = perms,
            telegramApprovalRequired = json.optBoolean("telegram_approval_required", true),
            hostOnline = json.optBoolean("host_online", json.optBoolean("online", false)),
        )
    }
}
