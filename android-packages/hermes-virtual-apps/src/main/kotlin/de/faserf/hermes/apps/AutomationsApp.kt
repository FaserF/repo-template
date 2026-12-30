// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.faserf.automation.ActionStepResult
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationRunRecord
import de.faserf.automation.PermissionsHealthInspector
import de.faserf.automation.PermissionsHealthSnapshot
import de.faserf.automation.SmartAutomationPresets
import de.faserf.automation.AutomationXmlCodec
import de.faserf.designsystem.dpad.explicitTabDownEntry
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.AutomationFlow
import de.faserf.ecosystem.hermes.HaAutomationEntity
import de.faserf.ecosystem.hermes.HermesCronJobItem
import de.faserf.ecosystem.hermes.HermesMiniAppId
import de.faserf.ecosystem.hermes.WindowsAutomationsSnapshot
import de.faserf.ecosystem.hermes.getAutomationFlows
import de.faserf.ecosystem.hermes.getCronJobs
import de.faserf.ecosystem.hermes.getHaAutomations
import de.faserf.ecosystem.hermes.getWindowsAutomations
import de.faserf.ecosystem.hermes.importAutomationXml
import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Tabs in the Unified 4-Tab Automations Virtual App Command Center. */
enum class AutomationsTab(val label: String) {
    DEVICE_RULES("Device & Rules"),
    LAUNCHER("Launcher"),
    HOME_ASSISTANT("Home Assistant"),
    HERMES_WINDOWS("Hermes & Windows"),
}

/**
 * Unified 4-Tab Automations Command Center (Phone M3 Expressive scrollable tabs /
 * Android TV 10-ft D-Pad top pills with explicit down-focus entry).
 */
