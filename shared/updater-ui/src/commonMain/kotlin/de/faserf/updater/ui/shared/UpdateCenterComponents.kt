// SPDX-License-Identifier: MIT
package de.faserf.updater.ui.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdatePolicyRules
import de.faserf.updater.UpdateRowItem

/**
 * Shared D-Pad/keyboard focus modifier with crisp 10-foot ring and subtle scale elevation.
 * Adds zero GPU border/layer overhead when unfocused on touch devices.
 */
fun Modifier.updateFocusRing(
    enabled: Boolean,
    shape: Shape = RoundedCornerShape(18.dp),
    accent: Color? = null,
    scaleOnFocus: Float = 1.03f,
    ringWidth: Dp = 2.5.dp,
): Modifier = if (!enabled) {
    this
} else {
    composed {
        var focused by remember { mutableStateOf(false) }
        val scheme = MaterialTheme.colorScheme
        val ringColor = accent ?: scheme.primary
        val scale by animateFloatAsState(if (focused) scaleOnFocus else 1f, label = "upd_focus_scale")
        this
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .then(
                if (focused) {
                    Modifier
                        .zIndex(2f)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .border(ringWidth, ringColor, shape)
                } else {
                    Modifier
                },
            )
    }
}

@Composable
fun UpdateSectionSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth().border(1.dp, borderColor, shape),
        shape = shape,
        color = containerColor,
        tonalElevation = 2.dp,
    ) {
        Column(content = content)
    }
}

@Composable
fun UpdatePillBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun ChannelPillBadge(channel: UpdateChannel, isGerman: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when (channel) {
        UpdateChannel.STABLE -> scheme.secondaryContainer to scheme.onSecondaryContainer
        UpdateChannel.BETA -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        UpdateChannel.DEV -> scheme.errorContainer to scheme.onErrorContainer
    }
    UpdatePillBadge(
        text = UpdatePolicyRules.channelLabel(channel, isGerman).uppercase(),
        containerColor = bg,
        contentColor = fg,
        modifier = modifier,
    )
}

@Composable
fun CollapsibleUpdateSection(
    title: String,
    subtitle: String? = null,
    badgeText: String? = null,
    expanded: Boolean,
    onToggle: () -> Unit,
    isTv: Boolean,
    modifier: Modifier = Modifier,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val scheme = MaterialTheme.colorScheme
    val headerBg by animateColorAsState(
        if (expanded) scheme.surfaceContainerHighest.copy(alpha = 0.55f) else Color.Transparent,
        label = "collapsible_bg",
    )
    UpdateSectionSurface(modifier = modifier, shape = shape) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(headerBg)
                .updateFocusRing(enabled = isTv, shape = shape)
                .clickable(onClick = onToggle)
                .onPreviewKeyEvent { ev ->
                    if (isTv && ev.type == KeyEventType.KeyUp &&
                        (ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter)
                    ) {
                        onToggle()
                        true
                    } else {
                        false
                    }
                }
                .padding(horizontal = 20.dp, vertical = if (isTv) 18.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = title,
                        style = if (isTv) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!badgeText.isNullOrBlank()) {
                        UpdatePillBadge(
                            text = badgeText,
                            containerColor = scheme.primaryContainer,
                            contentColor = scheme.onPrimaryContainer,
                        )
                    }
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (headerAction != null) {
                headerAction()
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 18.dp, top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@Composable
fun UpdateItemRowCard(
    item: UpdateRowItem,
    isTv: Boolean,
    isGerman: Boolean,
    onAction: () -> Unit,
    onCancel: (() -> Unit)? = null,
    onSkip: (() -> Unit)? = null,
    onClearSkip: (() -> Unit)? = null,
    onOpenUrl: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    val versionLine = buildString {
        if (item.installedVersion.isNotBlank()) append("v${item.installedVersion.removePrefix("v")}")
        if (item.hasUpdate && item.latestVersion.isNotBlank()) {
            if (isNotEmpty()) append(" → ")
            append("v${item.latestVersion.removePrefix("v")}")
        }
        if (item.sourceLabel.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append(item.sourceLabel)
        }
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (!item.isDetected) Modifier.graphicsLayer { alpha = 0.62f } else Modifier),
        shape = shape,
        color = scheme.surfaceContainerLowest.copy(alpha = 0.72f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (isTv) 14.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            item.error != null -> scheme.errorContainer
                            item.hasUpdate && !item.isSkipped -> scheme.primaryContainer
                            else -> scheme.surfaceContainerHighest
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (item.isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = when {
                            item.error != null -> Icons.Rounded.ErrorOutline
                            item.isSkipped -> Icons.Rounded.SkipNext
                            item.hasUpdate -> Icons.Rounded.Download
                            item.isDetected -> Icons.Rounded.CheckCircle
                            else -> Icons.Rounded.SystemUpdate
                        },
                        contentDescription = null,
                        tint = when {
                            item.error != null -> scheme.onErrorContainer
                            item.hasUpdate && !item.isSkipped -> scheme.onPrimaryContainer
                            else -> scheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = item.error?.let { it } ?: versionLine.ifBlank { item.subtitle }
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.error != null) scheme.error else scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (item.isBusy && onCancel != null) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.updateFocusRing(isTv, CircleShape),
                ) { Text(if (isGerman) "Abbrechen" else "Cancel") }
            } else if (item.isSkipped && onClearSkip != null) {
                TextButton(
                    onClick = onClearSkip,
                    modifier = Modifier.updateFocusRing(isTv, CircleShape),
                ) { Text(if (isGerman) "Wieder anzeigen" else "Restore") }
            } else if (item.hasUpdate && item.isDetected) {
                if (item.supportsSkip && onSkip != null && !isTv) {
                    TextButton(onClick = onSkip) { Text(if (isGerman) "Überspringen" else "Skip") }
                }
                Button(
                    onClick = onAction,
                    modifier = Modifier.updateFocusRing(isTv, CircleShape),
                ) { Text(if (isGerman) "Aktualisieren" else "Update") }
            } else if (item.supportsOpenUrl && onOpenUrl != null) {
                OutlinedButton(
                    onClick = onOpenUrl,
                    modifier = Modifier.updateFocusRing(isTv, CircleShape),
                ) { Text(if (isGerman) "Öffnen" else "Open") }
            }
        }
    }
}

fun formatUpdateBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> "${((bytes / gb) * 10).toInt() / 10.0} GB"
        bytes >= mb -> "${((bytes / mb) * 10).toInt() / 10.0} MB"
        bytes >= kb -> "${(bytes / kb).toInt()} KB"
        else -> "$bytes B"
    }
}

fun formatEtaSeconds(seconds: Long?, isGerman: Boolean): String? {
    if (seconds == null || seconds <= 0L) return null
    val mins = seconds / 60L
    val rem = seconds % 60L
    return when {
        mins >= 60L -> "${mins / 60L}h ${mins % 60L}m"
        mins > 0L -> if (isGerman) "ca. ${mins} Min." else "~${mins}m ${rem}s"
        else -> if (isGerman) "ca. ${seconds} Sek." else "~${seconds}s"
    }
}
