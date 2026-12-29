// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PluginOriginBadge(isDark: Boolean, modifier: Modifier = Modifier) {
    val (bg, tint) = SettingsIconsAndPalette.tintPair(SettingsTone.INFO, isDark)
    Surface(shape = RoundedCornerShape(999.dp), color = bg, modifier = modifier) {
        Text(
            text = "Plugin",
            color = tint,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun TvBadgePill(label: String, focused: Boolean, modifier: Modifier = Modifier) {
    val pillBg = if (focused) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.secondaryContainer
    val pillFg = if (focused) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSecondaryContainer
    Surface(shape = RoundedCornerShape(999.dp), color = pillBg, modifier = modifier) {
        Text(
            text = label,
            color = pillFg,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
internal fun PixelTextInputEditor(
    entry: SettingsEntry.TextInput,
    modifier: Modifier = Modifier,
) {
    var draft by remember(entry.id, entry.value) { mutableStateOf(entry.value) }
    OutlinedTextField(
        value = draft,
        onValueChange = { next ->
            draft = next
            entry.onValueChange(next)
        },
        placeholder = if (entry.placeholder.isNotBlank()) {
            { Text(entry.placeholder) }
        } else null,
        singleLine = true,
        isError = !entry.validatorError.isNullOrBlank(),
        supportingText = entry.validatorError?.takeIf { it.isNotBlank() }?.let { err ->
            { Text(err) }
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (entry.isNumeric) KeyboardType.Number else KeyboardType.Text,
        ),
        enabled = entry.available,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
internal fun PixelSecretInputEditor(
    entry: SettingsEntry.SecretInput,
    modifier: Modifier = Modifier,
) {
    var draft by remember(entry.id) { mutableStateOf("") }
    var reveal by remember(entry.id) { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = draft,
            onValueChange = { next ->
                draft = next
                entry.onSecretChange(next)
            },
            placeholder = {
                Text(
                    when {
                        !entry.maskedHint.isNullOrBlank() -> entry.maskedHint
                        entry.isConfigured -> "Configured"
                        else -> "Enter secret value"
                    },
                )
            },
            singleLine = true,
            visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { reveal = !reveal }) {
                    Icon(
                        imageVector = if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (reveal) "Hide secret" else "Reveal secret",
                    )
                }
            },
            enabled = entry.available,
            modifier = Modifier.fillMaxWidth(),
        )
        if (entry.isConfigured && entry.onClear != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = {
                        draft = ""
                        entry.onClear.invoke()
                    },
                ) {
                    Text(stringResource(R.string.settings_action_clear))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PixelListInputEditor(
    entry: SettingsEntry.ListInput,
    modifier: Modifier = Modifier,
) {
    var draft by remember(entry.id) { mutableStateOf("") }
    val addDraft: () -> Unit = {
        val clean = draft.trim()
        if (clean.isNotEmpty() && clean !in entry.values) {
            entry.onValuesChange(entry.values + clean)
        }
        draft = ""
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (entry.values.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                entry.values.forEach { item ->
                    InputChip(
                        selected = false,
                        onClick = { entry.onValuesChange(entry.values - item) },
                        label = { Text(item) },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove $item",
                                modifier = Modifier.size(16.dp),
                            )
                        },
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(stringResource(R.string.settings_list_add_item)) },
                singleLine = true,
                enabled = entry.available,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = addDraft, enabled = entry.available && draft.isNotBlank()) {
                Icon(imageVector = Icons.Rounded.Add, contentDescription = "Add")
            }
        }
        val unusedSuggestions = entry.suggestions.filter { it !in entry.values }
        if (unusedSuggestions.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                unusedSuggestions.forEach { suggestion ->
                    AssistChip(
                        onClick = { entry.onValuesChange(entry.values + suggestion) },
                        label = { Text(suggestion) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun TvInputEditDialog(
    entry: SettingsEntry,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!entry.summary.isNullOrBlank()) {
                    Text(
                        entry.summary.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                when (entry) {
                    is SettingsEntry.TextInput -> PixelTextInputEditor(entry)
                    is SettingsEntry.SecretInput -> PixelSecretInputEditor(entry)
                    is SettingsEntry.ListInput -> PixelListInputEditor(entry)
                    else -> Unit
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_action_close))
            }
        },
    )
}
