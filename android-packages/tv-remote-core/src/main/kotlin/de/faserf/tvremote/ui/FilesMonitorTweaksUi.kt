// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.glass.SkeletonListRows
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.R
import de.faserf.tvremote.transport.TvFileEntry

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilesTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
) {
    var selectedFile by remember { mutableStateOf<TvFileEntry?>(null) }
    var pendingDelete by remember { mutableStateOf<TvFileEntry?>(null) }
    val segments = state.currentDir.split("/").filter { it.isNotBlank() }

    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            GlassSurface(
                tier = tier,
                shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius),
                fill = FaserfDarkColors.Surface,
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Cast, contentDescription = null, tint = FaserfEcoAccents.Jellyfin.accent, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.tvr_screen_audio_cast), color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    val casting = state.castState.isCasting
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { callbacks.onToggleCast(!casting, true) },
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            colors = if (casting) {
                                ButtonDefaults.buttonColors(containerColor = FaserfDarkColors.ErrSoft, contentColor = FaserfDarkColors.Err)
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Cast, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(if (casting) R.string.tvr_cast_stop else R.string.tvr_cast_start),
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }
                        OutlinedButton(
                            onClick = callbacks.onUploadFileToTv,
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.tvr_upload), fontSize = 12.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = callbacks.onScreenshot,
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.ScreenshotMonitor, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.tvr_screenshot), fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("Download", "Movies", "Pictures", "Music").forEach { name ->
                    val target = "/sdcard/$name"
                    val active = state.currentDir.equals(target, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                            .background(if (active) FaserfEcoAccents.App.accent else FaserfDarkColors.Surface2)
                            .clickable { callbacks.onBrowseDir(target) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = name,
                            color = if (active) FaserfDarkColors.Text else FaserfDarkColors.TextMuted,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(FaserfDarkColors.Surface, RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "/",
                    color = FaserfEcoAccents.App.accentTextDark,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { callbacks.onBrowseDir("/") }.padding(horizontal = 4.dp),
                )
                segments.forEachIndexed { idx, seg ->
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = FaserfDarkColors.TextSubtle, modifier = Modifier.size(16.dp))
                    val targetPath = "/" + segments.take(idx + 1).joinToString("/")
                    Text(
                        text = seg,
                        color = if (idx == segments.lastIndex) FaserfDarkColors.Text else FaserfDarkColors.TextMuted,
                        fontSize = 12.sp,
                        fontWeight = if (idx == segments.lastIndex) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.clickable { callbacks.onBrowseDir(targetPath) }.padding(horizontal = 4.dp),
                    )
                }
            }
        }

        state.transferProgress?.let { p ->
            item {
                GlassSurface(tier = tier, shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius), fill = FaserfDarkColors.Surface) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(p.path.substringAfterLast("/"), color = FaserfDarkColors.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text("${(p.fraction * 100).toInt()}%", color = FaserfEcoAccents.App.accentTextDark, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius)))
                        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                            TextButton(onClick = callbacks.onCancelTransfer) { Text(stringResource(R.string.tvr_action_cancel)) }
                            TextButton(onClick = callbacks.onUndoTransfer) { Text(stringResource(R.string.tvr_action_undo)) }
                        }
                    }
                }
            }
        }

        if (state.files.isEmpty() && state.isScanning) {
            item { SkeletonListRows(count = 5, rowHeight = 56.dp) }
        } else if (state.files.isEmpty()) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.tvr_empty_files), color = FaserfDarkColors.TextMuted, fontSize = 13.sp)
                }
            }
        }

        items(state.files, key = { it.path }) { entry ->
            val iconTint = fileIconTint(entry)
            GlassSurface(
                modifier = Modifier
                    .fillMaxWidth()
                    .faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.GroupRadius))
                    .clickable {
                        if (entry.isDirectory) callbacks.onBrowseDir(entry.path) else selectedFile = entry
                    },
                tier = tier,
                shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                fill = FaserfDarkColors.Surface2,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.size(38.dp).background(iconTint.copy(alpha = 0.16f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(fileIcon(entry), contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.name, color = FaserfDarkColors.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = if (entry.isDirectory) stringResource(R.string.tvr_file_folder_badge) else formatFileSize(entry.sizeBytes),
                            color = FaserfDarkColors.TextMuted,
                            fontSize = 11.sp,
                        )
                    }
                    if (entry.isDirectory) {
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = FaserfDarkColors.TextSubtle)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(LocalBottomBarInsetDp.current + 12.dp)) }
    }

    selectedFile?.let { file ->
        val isApk = isApkPackageFile(file.name)
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { selectedFile = null },
            sheetState = sheetState,
            containerColor = FaserfDarkColors.Surface,
            shape = RoundedCornerShape(topStart = TvRemoteDesignTokens.SheetRadius, topEnd = TvRemoteDesignTokens.SheetRadius),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(file.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${file.path} • ${formatFileSize(file.sizeBytes)}", color = FaserfDarkColors.TextMuted, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                val lower = file.name.lowercase()
                val isMedia = lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".mov") ||
                    lower.endsWith(".mp3") || lower.endsWith(".flac") || lower.endsWith(".wav")
                if (isApk) {
                    Button(
                        onClick = {
                            selectedFile = null
                            callbacks.onFileClick(file)
                        },
                        shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(Icons.Rounded.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.tvr_action_install_tv), fontWeight = FontWeight.SemiBold)
                    }
                }
                if (isMedia) {
                    Button(
                        onClick = {
                            selectedFile = null
                            callbacks.onOpenMediaOnTv(file, true)
                        },
                        shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(Icons.Rounded.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.tvr_play_media_hub), fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            selectedFile = null
                            callbacks.onOpenMediaOnTv(file, false)
                        },
                        shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                    ) {
                        Text(stringResource(R.string.tvr_open_vlc), fontWeight = FontWeight.SemiBold)
                    }
                }
                OutlinedButton(
                    onClick = {
                        selectedFile = null
                        callbacks.onSaveFileToPhone(file)
                    },
                    shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.tvr_action_save_phone), fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = {
                        selectedFile = null
                        pendingDelete = file
                    },
                    shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                    colors = ButtonDefaults.buttonColors(containerColor = FaserfDarkColors.ErrSoft, contentColor = FaserfDarkColors.Err),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.tvr_action_delete_tv), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    pendingDelete?.let { file ->
        TvRemoteConfirmDialog(
            title = stringResource(R.string.tvr_confirm_delete_title),
            body = stringResource(R.string.tvr_confirm_delete_body, file.name),
            confirmLabel = stringResource(R.string.tvr_action_delete_tv),
            isDestructive = true,
            tier = tier,
            onDismiss = { pendingDelete = null },
            onConfirm = {
                pendingDelete = null
                val escaped = file.path.replace("'", "'\\''")
                callbacks.onRunShell("rm -f '$escaped'", true)
                callbacks.onBrowseDir(state.currentDir)
            },
        )
    }
}

