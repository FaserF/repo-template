// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.automation.AutomationPermissionId
import de.faserf.automation.PermissionCategory
import de.faserf.automation.PermissionHealthItem
import de.faserf.automation.PermissionsHealthInspector
import de.faserf.automation.PermissionsHealthSnapshot
import de.faserf.designsystem.dpad.faserfFocus
import java.util.Locale

/**
 * Unified adaptive Permission Matrix shared by Initial Setup, Permission Health Center,
 * and App Updated flows on both Android TV (D-Pad first) and Android Mobile (M3 Expressive).
 */
@Composable
fun FaserfPermissionMatrix(
    snapshot: PermissionsHealthSnapshot,
    packageName: String,
    isTv: Boolean,
    onGrant: (AutomationPermissionId) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    onAutoGrantAll: (() -> Unit)? = null,
    autoGrantBusy: Boolean = false,
    statusMessage: String = "",
    newPermissionIds: Set<AutomationPermissionId> = emptySet(),
    accessibilityComponent: String = "",
    notificationListenerComponent: String = "",
) {
    val locale = LocalConfiguration.current.locales.get(0) ?: Locale.ROOT
    val isDe = remember(locale) { locale.language.equals("de", ignoreCase = true) }
    var selectedCategory by remember { mutableStateOf<PermissionCategory?>(null) }

    val presentCategories = remember(snapshot) {
        PermissionCategory.entries.filter { cat -> snapshot.items.any { it.id.category == cat } }
    }
    val visibleItems = remember(snapshot, selectedCategory, newPermissionIds) {
        val base = if (selectedCategory == null) snapshot.items else snapshot.items.filter { it.id.category == selectedCategory }
        base.sortedWith(
            compareBy<PermissionHealthItem>(
                { it.granted },
                { it.id.isOptional },
                { it.id !in newPermissionIds },
                { !it.id.isEssential },
            ),
        )
    }
    val progress = if (snapshot.totalCount == 0) 1f else snapshot.grantedCount.toFloat() / snapshot.totalCount

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = if (isTv) Color(0x551E293B) else MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.size(48.dp),
                    strokeWidth = 5.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.perm_matrix_status_fmt, snapshot.grantedCount, snapshot.totalCount),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isTv) Color.White else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        when {
                            snapshot.allHealthy -> stringResource(R.string.perm_matrix_all_ready)
                            snapshot.requiredHealthy -> stringResource(R.string.perm_matrix_optional_only_hint)
                            else -> stringResource(R.string.perm_matrix_missing_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isTv) Color(0xFFCBD5E1) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (statusMessage.isNotBlank()) {
                        val isError = listOf("0/", "denied", "abgelehnt", "not active", "nicht aktiv").any { statusMessage.contains(it, ignoreCase = true) }
                        val fg = if (isError) Color(0xFFFCA5A5) else Color(0xFF7DD3FC)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(if (isError) Color(0x2AEF4444) else Color(0x2438BDF8))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Icon(if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.Info, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
                            Text(statusMessage, style = MaterialTheme.typography.bodySmall, color = if (isError) Color(0xFFFECACA) else if (isTv) Color(0xFFBAE6FD) else MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                TextButton(
                    onClick = onRefresh,
                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.perm_matrix_refresh),
                        tint = if (isTv) Color.White else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        if (onAutoGrantAll != null && !snapshot.allHealthy) {
            Button(
                onClick = onAutoGrantAll,
                enabled = !autoGrantBusy,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .let { if (isTv) it.faserfFocus(RoundedCornerShape(16.dp)) else it },
            ) {
                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    if (autoGrantBusy) stringResource(R.string.perm_matrix_auto_granting)
                    else stringResource(R.string.perm_matrix_auto_grant),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                val missingAll = snapshot.requiredMissingCount
                val labelAll = if (missingAll > 0) "${stringResource(R.string.perm_matrix_filter_all)} ($missingAll)"
                else stringResource(R.string.perm_matrix_filter_all)
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text(labelAll) },
                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(10.dp)) else Modifier,
                )
            }
            items(presentCategories, key = { it.name }) { cat ->
                val missing = snapshot.items.count { it.id.category == cat && !it.granted && !it.id.isOptional }
                val baseLabel = if (isDe) cat.labelDe else cat.label
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(if (missing > 0) "$baseLabel ($missing)" else baseLabel) },
                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(10.dp)) else Modifier,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            items(visibleItems, key = { it.id.name }) { item ->
                FaserfPermissionGuideCard(
                    item = item,
                    packageName = packageName,
                    isTv = isTv,
                    onGrant = { onGrant(item.id) },
                    isNewlyRequired = item.id in newPermissionIds,
                    accessibilityComponent = accessibilityComponent,
                    notificationListenerComponent = notificationListenerComponent,
                )
            }
        }
    }
}

/**
 * Expandable permission card showing live status, Why-Needed summary, direct Grant button,
 * form-factor-specific How-To-Grant steps, Android 13–18 Restricted Settings tip, and ADB command.
 */
