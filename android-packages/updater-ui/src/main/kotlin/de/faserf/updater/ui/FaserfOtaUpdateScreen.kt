// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.m3.Markdown
import de.faserf.updater.ui.R

enum class OtaUiPhase {
    Idle,
    Checking,
    Current,
    Available,
    Downloading,
    Verifying,
    Ready,
    Installing,
}

data class OtaUpdateUiModel(
    val currentVersion: String,
    val buildLabel: String = "",
    val phase: OtaUiPhase = OtaUiPhase.Idle,
    val availableVersion: String? = null,
    val downloadSizeLabel: String? = null,
    val progressPercent: Int = 0,
    val statusMessage: String? = null,
    val changelogMarkdown: String? = null,
    val permissionNeeded: Boolean = false,
)

/**
 * Centralized standalone native In-App OTA Updater screen (zero MQTT requirement).
 * - Phone: Dynamic Monet M3 Expressive layout with optional "This Device | Fleet & HA" tab.
 * - TV: Google TV Streamer 2-column D-Pad layout with focusable inverse pills.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FaserfOtaUpdateScreen(
    model: OtaUpdateUiModel,
    onBack: () -> Unit,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenReleasePage: (() -> Unit)? = null,
    fleetTabContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isTv = remember(context) {
        (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType ==
            Configuration.UI_MODE_TYPE_TELEVISION
    }
    var selectedTab by remember { mutableIntStateOf(0) }

    if (isTv) {
        TvOtaUpdateLayout(
            model = model,
            onBack = onBack,
            onCheck = onCheck,
            onDownload = onDownload,
            onInstall = onInstall,
            onCancel = onCancel,
            onRequestPermission = onRequestPermission,
            modifier = modifier,
        )
        return
    }

    val isDark = isSystemInDarkTheme()
    val scheme = remember(isDark, context) {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            isDark -> darkColorScheme()
            else -> lightColorScheme()
        }
    }
    MaterialTheme(colorScheme = scheme) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.update_system_and_updates), fontWeight = FontWeight.Medium) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    ),
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .navigationBarsPadding(),
            ) {
                if (fleetTabContent != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        listOf("This Device", "Fleet & HA").forEachIndexed { idx, label ->
                            val selected = selectedTab == idx
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable { selectedTab = idx },
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
                if (selectedTab == 1 && fleetTabContent != null) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) { fleetTabContent() }
                } else {
                    PhoneOtaContent(
                        model = model,
                        onCheck = onCheck,
                        onDownload = onDownload,
                        onInstall = onInstall,
                        onCancel = onCancel,
                        onRequestPermission = onRequestPermission,
                        onOpenReleasePage = onOpenReleasePage,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneOtaContent(
    model: OtaUpdateUiModel,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenReleasePage: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Icon(
                            imageVector = when {
                                model.permissionNeeded -> Icons.Filled.Warning
                                model.phase == OtaUiPhase.Current -> Icons.Filled.CheckCircle
                                else -> Icons.Filled.Refresh
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (model.phase) {
                                OtaUiPhase.Current -> "Up to date"
                                OtaUiPhase.Available -> "Update v${model.availableVersion.orEmpty()} available"
                                OtaUiPhase.Downloading -> "Downloading… ${model.progressPercent}%"
                                OtaUiPhase.Verifying -> "Verifying SHA-256 & signature…"
                                OtaUiPhase.Ready -> "Ready to install v${model.availableVersion.orEmpty()}"
                                OtaUiPhase.Installing -> "Confirm in Android installer"
                                OtaUiPhase.Checking -> "Checking for updates…"
                                OtaUiPhase.Idle -> "Installed v${model.currentVersion}"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val meta = listOfNotNull(
                            "v${model.currentVersion}",
                            model.buildLabel.takeIf { it.isNotBlank() },
                            model.downloadSizeLabel?.takeIf { model.phase == OtaUiPhase.Available || model.phase == OtaUiPhase.Ready },
                        ).joinToString(" · ")
                        Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (model.phase == OtaUiPhase.Downloading) {
                    LinearProgressIndicator(
                        progress = { (model.progressPercent.coerceIn(0, 100)) / 100f },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                    )
                } else if (model.phase == OtaUiPhase.Checking || model.phase == OtaUiPhase.Verifying) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)))
                }
                if (!model.statusMessage.isNullOrBlank()) {
                    Text(
                        text = model.statusMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (model.permissionNeeded) {
                    OutlinedButton(onClick = onRequestPermission, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.update_allow_app_installs))
                    }
                }
                when (model.phase) {
                    OtaUiPhase.Idle, OtaUiPhase.Current -> Button(onClick = onCheck, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.update_check_for_updates))
                    }
                    OtaUiPhase.Available -> Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
                        Text("Download update${model.downloadSizeLabel?.let { " ($it)" }.orEmpty()}")
                    }
                    OtaUiPhase.Ready -> Button(onClick = onInstall, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.update_install_now))
                    }
                    OtaUiPhase.Checking, OtaUiPhase.Downloading, OtaUiPhase.Verifying, OtaUiPhase.Installing ->
                        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.update_action_cancel)) }
                }
            }
        }

        if (!model.changelogMarkdown.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.update_whats_new_heading), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Markdown(content = model.changelogMarkdown)
                }
            }
        }

        if (onOpenReleasePage != null) {
            TextButton(onClick = onOpenReleasePage, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(R.string.update_view_on_github))
            }
        }
    }
}

@Composable
private fun TvOtaUpdateLayout(
    model: OtaUpdateUiModel,
    onBack: () -> Unit,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(28.dp),
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B0E14))
            .statusBarsPadding()
            .displayCutoutPadding()
            .padding(horizontal = 48.dp, vertical = 36.dp),
    ) {
        Column(modifier = Modifier.width(340.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.update_system_updates_title), fontSize = 28.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE8EAED))
            Text(
                "Installed v${model.currentVersion}${model.buildLabel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()}",
                fontSize = 14.sp,
                color = Color(0xFFAEB4BE),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                model.statusMessage ?: when (model.phase) {
                    OtaUiPhase.Current -> "Up to date"
                    OtaUiPhase.Available -> "Update v${model.availableVersion.orEmpty()} ready to download"
                    OtaUiPhase.Downloading -> "Downloading… ${model.progressPercent}%"
                    OtaUiPhase.Verifying -> "Verifying SHA-256 & signature…"
                    OtaUiPhase.Ready -> "Ready to install"
                    OtaUiPhase.Installing -> "Confirm in Android installer"
                    OtaUiPhase.Checking -> "Checking for updates…"
                    OtaUiPhase.Idle -> "Check directly for signed OTA releases."
                },
                fontSize = 15.sp,
                color = Color(0xFFE8EAED),
            )
            if (model.phase == OtaUiPhase.Downloading) {
                LinearProgressIndicator(progress = { model.progressPercent.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth())
            } else if (model.phase == OtaUiPhase.Checking || model.phase == OtaUiPhase.Verifying) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (model.permissionNeeded) {
                TvOtaPill("Allow app installs", onRequestPermission)
            }
            when (model.phase) {
                OtaUiPhase.Idle, OtaUiPhase.Current -> TvOtaPill("Check for updates", onCheck)
                OtaUiPhase.Available -> TvOtaPill("Download update", onDownload)
                OtaUiPhase.Ready -> TvOtaPill("Install now", onInstall)
                else -> TvOtaPill("Cancel", onCancel)
            }
            TvOtaPill("Back", onBack)
        }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF141820),
            modifier = Modifier.weight(1f).fillMaxSize().border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(24.dp)),
        ) {
            Column(modifier = Modifier.padding(24.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.update_release_notes_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF7DD3FC))
                Spacer(Modifier.height(10.dp))
                if (!model.changelogMarkdown.isNullOrBlank()) {
                    Markdown(content = model.changelogMarkdown)
                } else {
                    Text(stringResource(R.string.update_no_release_notes), color = Color(0xFFAEB4BE), fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun TvOtaPill(label: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(if (focused) Color(0xFFE8EAED) else Color(0x20FFFFFF))
            .border(if (focused) 2.dp else 1.dp, if (focused) Color.White else Color(0x18FFFFFF), RoundedCornerShape(999.dp))
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Text(
            label,
            color = if (focused) Color(0xFF141820) else Color(0xFFE8EAED),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
