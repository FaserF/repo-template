// SPDX-License-Identifier: MIT
package de.faserf.automation

import de.faserf.ecosystem.hermes.DomainLog as FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
 * Event-driven Automation Engine with zero idle CPU polling, Pro Automation variables & control flow
 * (`If/Else`, `Wait`, `ForLoop`, `StopTask`, `PerformSubTask`), coroutine exit-cooldown
 * cancellation, and a 50-entry run history ring buffer.
 */
class AutomationEngine(
    private val scope: CoroutineScope,
    private val executor: AutomationActionExecutor,
    private val ruleStore: AutomationRuleStore? = null,
    val variables: AutomationVariableStore = AutomationVariableStore(),
    private val confirmationRequester: ((AutomationRule, () -> Unit) -> Boolean)? = null,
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

    fun deleteRule(ruleId: String) {
        pendingExitJobs.remove(ruleId)?.cancel()
        activeRules.remove(ruleId)
        setRules(_rules.value.filterNot { it.id == ruleId })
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
        variables.updateFromEvent(event)
        val executed = mutableListOf<AutomationRunRecord>()
        for (rule in _rules.value) {
            if (!rule.enabled) continue
            val matched = matchesAllTriggers(rule, event) && matchesAllConditions(rule, event)
            if (matched) {
                pendingExitJobs.remove(rule.id)?.cancel()
                val oneShot = rule.exitActions.isEmpty() && rule.triggers.any(::isOneShotTrigger)
                val shouldRun = oneShot || activeRules.add(rule.id)
                if (shouldRun) {
                    val requester = confirmationRequester
                    if (rule.confirmBeforeRun && requester != null) {
                        requester(rule) {
                            scope.launch { runActions(rule, rule.actions, phase = "confirmed", timestampMs = System.currentTimeMillis()) }
                        }
                    } else {
                        executed.add(runActions(rule, rule.actions, phase = "enter", timestampMs = event.timestampMs))
                    }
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

    suspend fun executeApprovedRule(ruleId: String): AutomationRunRecord? {
        val rule = _rules.value.firstOrNull { it.id == ruleId } ?: return null
        return runActions(rule, rule.actions, phase = "confirmed", timestampMs = System.currentTimeMillis())
    }

    fun hasPendingExitTimer(ruleId: String): Boolean = pendingExitJobs[ruleId]?.isActive == true

    private fun scheduleExit(rule: AutomationRule, timestampMs: Long) {
        if (pendingExitJobs[rule.id]?.isActive == true) return
        val cooldownSec = rule.cooldownSeconds.takeIf { it > 0 }
            ?: rule.triggers.filterIsInstance<TriggerSpec.ForegroundApp>().maxOfOrNull { it.exitCooldownSeconds }
            ?: rule.triggers.filterIsInstance<TriggerSpec.UrlDomainMatch>().maxOfOrNull { it.exitCooldownSeconds }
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
        localVars: Map<String, String> = emptyMap(),
        depth: Int = 0,
    ): AutomationRunRecord {
        val steps = mutableListOf<ActionStepResult>()
        executeBlock(rule, actions, localVars, steps, depth)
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

    /** Executes an action list with control flow; returns `false` if [ActionSpec.StopTask] fired. */
    private suspend fun executeBlock(
        rule: AutomationRule,
        actions: List<ActionSpec>,
        localVars: Map<String, String>,
        steps: MutableList<ActionStepResult>,
        depth: Int,
    ): Boolean {
        if (depth > MAX_SUBTASK_DEPTH) {
            steps.add(ActionStepResult("subtask_depth_limit", false, "Max depth $MAX_SUBTASK_DEPTH exceeded"))
            return false
        }
        for (action in actions) {
            when (action) {
                is ActionSpec.SetVariable -> {
                    val value = if (action.isMath) variables.evalMath(action.valueExpr) else variables.interpolate(action.valueExpr, localVars)
                    variables.set(action.name, value)
                    steps.add(ActionStepResult("var:${action.name}", true, value))
                }
                is ActionSpec.ClearVariable -> {
                    variables.clear(action.name)
                    steps.add(ActionStepResult("clear_var:${action.name}", true))
                }
                is ActionSpec.WaitDelay -> {
                    val ms = action.millis.coerceIn(0L, 600_000L)
                    delay(ms)
                    steps.add(ActionStepResult("wait:${ms}ms", true))
                }
                is ActionSpec.IfBranch -> {
                    val left = variables.interpolate(action.leftExpr, localVars)
                    val right = variables.interpolate(action.rightExpr, localVars)
                    val branch = if (compare(left, action.operator, right)) action.thenActions else action.elseActions
                    if (!executeBlock(rule, branch, localVars, steps, depth + 1)) return false
                }
                is ActionSpec.ForLoop -> {
                    val items = variables.interpolate(action.itemsExpr, localVars)
                        .split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .take(action.maxIterations.coerceIn(1, 100))
                    val varKey = AutomationVariableStore.normalizeName(action.itemVar)
                    for (item in items) {
                        val nextLocals = localVars + (varKey to item)
                        if (!executeBlock(rule, action.bodyActions, nextLocals, steps, depth + 1)) return false
                    }
                }
                is ActionSpec.StopTask -> {
                    steps.add(ActionStepResult("stop", true, action.reason.ifBlank { "stopped" }))
                    return false
                }
                is ActionSpec.PerformSubTask -> {
                    val sub = _rules.value.firstOrNull { it.id == action.ruleId }
                    if (sub == null) {
                        steps.add(ActionStepResult("subtask:${action.ruleId}", false, "Not found"))
                    } else {
                        val subLocals = localVars + action.passParams.map { (k, v) ->
                            AutomationVariableStore.normalizeName(k) to variables.interpolate(v, localVars)
                        }.toMap()
                        if (!executeBlock(sub, sub.actions, subLocals, steps, depth + 1)) return false
                    }
                }
                is ActionSpec.HaServiceCall -> {
                    if (action.telegramApprovalRequired) {
                        steps.add(
                            ActionStepResult(
                                actionSummary = "${action.domain}.${action.service}(${action.targetDevice})",
                                succeeded = false,
                                detail = "Telegram approval required for ${action.targetDevice}.",
                                gatedByTelegram = true,
                            ),
                        )
                    } else {
                        val res = runCatching { executor.execute(rule, action) }.getOrElse { err ->
                            FaserfLogger.w(TAG, "Action failed in rule ${rule.id}: ${err.message}", err)
                            ActionStepResult(action::class.java.simpleName, false, err.message.orEmpty())
                        }
                        steps.add(res)
                    }
                }
                else -> {
                    val res = runCatching { executor.execute(rule, action) }.getOrElse { err ->
                        FaserfLogger.w(TAG, "Action failed in rule ${rule.id}: ${err.message}", err)
                        ActionStepResult(action::class.java.simpleName, false, err.message.orEmpty())
                    }
                    steps.add(res)
                }
            }
        }
        return true
    }

    private fun compare(left: String, op: CompareOperator, right: String): Boolean = when (op) {
        CompareOperator.EQUALS -> left.equals(right, ignoreCase = true)
        CompareOperator.NOT_EQUALS -> !left.equals(right, ignoreCase = true)
        CompareOperator.CONTAINS -> left.contains(right, ignoreCase = true)
        CompareOperator.REGEX -> runCatching { Regex(right, RegexOption.IGNORE_CASE).containsMatchIn(left) }.getOrDefault(false)
        CompareOperator.GREATER_THAN -> (left.toDoubleOrNull() ?: 0.0) > (right.toDoubleOrNull() ?: 0.0)
        CompareOperator.LESS_THAN -> (left.toDoubleOrNull() ?: 0.0) < (right.toDoubleOrNull() ?: 0.0)
        CompareOperator.IS_SET -> left.isNotBlank() && !left.startsWith("%")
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
                (trigger.belowPercent == null || ev.batteryPercent < trigger.belowPercent) &&
                (trigger.abovePercent == null || ev.batteryPercent >= trigger.abovePercent)
        is TriggerSpec.BluetoothDeviceConnected ->
            ev.bluetoothDevice.contains(trigger.deviceNameOrAddress, ignoreCase = true)
        is TriggerSpec.ScreenLifecycle -> ev.screenOn == trigger.screenOn
        TriggerSpec.BootCompleted -> ev.isBoot
        is TriggerSpec.BootOrWakeIdle -> {
            val kindOk = (ev.bootOrWakeKind == "boot" && trigger.onBoot) ||
                (ev.bootOrWakeKind == "wake" && trigger.onScreenWake)
            kindOk && ev.bootOrWakeIdleSeconds != null && ev.bootOrWakeIdleSeconds >= trigger.idleSeconds
        }
        is TriggerSpec.TimeScheduleCron ->
            ev.cronFiredExpression.isNotBlank() && matchesScheduleExpression(trigger.expression, ev.cronFiredExpression)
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
        is TriggerSpec.GeofenceRegion -> ev.geofenceId == trigger.id && ev.geofenceEntered == trigger.onEnter
        is TriggerSpec.SensorGesture -> ev.sensorGesture == trigger.kind && (ev.sensorValue == null || ev.sensorValue >= trigger.threshold)
        is TriggerSpec.ActivityTransition -> ev.activityName.equals(trigger.activity, ignoreCase = true)
        is TriggerSpec.CalendarEventActive ->
            ev.calendarEventTitle.isNotBlank() && ev.calendarEventTitle.contains(trigger.titlePattern, ignoreCase = true)
        is TriggerSpec.HardwareState -> ev.hardwareState == trigger.kind && ev.hardwareActive == trigger.active
        is TriggerSpec.ClipboardChanged ->
            ev.clipboardText.isNotBlank() && (trigger.containsPattern.isBlank() || ev.clipboardText.contains(trigger.containsPattern, ignoreCase = true))
        is TriggerSpec.CustomBroadcastReceived ->
            ev.broadcastAction == trigger.action && (trigger.extraContains.isBlank() || ev.notificationText.contains(trigger.extraContains, ignoreCase = true))
        is TriggerSpec.AppLifecycle ->
            ev.appLifecycleEvent.equals(trigger.event, ignoreCase = true) &&
                (trigger.packagePattern.isBlank() || matchesGlob(ev.foregroundPackage, trigger.packagePattern))
        is TriggerSpec.QuickTileTapped -> ev.quickTileSlot == trigger.tileSlot
        is TriggerSpec.VoiceCommandTrigger ->
            ev.voiceCommand.isNotBlank() && ev.voiceCommand.contains(trigger.phrase, ignoreCase = true)
        is TriggerSpec.AlarmClockEvent ->
            ev.alarmEvent == trigger.event &&
                (trigger.packagePattern.isBlank() || ev.alarmPackage.isBlank() || matchesGlob(ev.alarmPackage, trigger.packagePattern)) &&
                (trigger.labelContains.isBlank() || ev.alarmLabel.contains(trigger.labelContains, ignoreCase = true))
        is TriggerSpec.UrlDomainMatch ->
            ev.activeUrlOrDomain.isNotBlank() && trigger.domainPatterns.any { pat ->
                pat.isNotBlank() && (matchesGlob(ev.activeUrlOrDomain, pat) || ev.activeUrlOrDomain.contains(pat.trim('*'), ignoreCase = true))
            }
        is TriggerSpec.BedtimeModeState -> ev.bedtimeModeActive == trigger.active
        is TriggerSpec.HaNumericThreshold ->
            ev.haEntityId == trigger.entityId && ev.haNumericValue != null && compareNumeric(ev.haNumericValue, trigger.operator, trigger.threshold)
        is TriggerSpec.NotificationActionButton ->
            ev.notificationActionId.isNotBlank() && ev.notificationActionId.equals(trigger.actionId, ignoreCase = true)
        is TriggerSpec.MediaPlaybackLifecycle ->
            ev.mediaLifecycle == trigger.kind &&
                (trigger.sourceFilter.isBlank() || ev.mediaSource.contains(trigger.sourceFilter, ignoreCase = true))
        is TriggerSpec.SponsorBlockTriggered ->
            ev.sponsorBlockCategory.isNotBlank() &&
                (trigger.category.isBlank() || ev.sponsorBlockCategory.equals(trigger.category, ignoreCase = true))
        TriggerSpec.SleepTimerFinished -> ev.sleepTimerFinished
        is TriggerSpec.CastSessionChanged ->
            ev.castConnected == trigger.connected &&
                (trigger.targetName.isBlank() || ev.castTargetName.contains(trigger.targetName, ignoreCase = true))
    }

    private fun compareNumeric(left: Double, op: CompareOperator, right: Double): Boolean = when (op) {
        CompareOperator.EQUALS -> left == right
        CompareOperator.NOT_EQUALS -> left != right
        CompareOperator.GREATER_THAN -> left > right
        CompareOperator.LESS_THAN -> left < right
        else -> false
    }

    private fun isOneShotTrigger(trigger: TriggerSpec): Boolean = when (trigger) {
        is TriggerSpec.AlarmClockEvent,
        is TriggerSpec.QuickTileTapped,
        is TriggerSpec.TimeScheduleCron,
        is TriggerSpec.ShortcutOrNfcTrigger,
        is TriggerSpec.VoiceCommandTrigger,
        is TriggerSpec.CustomBroadcastReceived,
        is TriggerSpec.NotificationActionButton,
        is TriggerSpec.MediaPlaybackLifecycle,
        is TriggerSpec.SponsorBlockTriggered,
        TriggerSpec.SleepTimerFinished,
        -> true
        else -> false
    }

    private fun matchesScheduleExpression(ruleExpr: String, firedExpr: String): Boolean {
        if (ruleExpr == firedExpr) return true
        val ruleTime = ruleExpr.substringBefore("|").trim()
        val firedTime = firedExpr.substringBefore("|").trim()
        if (ruleTime != firedTime) return false
        val ruleDays = ruleExpr.substringAfter("|", "").trim()
        val firedDay = firedExpr.substringAfter("|", "").trim()
        if (ruleDays.isEmpty() || firedDay.isEmpty()) return true
        return ruleDays.split(",").any { it.trim().equals(firedDay, ignoreCase = true) }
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
                is ConditionSpec.DaysOfWeek -> cond.days.isEmpty() || ev.dayOfWeek.isBlank() || cond.days.any { it.equals(ev.dayOfWeek.trim().take(3), ignoreCase = true) }
            }
        }

    companion object {
        private const val TAG = "AutomationEngine"
        const val MAX_HISTORY = 50
        private const val MAX_SUBTASK_DEPTH = 8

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

/** Schema-versioned full JSON persistence store for [AutomationRule] definitions. */
class AutomationRuleStore(private val store: AutomationKeyValueStore) {
    fun save(rules: List<AutomationRule>) {
        store.putString(KEY_RULES, AutomationRuleCodec.encodeRules(rules))
    }

    fun load(): List<AutomationRule> = runCatching {
        AutomationRuleCodec.decodeRules(store.getString(KEY_RULES, ""))
    }.getOrElse { err ->
        FaserfLogger.w("AutomationRuleStore", "Failed to decode rules: ${err.message}", err)
        emptyList()
    }

    companion object {
        private const val KEY_RULES = "automation_rules_v1"
    }
}
