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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.automation.ActionSpec
import de.faserf.automation.AudioControlKind
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationRule
import de.faserf.automation.ConditionSpec
import de.faserf.automation.IntentTargetKind
import de.faserf.automation.SmartAutomationPresets
import de.faserf.automation.TriggerSpec
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Interactive Trigger -> Condition -> Action rule builder:
 * renders as ModalBottomSheet on Phone and focus-friendly AlertDialog on Android TV.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutomationsRuleBuilderSheet(
    isTv: Boolean,
    onDismiss: () -> Unit,
    onCreateRule: (AutomationRule) -> Unit,
) {
    val triggers = listOf("Wi-Fi SSID", "Foreground App", "Media Ad", "Battery < 15%", "Boot")
    val conditions = listOf("Anytime", "Away from Home", "Quiet Hours (23–07)", "Battery > 20%")
    val actions = listOf("Notice", "Mute Media", "Tailscale Connect", "Flush Outbox")

    var name by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var selectedTrigger by remember { mutableStateOf(triggers.first()) }
    var selectedCondition by remember { mutableStateOf(conditions.first()) }
    var selectedAction by remember { mutableStateOf(actions.first()) }

    fun buildRule(): AutomationRule {
        val ruleName = name.trim().ifBlank { "$selectedTrigger -> $selectedAction" }
        val cleanTarget = target.trim()
        val triggerSpec = when (selectedTrigger) {
            "Wi-Fi SSID" -> TriggerSpec.WifiSsidState(cleanTarget.ifBlank { "Home*" }, inverted = false)
            "Foreground App" -> TriggerSpec.ForegroundApp(listOf(cleanTarget.ifBlank { "org.jellyfin.mobile" }), exitCooldownSeconds = 120)
            "Media Ad" -> TriggerSpec.MediaAdKeyword(SmartAutomationPresets.defaultAdKeywords)
            "Battery < 15%" -> TriggerSpec.BatteryChargingState(belowPercent = 15)
            else -> TriggerSpec.BootCompleted
        }
        val condSpecs = when (selectedCondition) {
            "Away from Home" -> listOf(ConditionSpec.AtHomeWifi(expectedAtHome = false))
            "Quiet Hours (23–07)" -> listOf(ConditionSpec.TimeWindow(startHour = 23, endHour = 7))
            "Battery > 20%" -> listOf(ConditionSpec.BatteryThreshold(minPercent = 20))
            else -> emptyList()
        }
        val actionSpec = when (selectedAction) {
            "Mute Media" -> ActionSpec.AudioVolumeDnd(AudioControlKind.MUTE_MEDIA)
            "Tailscale Connect" -> ActionSpec.ExplicitBroadcastIntent(
                action = SmartAutomationPresets.ACTION_TS_CONNECT,
                targetPackage = SmartAutomationPresets.TAILSCALE_PKG,
                targetClass = SmartAutomationPresets.TAILSCALE_RECEIVER,
                target = IntentTargetKind.BROADCAST_RECEIVER,
                quickTileFallback = "cmd statusbar click-tile ${SmartAutomationPresets.TAILSCALE_QUICK_TILE}",
            )
            "Flush Outbox" -> ActionSpec.FlushOfflineOutbox
            else -> ActionSpec.LocalOrTvNotice(cleanTarget.ifBlank { ruleName })
        }
        return AutomationRule(
            id = "custom_${System.currentTimeMillis()}",
            name = ruleName,
            description = "$selectedTrigger · $selectedCondition · $selectedAction",
            domain = AutomationDomain.DEVICE,
            enabled = true,
            triggers = listOf(triggerSpec),
            conditions = condSpecs,
            actions = listOf(actionSpec),
            tags = listOf("custom"),
        )
    }

    val formContent: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.hva_create_rule), color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.hva_rule_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.hva_step_trigger), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
            AdaptiveChipRow(triggers, selectedTrigger, onSelect = { selectedTrigger = it })
            OutlinedTextField(value = target, onValueChange = { target = it }, label = { Text(stringResource(R.string.hva_target_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.hva_step_condition), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
            AdaptiveChipRow(conditions, selectedCondition, onSelect = { selectedCondition = it })
            Text(stringResource(R.string.hva_step_action), color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
            AdaptiveChipRow(actions, selectedAction, onSelect = { selectedAction = it })
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.hva_cancel)) }
                Button(onClick = { onCreateRule(buildRule()); onDismiss() }, modifier = Modifier.weight(1f).faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.hva_save_rule)) }
            }
        }
    }

    if (isTv) {
        AlertDialog(
            onDismissRequest = onDismiss,
            confirmButton = {},
            text = formContent,
            containerColor = FaserfDarkColors.Surface,
        )
    } else {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = FaserfDarkColors.Surface) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                formContent()
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
