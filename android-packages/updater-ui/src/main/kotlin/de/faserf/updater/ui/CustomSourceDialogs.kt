// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import de.faserf.updater.ui.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.faserf.updater.CustomSourceType
import de.faserf.updater.CustomUpdateSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.PackageAutoMapper
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddCustomSourceDialog(
    installedApps: List<InstalledAppSummary>,
    onAdd: (CustomUpdateSource) -> Unit,
    onDismiss: () -> Unit,
) {
    var sourceType by remember { mutableStateOf(CustomSourceType.GITHUB) }
    var name by remember { mutableStateOf("") }
    var repoOrUrl by remember { mutableStateOf("") }
    var packageName by remember { mutableStateOf("") }
    var assetPattern by remember { mutableStateOf("*.apk") }

    val autoMatched = remember(repoOrUrl, packageName, installedApps) {
        PackageAutoMapper.autoMatch(repoOrUrl, installedApps, packageName)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.update_add_source_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CustomSourceType.entries.forEach { t ->
                        FilterChip(
                            selected = sourceType == t,
                            onClick = { sourceType = t },
                            label = { Text(t.label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = repoOrUrl,
                    onValueChange = { repoOrUrl = it },
                    label = {
                        Text(
                            when (sourceType) {
                                CustomSourceType.GITHUB -> "owner/repo or GitHub URL"
                                CustomSourceType.FORGEJO -> "Forgejo/Codeberg repo URL"
                                else -> "Store slug or URL"
                            },
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text(stringResource(R.string.update_package_id_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (autoMatched != null && packageName.isBlank()) {
                    Text(
                        text = "Auto-matched: ${autoMatched.label} (${autoMatched.packageName})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.update_display_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (sourceType == CustomSourceType.GITHUB || sourceType == CustomSourceType.FORGEJO) {
                    OutlinedTextField(
                        value = assetPattern,
                        onValueChange = { assetPattern = it },
                        label = { Text(stringResource(R.string.update_asset_pattern_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = repoOrUrl.isNotBlank() || packageName.isNotBlank(),
                onClick = {
                    val effectivePkg = packageName.trim().ifBlank { autoMatched?.packageName.orEmpty() }
                    val derivedName = name.trim().ifBlank {
                        autoMatched?.label
                            ?: repoOrUrl.trim().removeSuffix("/").substringAfterLast('/').ifBlank { effectivePkg }
                    }
                    onAdd(
                        CustomUpdateSource(
                            id = UUID.randomUUID().toString(),
                            name = derivedName,
                            sourceType = sourceType,
                            repoOrUrl = repoOrUrl.trim().ifBlank { effectivePkg },
                            packageName = effectivePkg,
                            assetPattern = assetPattern.trim().ifBlank { "*.apk" },
                            addedAtMs = System.currentTimeMillis(),
                        ),
                    )
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.update_add_and_sync))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_action_cancel)) }
        },
    )
}
