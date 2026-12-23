// SPDX-License-Identifier: MIT
package de.faserf.automation

import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Minimal key-value store abstraction for pure-JVM unit testing. */
interface AutomationKeyValueStore {
    fun getString(key: String, defaultValue: String = ""): String
    fun putString(key: String, value: String)
}

class InMemoryAutomationStore : AutomationKeyValueStore {
    private val data = linkedMapOf<String, String>()
    override fun getString(key: String, defaultValue: String): String = data[key] ?: defaultValue
    override fun putString(key: String, value: String) { data[key] = value }
}

/**
 * Event-driven Automation Engine with zero idle CPU polling, coroutine exit-cooldown
 * cancellation (re-entering a target app cancels pending disconnect timers), and a
 * 50-entry run history ring buffer.
 */
class AutomationEngine(
    private val scope: CoroutineScope,
    private val executor: AutomationActionExecutor,
    private val ruleStore: AutomationRuleStore? = null,
) {
    private val _rules = MutableStateFlow<List<AutomationRule>>(ruleStore?.load() ?: emptyList())
    val rules: StateFlow<List<AutomationRule>> = _rules.asStateFlow()

    private val _history = MutableStateFlow<List<AutomationRunRecord>>(emptyList())
    val history: StateFlow<List<AutomationRunRecord>> = _history.asStateFlow()

    private val activeRules = mutableSetOf<String>()
    private val pendingExitJobs = mutableMapOf<String, Job>()

    fun setRules(next: List<AutomationRule>) {
        _rules.value = next
        ruleStore?.save(next)
    }

    fun upsertRule(rule: AutomationRule) {
        val current = _rules.value.toMutableList()
        val idx = current.indexOfFirst { it.id == rule.id }
        if (idx >= 0) current[idx] = rule else current.add(rule)
        setRules(current)
    }

    fun setRuleEnabled(ruleId: String, enabled: Boolean) {
        val updated = _rules.value.map { if (it.id == ruleId) it.copy(enabled = enabled) else it }
        if (!enabled) {
            pendingExitJobs.remove(ruleId)?.cancel()
            activeRules.remove(ruleId)
        }
        setRules(updated)
    }

    suspend fun evaluate(event: AutomationEvent): List<AutomationRunRecord> {
        val executed = mutableListOf<AutomationRunRecord>()
        for (rule in _rules.value) {
            if (!rule.enabled) continue
            val matched = matchesAllTriggers(rule, event) && matchesAllConditions(rule, event)
            if (matched) {
                val cancelledJob = pendingExitJobs.remove(rule.id)
                if (cancelledJob != null) {
                    cancelledJob.cancel()
                    FaserfLogger.d(TAG, "Cancelled pending exit timer for rule ${rule.id}")
                }
                if (activeRules.add(rule.id)) {
                    executed.add(runActions(rule, rule.actions, phase = "enter", timestampMs = event.timestampMs))
                }
            } else if (activeRules.contains(rule.id) && rule.exitActions.isNotEmpty()) {
                scheduleExit(rule, event.timestampMs)
            } else if (activeRules.contains(rule.id)) {
                activeRules.remove(rule.id)
            }
        }
        return executed
    }

    suspend fun testRun(ruleId: String): AutomationRunRecord? {
        val rule = _rules.value.firstOrNull { it.id == ruleId } ?: return null
        return runActions(rule, rule.actions, phase = "test", timestampMs = System.currentTimeMillis())
    }

    fun hasPendingExitTimer(ruleId: String): Boolean = pendingExitJobs[ruleId]?.isActive == true

    private fun scheduleExit(rule: AutomationRule, timestampMs: Long) {
        if (pendingExitJobs[rule.id]?.isActive == true) return
        val cooldownSec = rule.cooldownSeconds.takeIf { it > 0 }
            ?: rule.triggers.filterIsInstance<TriggerSpec.ForegroundApp>().maxOfOrNull { it.exitCooldownSeconds }
            ?: 0
        if (cooldownSec <= 0) {
            activeRules.remove(rule.id)
            scope.launch { runActions(rule, rule.exitActions, phase = "exit", timestampMs = timestampMs) }
            return
        }
        pendingExitJobs[rule.id] = scope.launch {
            delay(cooldownSec * 1_000L)
            pendingExitJobs.remove(rule.id)
            if (activeRules.remove(rule.id)) {
                runActions(rule, rule.exitActions, phase = "exit", timestampMs = System.currentTimeMillis())
            }
        }
    }

    private suspend fun runActions(
        rule: AutomationRule,
        actions: List<ActionSpec>,
        phase: String,
        timestampMs: Long,
    ): AutomationRunRecord {
        val steps = actions.map { action ->
            if (action is ActionSpec.HaServiceCall && action.telegramApprovalRequired) {
                ActionStepResult(
                    actionSummary = "${action.domain}.${action.service}(${action.targetDevice})",
                    succeeded = false,
                    detail = "Telegram approval required for ${action.targetDevice}.",
                    gatedByTelegram = true,
                )
            } else {
                runCatching { executor.execute(rule, action) }.getOrElse { err ->
                    FaserfLogger.w(TAG, "Action failed in rule ${rule.id}: ${err.message}", err)
                    ActionStepResult(action::class.java.simpleName, false, err.message.orEmpty())
                }
            }
        }
        val record = AutomationRunRecord(
            id = "${rule.id}_${phase}_$timestampMs",
            ruleId = rule.id,
            ruleName = rule.name,
            phase = phase,
            timestampMs = timestampMs,
            steps = steps,
        )
        _history.value = (_history.value + record).takeLast(MAX_HISTORY)
        return record
    }

    private fun matchesAllTriggers(rule: AutomationRule, ev: AutomationEvent): Boolean =
        rule.triggers.isNotEmpty() && rule.triggers.all { trigger -> matchesTrigger(trigger, ev) }

    private fun matchesTrigger(trigger: TriggerSpec, ev: AutomationEvent): Boolean = when (trigger) {
        is TriggerSpec.WifiSsidState -> {
            val hit = matchesGlob(ev.wifiSsid, trigger.ssidPattern)
            if (trigger.inverted) !hit else hit
        }
        is TriggerSpec.NetworkTransport -> ev.networkTransport.equals(trigger.transport, ignoreCase = true) == trigger.connected
        is TriggerSpec.ForegroundApp -> trigger.packages.any { it.equals(ev.foregroundPackage, ignoreCase = true) }
        is TriggerSpec.MediaAdKeyword -> ev.mediaTitleOrText.isNotBlank() &&
            trigger.keywords.any { kw -> ev.mediaTitleOrText.contains(kw, ignoreCase = true) }
        is TriggerSpec.NotificationMatch ->
            (trigger.packageName.isBlank() || ev.notificationPackage.equals(trigger.packageName, true)) &&
                ev.notificationText.contains(trigger.titleOrTextContains, ignoreCase = true)
        is TriggerSpec.BatteryChargingState ->
            (trigger.charging == null || ev.isCharging == trigger.charging) &&
                (trigger.belowPercent == null || ev.batteryPercent < trigger.belowPercent)
        is TriggerSpec.BluetoothDeviceConnected ->
            ev.bluetoothDevice.contains(trigger.deviceNameOrAddress, ignoreCase = true)
        is TriggerSpec.ScreenLifecycle -> ev.screenOn == trigger.screenOn
        TriggerSpec.BootCompleted -> ev.isBoot
        is TriggerSpec.TimeScheduleCron -> false
        is TriggerSpec.ShortcutOrNfcTrigger -> ev.shortcutOrNfcId == trigger.triggerId
        is TriggerSpec.HaEntityStateTrigger ->
            ev.haEntityId == trigger.entityId && ev.haEntityState.equals(trigger.equalsState, ignoreCase = true)
        is TriggerSpec.TelephonyCallSmsTrigger ->
            (trigger.incomingCall && ev.incomingCall) ||
                (trigger.smsContains.isNotBlank() && ev.smsText.contains(trigger.smsContains, ignoreCase = true))
        is TriggerSpec.TailscaleVpnState -> ev.tailscaleConnected == trigger.connected
        is TriggerSpec.DbfDepartureAlert ->
            (trigger.stationName.isBlank() || ev.dbfStationName.contains(trigger.stationName, ignoreCase = true)) &&
                ev.dbfDelayMinutes >= trigger.minDelayMinutes
    }

    private fun matchesAllConditions(rule: AutomationRule, ev: AutomationEvent): Boolean =
        rule.conditions.all { cond ->
            when (cond) {
                is ConditionSpec.TimeWindow -> isHourInWindow(ev.hourOfDay, cond.startHour, cond.endHour)
                is ConditionSpec.AtHomeWifi -> ev.isAtHomeWifi == cond.expectedAtHome
                is ConditionSpec.BatteryThreshold -> ev.batteryPercent in cond.minPercent..cond.maxPercent
                is ConditionSpec.ExcludeSensitiveForeground ->
                    cond.blockedPackages.none { it.equals(ev.foregroundPackage, ignoreCase = true) }
                is ConditionSpec.ManualOverrideRespect -> !cond.respectUserToggle || !ev.manualOverrideActive
            }
        }

    companion object {
        private const val TAG = "AutomationEngine"
        const val MAX_HISTORY = 50

        fun matchesGlob(value: String, patternSpec: String): Boolean {
            if (patternSpec.isBlank()) return false
            return patternSpec.split("/").map { it.trim() }.filter { it.isNotEmpty() }.any { pat ->
                val regex = pat.replace(".", "\\.").replace("*", ".*").replace("?", ".")
                Regex("^$regex$", RegexOption.IGNORE_CASE).matches(value.trim())
            }
        }

        fun isHourInWindow(hour: Int, startHour: Int, endHour: Int): Boolean =
            if (startHour <= endHour) hour in startHour..endHour else hour >= startHour || hour <= endHour
    }
}

