// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.hermes.apps.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.automation.AutomationPermissionId
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationRunRecord
import de.faserf.automation.PermissionsHealthSnapshot
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors

/** Tab 1: Permissions Health, 7 Smart Opt-In Presets, Custom Rules, Automation XML & Run Trace. */
@Composable
fun AutomationsDeviceRulesTab(
    env: HermesVirtualAppEnv,
    permissions: PermissionsHealthSnapshot,
    presets: List<AutomationRule>,
    customRules: List<AutomationRule>,
    history: List<AutomationRunRecord>,
    homeSsidPattern: String,
    windowsHealthy: Boolean?,
    onHomeSsidChange: (String) -> Unit,
    onToggleRule: (String, Boolean) -> Unit,
    onTestRunRule: (AutomationRule) -> Unit,
    onOpenRuleBuilder: () -> Unit,
    onImportAutomationXml: (String) -> Unit,
    onExportAutomationXml: () -> String,
    onOpenPermissionSettings: (AutomationPermissionId) -> Unit,
    onTvAutoGrant: () -> Unit,
    onRefreshPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showXmlDialog by remember { mutableStateOf(false) }
    var xmlDraft by remember { mutableStateOf("") }

    if (showXmlDialog) {
        AlertDialog(
            onDismissRequest = { showXmlDialog = false },
            containerColor = FaserfDarkColors.Surface,
            title = { Text(stringResource(R.string.hva_automation_xml_io), color = FaserfDarkColors.Text) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = xmlDraft,
                        onValueChange = { xmlDraft = it },
                        placeholder = { Text(stringResource(R.string.hva_paste_xml_hint)) },
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(
                        onClick = { xmlDraft = onExportAutomationXml() },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                    ) { Text(stringResource(R.string.hva_load_rules_xml)) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (xmlDraft.isNotBlank()) onImportAutomationXml(xmlDraft)
                        showXmlDialog = false
                    },
                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                ) { Text(stringResource(R.string.hva_import_xml)) }
            },
            dismissButton = {
                OutlinedButton(onClick = { showXmlDialog = false }, modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.hva_close)) }
            },
        )
    }

    LazyColumn(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            PermissionsHealthCard(
                env = env,
                snapshot = permissions,
                windowsHealthy = windowsHealthy,
                onOpenPermissionSettings = onOpenPermissionSettings,
                onTvAutoGrant = onTvAutoGrant,
                onRefresh = onRefreshPermissions,
            )
        }
        item {
            AdaptiveCard(glassTier = env.glassTier) {
                Text(stringResource(R.string.hva_rule_tools_wifi), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = homeSsidPattern,
                    onValueChange = onHomeSsidChange,
                    label = { Text(stringResource(R.string.hva_home_wifi_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenRuleBuilder, modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.hva_new_rule)) }
                    OutlinedButton(onClick = { showXmlDialog = true }, modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.hva_automation_xml)) }
                }
            }
        }
        item {
            Text("Smart Opt-In Presets (${presets.size})", color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        items(presets, key = { it.id }) { rule ->
            RuleCard(rule = rule, env = env, onToggle = { onToggleRule(rule.id, it) }, onTestRun = { onTestRunRule(rule) })
        }
        item {
            Text("Active Custom Rules (${customRules.size})", color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        if (customRules.isEmpty()) {
            item { EmptyStateCard("No custom rules yet", "Tap '+ New Rule' or import an automation .prf.xml/.prj.xml file.") }
        } else {
            items(customRules, key = { it.id }) { rule ->
                RuleCard(rule = rule, env = env, onToggle = { onToggleRule(rule.id, it) }, onTestRun = { onTestRunRule(rule) })
            }
        }
        if (history.isNotEmpty()) {
            item {
                Text("Last-Run Trace (${history.size})", color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            items(history.takeLast(10).reversed(), key = { it.id }) { rec ->
                AdaptiveCard(glassTier = env.glassTier) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${rec.ruleName} (${rec.phase})", color = FaserfDarkColors.Text, fontWeight = FontWeight.Medium)
                            Text("${rec.steps.size} step(s)", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                        }
                        StatusBadge(if (rec.allSucceeded) "OK" else "CHECK", if (rec.allSucceeded) FaserfDarkColors.Ok else FaserfDarkColors.Warn)
                    }
                }
            }
        }
    }
}

@Composable
private fun RuleCard(
    rule: AutomationRule,
    env: HermesVirtualAppEnv,
    onToggle: (Boolean) -> Unit,
    onTestRun: () -> Unit,
) {
    AdaptiveCard(glassTier = env.glassTier) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(rule.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                Text(rule.description, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = rule.enabled, onCheckedChange = onToggle, modifier = Modifier.faserfFocus(RoundedCornerShape(16.dp)))
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onTestRun, modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.hva_test_run)) }
            if (rule.cooldownSeconds > 0) StatusBadge("${rule.cooldownSeconds}s cooldown", FaserfDarkColors.Info)
        }
    }
}