@Composable
fun FaserfPermissionGuideCard(
    item: PermissionHealthItem,
    packageName: String,
    isTv: Boolean,
    onGrant: () -> Unit,
    modifier: Modifier = Modifier,
    isNewlyRequired: Boolean = false,
    initiallyExpanded: Boolean = false,
    accessibilityComponent: String = "",
    notificationListenerComponent: String = "",
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val locale = LocalConfiguration.current.locales.get(0) ?: Locale.ROOT
    val isDe = remember(locale) { locale.language.equals("de", ignoreCase = true) }
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    var copied by remember { mutableStateOf(false) }

    val title = if (isDe) item.id.titleDe else item.id.title
    val why = (if (isDe) item.id.whyNeededDe else item.id.whyNeeded).ifBlank { item.detail }
    val howTo = if (isTv) {
        if (isDe) item.id.howToGrantTvDe else item.id.howToGrantTvEn
    } else {
        if (isDe) item.id.howToGrantPhoneDe else item.id.howToGrantPhoneEn
    }
    val adbCmd = remember(item.id, packageName, accessibilityComponent, notificationListenerComponent) {
        PermissionsHealthInspector.buildSingleAdbCommand(
            id = item.id,
            packageName = packageName,
            accessibilityServiceComponent = accessibilityComponent,
            notificationListenerComponent = notificationListenerComponent,
        )
    }

    val cardColor = when {
        isTv && item.granted -> Color(0x3310B981)
        isTv -> Color(0x521E293B)
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val borderColor = when {
        item.granted -> Color(0x4434D399)
        isNewlyRequired -> Color(0x9938BDF8)
        else -> Color(0x28FFFFFF)
    }
    val textColor = if (isTv) Color.White else MaterialTheme.colorScheme.onSurface
    val subTextColor = if (isTv) Color(0xFFCBD5E1) else MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cardColor,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(18.dp)),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val isOptionalMissing = !item.granted && item.id.isOptional
                Icon(
                    imageVector = when {
                        item.granted -> Icons.Rounded.CheckCircle
                        isOptionalMissing -> Icons.Rounded.Info
                        else -> Icons.Rounded.ErrorOutline
                    },
                    contentDescription = null,
                    tint = when {
                        item.granted -> Color(0xFF34D399)
                        isOptionalMissing -> if (isTv) Color(0xFF94A3B8) else MaterialTheme.colorScheme.onSurfaceVariant
                        isTv -> Color(0xFFFCA5A5)
                        else -> MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = textColor)
                        if (isNewlyRequired) {
                            PermissionBadgePill(stringResource(R.string.perm_matrix_badge_new), Color(0xFF38BDF8))
                        } else if (item.id.isEssential && !item.granted) {
                            PermissionBadgePill(stringResource(R.string.perm_matrix_badge_essential), Color(0xFFFBBF24))
                        } else if (isOptionalMissing) {
                            PermissionBadgePill(stringResource(R.string.perm_matrix_badge_optional), Color(0xFF94A3B8))
                        }
                    }
                    if (why.isNotBlank()) {
                        Text(why, style = MaterialTheme.typography.bodySmall, color = subTextColor, lineHeight = 16.sp)
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (!item.granted) {
                    TextButton(
                        onClick = onGrant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0x3338BDF8))
                            .let { if (isTv) it.faserfFocus(RoundedCornerShape(12.dp)) else it },
                    ) {
                        val ctaLabel = when (item.id) {
                            AutomationPermissionId.DEVICE_ADMIN -> if (isDe) "Admin aktivieren" else "Activate Admin"
                            AutomationPermissionId.SHIZUKU_BRIDGE -> {
                                val needsAuth = item.detail.contains("Authorize", ignoreCase = true) ||
                                    item.detail.contains("freigeben", ignoreCase = true)
                                when {
                                    needsAuth && isDe -> "Shizuku freigeben"
                                    needsAuth -> "Authorize Shizuku"
                                    isDe -> "Shizuku öffnen"
                                    else -> "Open Shizuku"
                                }
                            }
                            AutomationPermissionId.ROOT_SHELL -> if (isDe) "Root prüfen" else "Check Root"
                            AutomationPermissionId.WRITE_SECURE_SETTINGS -> if (isDe) "Per Shizuku/ADB" else "Auto-Grant / ADB"
                            else -> stringResource(R.string.perm_matrix_grant_now)
                        }
                        Text(
                            ctaLabel,
                            color = if (isTv) Color(0xFF7DD3FC) else MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                        )
                        Icon(
                            Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = if (isTv) Color(0xFF7DD3FC) else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 4.dp).size(14.dp),
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.perm_matrix_badge_active),
                        color = Color(0xFF34D399),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .let { if (isTv) it.faserfFocus(RoundedCornerShape(10.dp)) else it }
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Text(
                        stringResource(R.string.perm_matrix_how_to),
                        color = subTextColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Icon(
                        if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = subTextColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isTv) Color(0x440F172A) else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
                        .padding(12.dp),
                ) {
                    Text(howTo, style = MaterialTheme.typography.bodySmall, color = textColor, lineHeight = 17.sp)

                    if (item.id.requiresRestrictedSettingsUnlock) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x28FBBF24))
                                .padding(9.dp),
                        ) {
                            Icon(Icons.Rounded.Info, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(16.dp))
                            Text(
                                stringResource(R.string.perm_matrix_restricted_tip),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isTv) Color(0xFFFEF3C7) else MaterialTheme.colorScheme.onSurface,
                                lineHeight = 15.sp,
                            )
                        }
                    }

                    if (!adbCmd.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x66020617))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Rounded.Terminal, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(15.dp))
                            Text(
                                adbCmd,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = Color(0xFFE2E8F0),
                                modifier = Modifier.weight(1f),
                            )
                            if (!isTv) {
                                TextButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("adb", adbCmd))
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        copied = true
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color(0xFF7DD3FC))
                                    Text(
                                        if (copied) stringResource(R.string.perm_matrix_adb_copied)
                                        else stringResource(R.string.perm_matrix_adb_copy),
                                        fontSize = 11.sp,
                                        color = Color(0xFF7DD3FC),
                                        modifier = Modifier.padding(start = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionBadgePill(label: String, color: Color) {
    Text(
        text = label,
        color = color,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.2f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}