@Composable
fun AutomationsApp(
    env: HermesVirtualAppEnv,
    modifier: Modifier = Modifier,
    initialTab: AutomationsTab = AutomationsTab.DEVICE_RULES,
    isFullFleet: Boolean = false,
    onTvAutoGrantAdb: (suspend () -> Map<String, Boolean>)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val contentFocus = remember { FocusRequester() }
    var activeTab by remember { mutableStateOf(initialTab) }
    var homeSsid by remember { mutableStateOf("") }
    var showBuilder by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var fromCache by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableStateOf(0) }

    var permissions by remember { mutableStateOf(PermissionsHealthSnapshot(emptyList())) }
    val presets = remember { mutableStateListOf<AutomationRule>().apply { addAll(SmartAutomationPresets.all()) } }
    val customRules = remember(env.automationStore) {
        mutableStateListOf<AutomationRule>().apply { env.automationStore?.getRules()?.let(::addAll) }
    }
    val history = remember { mutableStateListOf<AutomationRunRecord>() }
    val haEntities = remember { mutableStateListOf<HaAutomationEntity>() }
    val cronJobs = remember { mutableStateListOf<HermesCronJobItem>() }
    val flows = remember { mutableStateListOf<AutomationFlow>() }
    var windowsSnapshot by remember { mutableStateOf(WindowsAutomationsSnapshot()) }

    LaunchedEffect(refreshTick, isFullFleet, env.haPanelSlot == null) {
        isRefreshing = true
        permissions = PermissionsHealthInspector.inspect(context, isFullFleet = isFullFleet)
        val haRes = if (env.haPanelSlot == null) env.client.getHaAutomations() else null
        val cronRes = env.client.getCronJobs()
        val flowRes = env.client.getAutomationFlows()
        val winRes = env.client.getWindowsAutomations()
        fromCache = (haRes?.fromCache ?: true) && cronRes.fromCache && flowRes.fromCache && winRes.fromCache
        if (haRes != null) {
            haEntities.clear(); haEntities.addAll(haRes.data)
        }
        cronJobs.clear(); cronJobs.addAll(cronRes.data)
        flows.clear(); flows.addAll(flowRes.data)
        windowsSnapshot = winRes.data
        isRefreshing = false
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context, isFullFleet) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissions = PermissionsHealthInspector.inspect(context, isFullFleet = isFullFleet)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showBuilder) {
        AutomationsRuleBuilderSheet(
            isTv = env.isTv,
            onDismiss = { showBuilder = false },
            onCreateRule = { rule ->
                customRules.add(0, rule)
                env.automationStore?.saveRule(rule)
                env.client.enqueueMutation(
                    HermesMiniAppId.AUTOMATIONS,
                    JSONObject().put("action", "create_rule").put("id", rule.id).put("name", rule.name),
                )
                env.refreshOutboxCount()
                feedback = "Created rule '${rule.name}'"
            },
        )
    }

    val scaffoldModifier = if (env.isTv) modifier else modifier.statusBarsPadding().displayCutoutPadding().navigationBarsPadding()
    VirtualAppScaffold(
        title = "Automations",
        subtitle = "Device/Rules · Launcher · Home Assistant · Hermes & Windows",
        env = env,
        modifier = scaffoldModifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (fromCache || !env.isOnline) {
            OfflineBanner("Offline cache — triggers & rule edits queue safely into the outbox.")
            Spacer(Modifier.height(6.dp))
        }
        if (env.isTv) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().explicitTabDownEntry(contentFocus),
            ) {
                itemsIndexed(AutomationsTab.entries) { _, tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        label = { Text(tab.label) },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                    )
                }
            }
        } else {
            ScrollableTabRow(
                selectedTabIndex = activeTab.ordinal,
                edgePadding = 12.dp,
                containerColor = Color(0xFF0E131B),
                contentColor = Color.White,
            ) {
                AutomationsTab.entries.forEach { tab ->
                    Tab(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        selectedContentColor = FaserfDarkColors.Info,
                        unselectedContentColor = FaserfDarkColors.TextMuted,
                        text = { Text(tab.label, maxLines = 1, softWrap = false) },
                    )
                }
            }
        }
        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        val tabModifier = Modifier.weight(1f).focusRequester(contentFocus)
        when (activeTab) {
            AutomationsTab.DEVICE_RULES -> AutomationsDeviceRulesTab(
                env = env,
                permissions = permissions,
                presets = presets,
                customRules = customRules,
                history = history,
                homeSsidPattern = homeSsid,
                windowsHealthy = if (windowsSnapshot.hostOnline) windowsSnapshot.permissions.all { it.granted } else null,
                onHomeSsidChange = { next ->
                    homeSsid = next
                    val updated = SmartAutomationPresets.all(next).map { fresh ->
                        val prev = presets.firstOrNull { it.id == fresh.id }
                        if (prev != null) fresh.copy(enabled = prev.enabled) else fresh
                    }
                    presets.clear(); presets.addAll(updated)
                },
                onToggleRule = { id, enabled ->
                    val pIdx = presets.indexOfFirst { it.id == id }
                    if (pIdx >= 0) presets[pIdx] = presets[pIdx].copy(enabled = enabled)
                    val cIdx = customRules.indexOfFirst { it.id == id }
                    if (cIdx >= 0) {
                        val updatedRule = customRules[cIdx].copy(enabled = enabled)
                        customRules[cIdx] = updatedRule
                        env.automationStore?.saveRule(updatedRule)
                    }
                    feedback = "Rule '$id' ${if (enabled) "enabled" else "disabled"}"
                },
                onTestRunRule = { rule ->
                    scope.launch {
                        val steps = env.onRunAutomationRule?.invoke(rule)
                            ?: rule.actions.map { ActionStepResult(it::class.java.simpleName, true, "simulated") }
                        val record = AutomationRunRecord("run_${System.currentTimeMillis()}", rule.id, rule.name, "test", System.currentTimeMillis(), steps)
                        history.add(0, record)
                        val summary = "${rule.name}: ${steps.count { it.succeeded }}/${steps.size} ok"
                        env.automationStore?.recordHistory(summary)
                        feedback = "Run completed for $summary"
                    }
                },
                onOpenRuleBuilder = { showBuilder = true },
                onImportAutomationXml = { xml ->
                    AutomationXmlCodec.importXml(xml).onSuccess { imported ->
                        customRules.addAll(0, imported)
                        imported.forEach { env.automationStore?.saveRule(it) }
                        scope.launch { env.client.importAutomationXml(xml); env.refreshOutboxCount() }
                        feedback = "Imported ${imported.size} rule(s)"
                    }.onFailure { err ->
                        FaserfLogger.w("AutomationsApp", "Automation XML import error", err)
                        feedback = "Invalid XML: ${err.message}"
                    }
                },
                onExportAutomationXml = { AutomationXmlCodec.exportXml(presets.filter { it.enabled } + customRules) },
                onOpenPermissionSettings = { permId ->
                    val intent = PermissionsHealthInspector.buildSettingsIntent(permId, context.packageName)
                    safeStartPermissionIntent(context::startActivity, intent) { err ->
                        FaserfLogger.w("AutomationsApp", "Unable to open permission settings for $permId", err)
                        feedback = "Could not open system settings for ${permId.title}"
                    }
                },
                onTvAutoGrant = {
                    scope.launch {
                        val results = onTvAutoGrantAdb?.invoke()
                            ?: PermissionsHealthInspector.autoGrantOnTvViaLoopbackAdb(context.packageName) {
                                Result.failure(IllegalStateException("Loopback ADB executor not connected"))
                            }
                        val okCount = results.values.count { it }
                        val priv = de.faserf.automation.PrivilegeAutoDetector.detect(context)
                        feedback = if (okCount == 0) {
                            "TV Auto-Grant: 0/${results.size} failed (${priv.summaryLabel()} — enable Shizuku or Loopback ADB)"
                        } else {
                            "TV Auto-Grant: $okCount/${results.size} commands succeeded (${priv.summaryLabel()})"
                        }
                        permissions = PermissionsHealthInspector.inspect(
                            context = context,
                            isFullFleet = isFullFleet,
                            isTv = env.isTv,
                            autoDetectPrivilege = true,
                        )
                    }
                },
                onRefreshPermissions = {
                    permissions = PermissionsHealthInspector.inspect(
                        context = context,
                        isFullFleet = isFullFleet,
                        isTv = env.isTv,
                        autoDetectPrivilege = true,
                    )
                },
                modifier = tabModifier,
            )
            AutomationsTab.LAUNCHER -> AutomationsLauncherTab(env = env, onFeedback = { feedback = it }, modifier = tabModifier)
            AutomationsTab.HOME_ASSISTANT -> {
                val haSlot = env.haPanelSlot
                if (haSlot != null) {
                    Box(modifier = tabModifier.fillMaxWidth()) {
                        haSlot("config/automation", "Home Assistant Automations")
                    }
                } else {
                    AutomationsHomeAssistantTab(
                        env = env,
                        entities = haEntities,
                        onUpdateEntity = { entityId, enabled ->
                            val idx = haEntities.indexOfFirst { it.entityId == entityId }
                            if (idx >= 0) haEntities[idx] = haEntities[idx].copy(enabled = enabled)
                        },
                        onFeedback = { feedback = it },
                        modifier = tabModifier,
                    )
                }
            }
            AutomationsTab.HERMES_WINDOWS -> AutomationsHermesWindowsTab(
                env = env,
                cronJobs = cronJobs,
                flows = flows,
                windows = windowsSnapshot,
                onToggleCronPaused = { id, paused ->
                    val idx = cronJobs.indexOfFirst { it.id == id }
                    if (idx >= 0) cronJobs[idx] = cronJobs[idx].copy(paused = paused)
                },
                onToggleWindowsRule = { id, enabled ->
                    windowsSnapshot = windowsSnapshot.copy(
                        rules = windowsSnapshot.rules.map { if (it.id == id) it.copy(enabled = enabled) else it },
                    )
                },
                onFeedback = { feedback = it },
                modifier = tabModifier,
            )
        }
    }
}
