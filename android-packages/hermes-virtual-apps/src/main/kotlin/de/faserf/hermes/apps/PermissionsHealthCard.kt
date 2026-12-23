// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.hermes.apps.R
import androidx.compose.ui.res.stringResource
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.automation.AutomationPermissionId
import de.faserf.automation.PermissionsHealthSnapshot
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Unified Android / Android TV / Windows permission health card with
 * 1-tap OS Settings grant on Phone and 1-tap Loopback ADB Auto-Grant on TV.
 */
@Composable
fun PermissionsHealthCard(
    env: HermesVirtualAppEnv,
    snapshot: PermissionsHealthSnapshot,
    windowsHealthy: Boolean? = null,
    onOpenPermissionSettings: (AutomationPermissionId) -> Unit,
    onTvAutoGrant: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val badgeColor = if (snapshot.allHealthy) FaserfDarkColors.Ok else FaserfDarkColors.Warn
    AdaptiveCard(modifier = modifier, glassTier = env.glassTier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.hva_permissions_health), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold)
                Text(
                    "${snapshot.grantedCount}/${snapshot.totalCount} granted" +
                        if (snapshot.isFullFleet) " · fullFleet" else " · standard",
                    color = FaserfDarkColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            StatusBadge(if (snapshot.allHealthy) "HEALTHY" else "REVIEW", badgeColor)
        }
        Spacer(Modifier.height(8.dp))
        snapshot.items.forEach { item ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    item.id.title,
                    color = FaserfDarkColors.Text,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                if (item.granted) {
                    StatusBadge("GRANTED", FaserfDarkColors.Ok)
                } else {
                    OutlinedButton(
                        onClick = { onOpenPermissionSettings(item.id) },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                    ) { Text(if (env.isTv) "Info" else "Grant") }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        if (windowsHealthy != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.hva_windows_omnidesk_host), color = FaserfDarkColors.Text, style = MaterialTheme.typography.bodySmall)
                StatusBadge(
                    if (windowsHealthy) "READY" else "GATE / STANDBY",
                    if (windowsHealthy) FaserfDarkColors.Ok else FaserfDarkColors.Warn,
                )
            }
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (env.isTv) {
                Button(
                    onClick = onTvAutoGrant,
                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                ) { Text(stringResource(R.string.hva_auto_grant_adb)) }
            }
            OutlinedButton(
                onClick = onRefresh,
                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
            ) { Text(stringResource(R.string.hva_recheck)) }
        }
    }
}

fun safeStartPermissionIntent(launch: (Intent) -> Unit, intent: Intent, onError: (Throwable) -> Unit) {
    runCatching { launch(intent) }.onFailure(onError)
}
