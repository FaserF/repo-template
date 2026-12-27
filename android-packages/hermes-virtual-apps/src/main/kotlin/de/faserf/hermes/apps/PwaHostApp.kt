// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.hermes.apps.R
import androidx.compose.ui.res.stringResource
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.HermesEndpoints
import de.faserf.ecosystem.hermes.HermesMiniAppId
import de.faserf.ecosystem.hermes.PwaAppEntry
import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Self-hosted Web/HA Panel registry with CustomTabs launcher, embedded WebView & 1-tap Pin Shortcut. */
@Composable
fun PwaHostApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cached = remember { env.client.peekPwaApps() }
    val apps = remember { mutableStateListOf<PwaAppEntry>().apply { cached?.let(::addAll) } }
    var embeddedApp by remember { mutableStateOf<PwaAppEntry?>(null) }
    var newTitle by remember { mutableStateOf("") }
    var newUrl by remember { mutableStateOf("") }
    var fromCache by remember { mutableStateOf(cached != null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    LaunchedEffect(refreshTick) {
        isRefreshing = true
        val res = env.client.getPwaApps()
        fromCache = res.fromCache
        apps.clear(); apps.addAll(res.data)
        isRefreshing = false
    }

    val activeWeb = embeddedApp
    if (activeWeb != null) {
        VirtualAppScaffold(
            title = activeWeb.title,
            subtitle = activeWeb.url,
            env = env.copy(onBack = { embeddedApp = null }),
            modifier = modifier,
        ) {
            val webSlot = env.webSurfaceSlot
            if (webSlot != null) {
                webSlot(activeWeb.url, activeWeb.title)
            } else {
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = WebViewClient()
                            loadUrl(activeWeb.url)
                        }
                    },
                    update = { view -> if (view.url != activeWeb.url) view.loadUrl(activeWeb.url) },
                    onRelease = { view ->
                        view.stopLoading()
                        view.destroy()
                    },
                )
            }
        }
        return
    }

    fun launchCustomTab(app: PwaAppEntry) {
        runCatching {
            val intent = CustomTabsIntent.Builder().setShowTitle(true).build()
            intent.launchUrl(context, Uri.parse(app.url))
        }.onFailure { err ->
            FaserfLogger.w("PwaHost", "CustomTabs fallback to callback for ${app.id}", err)
            env.onOpenExternalUrl(app.url, app.title)
        }
    }

    VirtualAppScaffold(
        title = "Web & PWA",
        subtitle = "Self-hosted panels, CustomTabs & pinned shortcuts",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (isRefreshing && apps.isEmpty()) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache) {
            OfflineBanner("Offline cache — previously synced panels stay listed.")
            Spacer(Modifier.height(8.dp))
        }
        AdaptiveCard(glassTier = env.glassTier) {
            Text(stringResource(R.string.hva_register_panel), color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = newTitle, onValueChange = { newTitle = it }, placeholder = { Text(stringResource(R.string.hva_panel_title)) }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = newUrl, onValueChange = { newUrl = it }, placeholder = { Text(stringResource(R.string.hva_url_hint)) }, modifier = Modifier.weight(1.4f), singleLine = true)
            }
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    val url = newUrl.trim()
                    val title = newTitle.trim().ifBlank { "Web Panel" }
                    if (!url.startsWith("https://") && !url.startsWith("http://")) {
                        feedback = "Enter a valid http:// or https:// URL"
                        return@Button
                    }
                    val entry = PwaAppEntry("pwa_${System.currentTimeMillis()}", title, url, "panel", "Custom panel", pinned = false)
                    apps.add(0, entry)
                    scope.launch {
                        val payload = JSONObject().put("action", "register_pwa").put("title", title).put("url", url)
                        val resp = env.client.hub.postJson(HermesEndpoints.PWA_APPS, payload)
                        if (resp == null) {
                            env.client.enqueueMutation(HermesMiniAppId.SETTINGS, payload)
                            env.refreshOutboxCount()
                            feedback = "Registered '$title' (queued offline)"
                        } else {
                            feedback = "Registered '$title'"
                        }
                    }
                    newTitle = ""; newUrl = ""
                },
                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
            ) { Text(stringResource(R.string.hva_add_panel)) }
        }
        if (feedback.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (apps.isEmpty()) {
                item { EmptyStateCard("No web panels registered", "Add a self-hosted web or Home Assistant panel above.") }
            } else {
                items(apps, key = { it.id }) { app ->
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                Text("${app.category.uppercase()} · ${app.url}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                            IconButton(
                                onClick = {
                                    env.onPinShortcut(app.id, app.title, app.url)
                                    val idx = apps.indexOfFirst { it.id == app.id }
                                    if (idx >= 0) apps[idx] = app.copy(pinned = true)
                                    feedback = "Pinned shortcut for '${app.title}'"
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) {
                                Icon(Icons.Filled.PushPin, contentDescription = "Pin Shortcut", tint = if (app.pinned) FaserfDarkColors.Ok else FaserfDarkColors.TextMuted)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { if (env.isTv) embeddedApp = app else launchCustomTab(app) },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(if (env.isTv) "Open WebView" else "Open Tab") }
                            OutlinedButton(
                                onClick = { embeddedApp = app },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_embed)) }
                        }
                    }
                }
            }
        }
    }
}
