// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PwaManagerScreen(
    onClose: () -> Unit,
    onLaunchPwa: (InstalledPwa) -> Unit,
    modifier: Modifier = Modifier,
    bottomContentPadding: Dp = 16.dp,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val apps by PwaRegistryStore.apps.collectAsState()
    val notificationCounts by PwaNotificationCounts.counts.collectAsState()

    var urlInput by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<PwaManifestMetadata?>(null) }
    var isWorking by remember { mutableStateOf(false) }
    var refreshingId by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pendingUninstall by remember { mutableStateOf<InstalledPwa?>(null) }

    LaunchedEffect(Unit) { PwaRegistryStore.ensureLoaded(context) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Web Apps (PWA)", fontWeight = FontWeight.SemiBold)
                        Text(
                            "${apps.size} installed",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                InstallPwaCard(
                    urlInput = urlInput,
                    onUrlChange = { urlInput = it; errorMessage = null },
                    isWorking = isWorking,
                    preview = preview,
                    statusMessage = statusMessage,
                    errorMessage = errorMessage,
                    onPreview = {
                        if (urlInput.isBlank()) {
                            errorMessage = "Enter a website URL first."
                            return@InstallPwaCard
                        }
                        isWorking = true
                        errorMessage = null
                        statusMessage = null
                        scope.launch {
                            runCatching { PwaManifestFetcher.fetchManifestPreview(urlInput) }
                                .onSuccess { preview = it }
                                .onFailure { errorMessage = it.message ?: "Failed to load manifest." }
                            isWorking = false
                        }
                    },
                    onInstall = {
                        val targetUrl = preview?.startUrl ?: urlInput
                        if (targetUrl.isBlank()) return@InstallPwaCard
                        isWorking = true
                        errorMessage = null
                        scope.launch {
                            runCatching { PwaManifestFetcher.fetchAndInstall(context, targetUrl) }
                                .onSuccess { installed ->
                                    statusMessage = "Installed ${installed.name} v${installed.version}"
                                    preview = null
                                    urlInput = ""
                                }
                                .onFailure { errorMessage = it.message ?: "Install failed." }
                            isWorking = false
                        }
                    },
                )
            }

            if (apps.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Language,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp),
                            )
                            Text("No Web Apps installed yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Paste any URL above to fetch its manifest and install it as a native-feeling app.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            items(apps, key = { it.id }) { pwa ->
                InstalledPwaCard(
                    pwa = pwa,
                    badgeCount = notificationCounts[pwa.id] ?: 0,
                    isRefreshing = refreshingId == pwa.id,
                    onOpen = { onLaunchPwa(pwa) },
                    onPin = {
                        val ok = PwaRegistryStore.requestPinShortcut(context, pwa)
                        statusMessage = if (ok) "Pin request sent for ${pwa.shortName}" else "Launcher does not support pinned shortcuts."
                    },
                    onRefresh = {
                        refreshingId = pwa.id
                        scope.launch {
                            runCatching { PwaRegistryStore.checkForUpdate(context, pwa.id) }
                                .onSuccess { updated ->
                                    statusMessage = updated?.let { "Refreshed ${it.shortName} (v${it.version})" }
                                }
                                .onFailure { errorMessage = it.message ?: "Update check failed." }
                            refreshingId = null
                        }
                    },
                    onToggleNotifications = {
                        PwaRegistryStore.update(context, pwa.copy(notificationsEnabled = !pwa.notificationsEnabled))
                    },
                    onToggleMedia = {
                        PwaRegistryStore.update(context, pwa.copy(mediaBridgeEnabled = !pwa.mediaBridgeEnabled))
                    },
                    onClearData = {
                        PwaRegistryStore.clearPwaData(context, pwa)
                        statusMessage = "Cleared cached data for ${pwa.shortName}"
                    },
                    onUninstall = { pendingUninstall = pwa },
                )
            }
        }
    }

    pendingUninstall?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { Text("Uninstall ${target.name}?") },
            text = { Text("Removes the app entry and its cached icon from this launcher.") },
            confirmButton = {
                TextButton(onClick = {
                    PwaRegistryStore.uninstall(context, target.id)
                    pendingUninstall = null
                    statusMessage = "Removed ${target.shortName}"
                }) { Text("Uninstall") }
            },
            dismissButton = {
                TextButton(onClick = { pendingUninstall = null }) { Text("Cancel") }
            },
        )
    }
}
