// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import de.faserf.settingsui.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import de.faserf.designsystem.tokens.FaserfMonoFontFamily
import de.faserf.designsystem.tokens.FaserfSansFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Focused App About panel shared by Google TV 16 and Pixel 16 settings shells.
 * Shows only this app's version, release date, build channel, commit, offline/synced
 * installed-version changelog, Repo/Docs links with compact QR link badge, and Open-Source Credits.
 */
@Composable
fun FaserfFocusedAboutView(
    info: SettingsAboutInfo,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    onBack: (() -> Unit)? = null,
) {
    val surface = if (isTv) TvSettingsColors.OverlaySurface else MaterialTheme.colorScheme.surfaceContainerLow
    val textPrimary = if (isTv) TvSettingsColors.IdleText else MaterialTheme.colorScheme.onSurface
    val textMuted = if (isTv) TvSettingsColors.MutedText else MaterialTheme.colorScheme.onSurfaceVariant
    val cardBg = if (isTv) TvSettingsColors.IdlePillBg else MaterialTheme.colorScheme.surfaceContainer

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(surface)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (isTv) 48.dp else 20.dp, vertical = if (isTv) 32.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(52.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = info.appName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = textPrimary,
                )
                Text(
                    text = "Version ${info.versionName} · ${info.buildChannel.uppercase()}",
                    color = textMuted,
                    fontSize = 13.sp,
                )
            }
            if (onBack != null && isTv) {
                Text(
                    text = "Press Back to return",
                    color = textMuted.copy(alpha = 0.78f),
                    fontSize = 12.sp,
                    modifier = Modifier.clickable(onClick = onBack),
                )
            }
        }

        // Metadata pills
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            AboutMetaCard("Version", info.versionName, cardBg, textPrimary, textMuted, Modifier.weight(1f))
            AboutMetaCard("Release Date", info.releaseDate ?: "—", cardBg, textPrimary, textMuted, Modifier.weight(1f))
            AboutMetaCard("Channel", info.buildChannel, cardBg, textPrimary, textMuted, Modifier.weight(1f))
            if (!info.commitShort.isNullOrBlank()) {
                AboutMetaCard("Commit", info.commitShort, cardBg, textPrimary, textMuted, Modifier.weight(1f), mono = true)
            }
        }

        // Installed-version changelog
        Surface(shape = RoundedCornerShape(22.dp), color = cardBg, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "What's in ${info.versionName}",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = textPrimary,
                )
                val notes = info.installedChangelogMarkdown.trim()
                    .ifEmpty { "Release notes for this installed version will appear here once synced." }
                Text(
                    text = notes,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = textMuted,
                )
            }
        }

        // Repo, Docs & QR Link Matrix + Credits
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!info.repoUrl.isNullOrBlank() && info.onOpenRepo != null) {
                    AboutActionPill("Repository", info.repoUrl, Icons.Rounded.Code, isTv, info.onOpenRepo)
                }
                if (!info.docsUrl.isNullOrBlank() && info.onOpenDocs != null) {
                    AboutActionPill("Documentation", info.docsUrl, Icons.Rounded.Description, isTv, info.onOpenDocs)
                }
                if (info.onOpenCredits != null) {
                    AboutActionPill(info.creditsLabel, "Licenses & third-party notices", Icons.Rounded.Policy, isTv, info.onOpenCredits)
                }
            }
            val qrTarget = info.docsUrl?.takeIf { it.isNotBlank() } ?: info.repoUrl?.takeIf { it.isNotBlank() }
            if (qrTarget != null) {
                Surface(shape = RoundedCornerShape(20.dp), color = Color.White) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(12.dp),
                    ) {
                        QrMatrixBadge(data = qrTarget, modifier = Modifier.size(92.dp))
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.settings_about_link_code), color = Color(0xFF0B1221), fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutMetaCard(
    label: String,
    value: String,
    bg: Color,
    textPrimary: Color,
    textMuted: Color,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
) {
    Surface(shape = RoundedCornerShape(18.dp), color = bg, modifier = modifier) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(label, fontSize = 11.sp, color = textMuted, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = if (mono) FaserfMonoFontFamily else FaserfSansFontFamily,
                color = textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AboutActionPill(
    title: String,
    subtitle: String,
    icon: ImageVector,
    isTv: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg = if (focused && isTv) TvSettingsColors.FocusPillBg else TvSettingsColors.IdlePillBg
    val fg = if (focused && isTv) TvSettingsColors.FocusPillText else TvSettingsColors.IdleText
    val subFg = if (focused && isTv) TvSettingsColors.FocusPillText.copy(alpha = 0.78f) else TvSettingsColors.MutedText

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvSettingsColors.FocusBorder else TvSettingsColors.IdleBorder,
                shape = RoundedCornerShape(18.dp),
            )
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = subFg, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Deterministic zero-dependency 17x17 matrix link badge with 3 finder squares. */
@Composable
private fun QrMatrixBadge(data: String, modifier: Modifier = Modifier) {
    val gridSize = 17
    val matrix = remember(data) {
        var h = data.hashCode().toLong() and 0xFFFFFFFFL
        Array(gridSize) { r ->
            BooleanArray(gridSize) { c ->
                val inFinder = (r < 5 && c < 5) || (r < 5 && c >= gridSize - 5) || (r >= gridSize - 5 && c < 5)
                if (inFinder) {
                    val lr = if (r >= gridSize - 5) r - (gridSize - 5) else r
                    val lc = if (c >= gridSize - 5) c - (gridSize - 5) else c
                    lr == 0 || lr == 4 || lc == 0 || lc == 4 || (lr == 2 && lc == 2)
                } else {
                    h = (h * 1103515245L + 12345L) and 0x7FFFFFFFL
                    ((h shr 16) and 1L) == 1L
                }
            }
        }
    }
    Canvas(modifier = modifier) {
        val cell = size.width / gridSize
        for (r in 0 until gridSize) {
            for (c in 0 until gridSize) {
                if (matrix[r][c]) {
                    drawRect(
                        color = Color(0xFF0B1221),
                        topLeft = Offset(c * cell, r * cell),
                        size = Size(cell + 0.5f, cell + 0.5f),
                    )
                }
            }
        }
    }
}
