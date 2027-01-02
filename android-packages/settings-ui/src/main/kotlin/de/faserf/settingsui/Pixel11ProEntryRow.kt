// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.settingsui.R

/**
 * M3 Expressive Android 17 top-level category row used on the root Settings screen.
 */
@Composable
internal fun PixelCategoryCard(
    section: SettingsSection,
    shape: RoundedCornerShape,
    isDark: Boolean,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val (iconBg, iconTint) = SettingsIconsAndPalette.tintPair(section.iconTint, isDark)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(40.dp).clip(CircleShape).background(iconBg),
            ) {
                Icon(
                    imageVector = SettingsIconsAndPalette.iconFor(section.iconKey),
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = section.title,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!section.subtitle.isNullOrBlank()) {
                    Text(
                        text = section.subtitle,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val resolvedBadge = section.badge
                ?: if (section.isCommunityPlugin) SettingsBadge("Plugin", SettingsTone.INFO) else null
            resolvedBadge?.let { badge ->
                Spacer(Modifier.width(10.dp))
                val (bg, tint) = SettingsIconsAndPalette.tintPair(badge.tone, isDark)
                Surface(shape = RoundedCornerShape(999.dp), color = bg) {
                    Text(
                        text = badge.label,
                        color = tint,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PixelSegmentedSection(
    title: String?,
    entries: List<SettingsEntry>,
    isDark: Boolean,
    isCommunityPlugin: Boolean = false,
    onOpenSubPage: (SettingsEntry.SubPage) -> Unit,
    onOpenChoice: (SettingsEntry.SingleChoice) -> Unit,
    customSlotRenderer: @Composable (slotKey: String) -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (isCommunityPlugin) {
                    Spacer(Modifier.width(8.dp))
                    PluginOriginBadge(isDark = isDark)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.ITEM_GAP_DP.dp)) {
            entries.forEachIndexed { index, entry ->
                val shape = SettingsIconsAndPalette.segmentedShape(index, entries.size)
                PixelEntryCard(
                    entry = entry,
                    shape = shape,
                    isDark = isDark,
                    breadcrumbHint = null,
                    isCommunityPlugin = isCommunityPlugin,
                    onOpenSubPage = onOpenSubPage,
                    onOpenChoice = onOpenChoice,
                    customSlotRenderer = customSlotRenderer,
                )
            }
        }
    }
}

@Composable
internal fun PixelSearchResultsList(
    results: List<SettingsSearchResult>,
    isDark: Boolean,
    onOpenSubPage: (SettingsEntry.SubPage) -> Unit,
    onOpenChoice: (SettingsEntry.SingleChoice) -> Unit,
    customSlotRenderer: @Composable (slotKey: String) -> Unit = {},
) {
    if (results.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.settings_no_matches), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp + de.faserf.designsystem.components.LocalBottomBarInsetDp.current),
        verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.ITEM_GAP_DP.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(results, key = { _, r -> "${r.sectionId}_${r.entry.id}" }) { index, result ->
            PixelEntryCard(
                entry = result.entry,
                shape = SettingsIconsAndPalette.segmentedShape(index, results.size),
                isDark = isDark,
                breadcrumbHint = result.breadcrumb.joinToString(" › "),
                isCommunityPlugin = false,
                onOpenSubPage = onOpenSubPage,
                onOpenChoice = onOpenChoice,
                customSlotRenderer = customSlotRenderer,
            )
        }
    }
}

@Composable
private fun PixelEntryCard(
    entry: SettingsEntry,
    shape: RoundedCornerShape,
    isDark: Boolean,
    breadcrumbHint: String?,
    isCommunityPlugin: Boolean = false,
    onOpenSubPage: (SettingsEntry.SubPage) -> Unit,
    onOpenChoice: (SettingsEntry.SingleChoice) -> Unit,
    customSlotRenderer: @Composable (slotKey: String) -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    val (iconBg, iconTint) = SettingsIconsAndPalette.tintPair(entry.iconTint, isDark)
    val onRowClick: (() -> Unit)? = when (entry) {
        is SettingsEntry.OsSystemEntry -> entry.onOpen
        is SettingsEntry.SubPage -> ({ onOpenSubPage(entry) })
        is SettingsEntry.Toggle -> if (entry.enabled) ({ entry.onCheckedChange(!entry.checked) }) else null
        is SettingsEntry.SingleChoice -> ({ onOpenChoice(entry) })
        is SettingsEntry.Action -> entry.onClick
        is SettingsEntry.SliderStep,
        is SettingsEntry.TextInput,
        is SettingsEntry.SecretInput,
        is SettingsEntry.ListInput,
        is SettingsEntry.CustomSlot -> null
        is SettingsEntry.StatusPill -> entry.onClick
    }
    val summaryText = when (entry) {
        is SettingsEntry.Toggle -> entry.resolvedSummary()
        is SettingsEntry.SingleChoice -> entry.selectedLabel()
        is SettingsEntry.SliderStep -> entry.summary ?: entry.valueFormatter(entry.value)
        is SettingsEntry.SecretInput -> entry.summary ?: if (entry.isConfigured) "Configured" else "Not configured"
        is SettingsEntry.ListInput -> entry.summary ?: if (entry.values.isEmpty()) "None" else "${entry.values.size} item(s)"
        else -> entry.summary
    }

    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(
                if (onRowClick != null) {
                    Modifier.clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onRowClick()
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        Column(modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.Center) {
            if (!(entry is SettingsEntry.CustomSlot && entry.title.isBlank())) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(40.dp).clip(CircleShape).background(iconBg),
                    ) {
                        Icon(
                            imageVector = SettingsIconsAndPalette.iconFor(entry.iconKey),
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = entry.title,
                                fontSize = 16.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Normal,
                                color = if (entry is SettingsEntry.Action && entry.destructive) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (isCommunityPlugin) {
                                Spacer(Modifier.width(6.dp))
                                PluginOriginBadge(isDark = isDark)
                            }
                        }
                        val subtitle = listOfNotNull(breadcrumbHint, summaryText).joinToString(" · ")
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                fontSize = 13.sp,
                                lineHeight = 17.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (hasTrailingContent(entry)) {
                        Spacer(Modifier.width(10.dp))
                        PixelEntryTrailing(entry = entry, isDark = isDark)
                    }
                }
            }
            when (entry) {
                is SettingsEntry.SliderStep -> {
                    Spacer(Modifier.height(6.dp))
                    Slider(
                        value = entry.value,
                        onValueChange = entry.onValueChange,
                        valueRange = entry.valueRange,
                        steps = entry.steps,
                        modifier = Modifier.padding(start = 54.dp),
                    )
                }
                is SettingsEntry.TextInput -> {
                    Spacer(Modifier.height(8.dp))
                    PixelTextInputEditor(entry = entry, modifier = Modifier.padding(start = 54.dp))
                }
                is SettingsEntry.SecretInput -> {
                    Spacer(Modifier.height(8.dp))
                    PixelSecretInputEditor(entry = entry, modifier = Modifier.padding(start = 54.dp))
                }
                is SettingsEntry.ListInput -> {
                    Spacer(Modifier.height(8.dp))
                    PixelListInputEditor(entry = entry, modifier = Modifier.padding(start = 54.dp))
                }
                is SettingsEntry.CustomSlot -> {
                    if (entry.title.isNotBlank()) Spacer(Modifier.height(8.dp))
                    Box(modifier = Modifier.fillMaxWidth()) {
                        customSlotRenderer(entry.slotKey)
                    }
                }
                else -> Unit
            }
        }
    }
}

private fun hasTrailingContent(entry: SettingsEntry): Boolean = when (entry) {
    is SettingsEntry.Toggle,
    is SettingsEntry.StatusPill,
    is SettingsEntry.SliderStep -> true
    is SettingsEntry.Action -> entry.badge != null
    is SettingsEntry.SubPage -> entry.badge != null
    is SettingsEntry.SecretInput -> entry.isConfigured
    is SettingsEntry.OsSystemEntry,
    is SettingsEntry.SingleChoice,
    is SettingsEntry.TextInput,
    is SettingsEntry.ListInput,
    is SettingsEntry.CustomSlot -> false
}

@Composable
private fun PixelEntryTrailing(entry: SettingsEntry, isDark: Boolean) {
    when (entry) {
        is SettingsEntry.Toggle -> Switch(
            checked = entry.checked,
            enabled = entry.enabled,
            onCheckedChange = entry.onCheckedChange,
            thumbContent = {
                Icon(
                    imageVector = if (entry.checked) Icons.Rounded.Check else Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize),
                )
            },
        )
        is SettingsEntry.StatusPill -> {
            val (bg, tint) = SettingsIconsAndPalette.tintPair(entry.tone, isDark)
            Surface(shape = RoundedCornerShape(999.dp), color = bg) {
                Text(
                    text = entry.statusLabel,
                    color = tint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        is SettingsEntry.Action -> entry.badge?.let { badge ->
            val (bg, tint) = SettingsIconsAndPalette.tintPair(badge.tone, isDark)
            Surface(shape = RoundedCornerShape(999.dp), color = bg) {
                Text(
                    text = badge.label,
                    color = tint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        is SettingsEntry.SubPage -> entry.badge?.let { badge ->
            val (bg, tint) = SettingsIconsAndPalette.tintPair(badge.tone, isDark)
            Surface(shape = RoundedCornerShape(999.dp), color = bg) {
                Text(
                    text = badge.label,
                    color = tint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        is SettingsEntry.SecretInput -> if (entry.isConfigured) {
            val (bg, tint) = SettingsIconsAndPalette.tintPair(SettingsTone.SUCCESS, isDark)
            Surface(shape = RoundedCornerShape(999.dp), color = bg) {
                Text(
                    text = "Set",
                    color = tint,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        is SettingsEntry.SliderStep -> Text(
            text = entry.valueFormatter(entry.value),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        is SettingsEntry.OsSystemEntry,
        is SettingsEntry.SingleChoice,
        is SettingsEntry.TextInput,
        is SettingsEntry.ListInput,
        is SettingsEntry.CustomSlot -> Unit
    }
}

@Composable
internal fun PixelSingleChoiceDialog(
    entry: SettingsEntry.SingleChoice,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                entry.options.forEach { option ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                entry.onSelect(option.id)
                                onDismiss()
                            }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                    ) {
                        RadioButton(selected = option.id == entry.selectedId, onClick = {
                            entry.onSelect(option.id)
                            onDismiss()
                        })
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(option.label, style = MaterialTheme.typography.bodyLarge)
                            if (!option.subtitle.isNullOrBlank()) {
                                Text(
                                    option.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_action_close)) } },
    )
}
