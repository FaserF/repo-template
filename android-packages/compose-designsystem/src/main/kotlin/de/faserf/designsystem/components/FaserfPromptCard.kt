// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled

/**
 * Centralized Liquid Glass AI / voice prompt card built on [FaserfGlassSearchBar].
 * Keeps the input strictly single-line with embedded trailing Mic and Send icon buttons,
 * optional tonal quick-action pills below, and an optional response message slot.
 */
@Composable
fun FaserfPromptCard(
    title: String,
    prompt: String,
    onPromptChange: (String) -> Unit,
    placeholder: String,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    titleIcon: ImageVector = Icons.Rounded.AutoAwesome,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    isListening: Boolean = false,
    isLoading: Boolean = false,
    onVoice: (() -> Unit)? = null,
    voiceContentDescription: String = "Voice input",
    submitContentDescription: String = "Send",
    responseText: String = "",
    responseColor: Color = MaterialTheme.colorScheme.secondary,
    quickActions: (@Composable RowScope.() -> Unit)? = null,
) {
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val containerColor = when {
        isDark && isOled -> Color(0xFF0B0F17)
        isDark -> Color(0xB8141A26)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (isDark) Color.White.copy(alpha = 0.12f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val canSubmit = prompt.isNotBlank() && !isLoading

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = titleIcon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    color = accentColor,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            FaserfGlassSearchBar(
                query = prompt,
                onQueryChange = onPromptChange,
                onSubmit = { if (canSubmit) onSubmit() },
                placeholder = placeholder,
                isLoading = isLoading,
                accentColor = accentColor,
                leadingIcon = {
                    Icon(
                        imageVector = titleIcon,
                        contentDescription = null,
                        tint = accentColor.copy(alpha = 0.8f),
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingActions = {
                    if (onVoice != null) {
                        IconButton(
                            onClick = onVoice,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = voiceContentDescription,
                                tint = if (isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = onSubmit,
                        enabled = canSubmit,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = submitContentDescription,
                            tint = if (canSubmit) accentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                },
            )

            if (quickActions != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = quickActions,
                )
            }

            if (responseText.isNotBlank()) {
                Text(
                    text = responseText,
                    color = responseColor,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }
        }
    }
}

/**
 * Compact status pill + trailing action header for virtual app screens, avoiding
 * duplicate CTAs and cramped multi-line button wrapping.
 */
@Composable
fun FaserfStatusActionHeader(
    statusText: String,
    modifier: Modifier = Modifier,
    leadingDotColor: Color? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val isDark = LocalFaserfIsDark.current
    val pillBg = if (isDark) Color.White.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceContainerHigh
    val pillBorder = if (isDark) Color.White.copy(alpha = 0.10f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = pillBg,
            border = BorderStroke(1.dp, pillBorder),
            modifier = Modifier.weight(1f, fill = false),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (leadingDotColor != null) {
                    Surface(
                        modifier = Modifier.size(7.dp),
                        shape = RoundedCornerShape(999.dp),
                        color = leadingDotColor,
                        content = {},
                    )
                }
                Text(
                    text = statusText,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (actions != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 10.dp),
                content = actions,
            )
        }
    }
}