/** Lightweight JSON persistence store for rule metadata & enabled flags. */
class AutomationRuleStore(private val store: AutomationKeyValueStore) {
    fun save(rules: List<AutomationRule>) {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("name", r.name)
                    .put("description", r.description)
                    .put("domain", r.domain.name)
                    .put("enabled", r.enabled)
                    .put("is_preset", r.isPreset)
                    .put("cooldown_s", r.cooldownSeconds),
            )
        }
        store.putString(KEY_RULES, arr.toString())
    }

    fun load(): List<AutomationRule> {
        val raw = store.getString(KEY_RULES, "")
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").trim()
                if (id.isEmpty()) return@mapNotNull null
                AutomationRule(
                    id = id,
                    name = o.optString("name", id),
                    description = o.optString("description"),
                    domain = runCatching { AutomationDomain.valueOf(o.optString("domain")) }
                        .getOrDefault(AutomationDomain.DEVICE),
                    enabled = o.optBoolean("enabled", false),
                    isPreset = o.optBoolean("is_preset", false),
                    cooldownSeconds = o.optInt("cooldown_s", 0),
                )
            }
        }.onFailure { err ->
            FaserfLogger.w("AutomationRuleStore", "Failed loading rules: ${err.message}", err)
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val KEY_RULES = "faserf_automation_rules_v1"
    }
}