@Composable
internal fun MonitorTabUi(state: TvRemoteUiState, tier: FaserfGlassTier) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TvVitalsExpressiveCard(state = state, tier = tier)
    }
}

private fun isApkPackageFile(name: String): Boolean {
    val lower = name.lowercase()
    return lower.endsWith(".apk") || lower.endsWith(".apks") || lower.endsWith(".apkm") || lower.endsWith(".xapk")
}

private fun fileIcon(entry: TvFileEntry): ImageVector {
    if (entry.isDirectory) return Icons.Rounded.Folder
    val lower = entry.name.lowercase()
    return when {
        isApkPackageFile(lower) -> Icons.Rounded.Android
        lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".mov") -> Icons.Rounded.Movie
        lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp") -> Icons.Rounded.Image
        lower.endsWith(".mp3") || lower.endsWith(".flac") || lower.endsWith(".ogg") || lower.endsWith(".wav") -> Icons.Rounded.AudioFile
        else -> Icons.Rounded.Description
    }
}

private fun fileIconTint(entry: TvFileEntry): Color {
    if (entry.isDirectory) return FaserfEcoAccents.App.accentTextDark
    return when {
        isApkPackageFile(entry.name) -> FaserfDarkColors.Ok
        entry.name.lowercase().endsWith(".mp4") || entry.name.lowercase().endsWith(".mkv") -> FaserfEcoAccents.Jellyfin.accent
        else -> FaserfDarkColors.TextMuted
    }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1_048_576L -> "${"%.1f".format(bytes / 1_048_576.0)} MB"
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}
