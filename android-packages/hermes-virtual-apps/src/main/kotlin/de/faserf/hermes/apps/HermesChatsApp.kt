// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.hermes.apps.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.HermesChatMessage
import de.faserf.ecosystem.hermes.HermesChatThread
import de.faserf.ecosystem.hermes.HermesDomainClient
import kotlinx.coroutines.launch

/** Specialist thread switcher with pinned live status, expandable details & inline action chips. */
@Composable
fun HermesChatsApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val threads = remember { mutableStateListOf<HermesChatThread>().apply { env.client.peekThreads()?.let(::addAll) } }
    val messages = remember { mutableStateListOf<HermesChatMessage>() }
    val expandedDetails = remember { mutableStateMapOf<String, Boolean>() }
    var activeThreadId by remember { mutableStateOf(threads.firstOrNull()?.id ?: "infra") }
    var draft by remember { mutableStateOf("") }
    var voiceActive by remember { mutableStateOf(false) }
    var fromCache by remember { mutableStateOf(threads.isNotEmpty()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var statusNote by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    val quickPrompts = remember {
        listOf("Fleet-Status prüfen", "AGY-Quoten checken", "Tages-News zusammenfassen", "Offene Tasks zeigen")
    }

    LaunchedEffect(refreshTick) {
        isRefreshing = true
        val tRes = env.client.getThreads()
        fromCache = tRes.fromCache
        threads.clear()
        val loaded = if (tRes.data.isNotEmpty()) tRes.data else HermesDomainClient.canonicalFallbackThreads()
        threads.addAll(loaded)
        if (threads.none { it.id == activeThreadId }) activeThreadId = threads.first().id
        val mRes = env.client.getThreadMessages(activeThreadId)
        messages.clear()
        messages.addAll(mRes.data)
        if (mRes.fromCache) fromCache = true
        isRefreshing = false
    }

    LaunchedEffect(activeThreadId) {
        val mRes = env.client.getThreadMessages(activeThreadId)
        messages.clear()
        messages.addAll(mRes.data)
    }

    fun sendMessage(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        draft = ""
        val tempId = "local_${System.currentTimeMillis()}"
        scope.launch {
            val sentLive = env.client.sendChatQueued(activeThreadId, clean)
            messages.add(
                HermesChatMessage(
                    id = tempId,
                    threadId = activeThreadId,
                    role = "user",
                    content = clean,
                    createdAtMs = System.currentTimeMillis(),
                    queuedOffline = !sentLive,
                ),
            )
            env.refreshOutboxCount()
            statusNote = if (sentLive) "An Thread '$activeThreadId' gesendet" else "Offline eingereiht (Synchronisation folgt)"
        }
    }

    val activeThread = threads.firstOrNull { it.id == activeThreadId }

    VirtualAppScaffold(
        title = "Chats",
        subtitle = "Topic-Threads synchron mit Hermes Hub",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (isRefreshing && messages.isEmpty() && threads.isEmpty()) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache || !env.isOnline) {
            OfflineBanner("Offline-Cache aktiv — ausgehende Nachrichten landen in der Outbox.")
            Spacer(Modifier.height(8.dp))
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            items(threads, key = { it.id }) { thread ->
                FilterChip(
                    selected = thread.id == activeThreadId,
                    onClick = { activeThreadId = thread.id },
                    label = {
                        val badgePrefix = if (thread.badge.isNotBlank()) "${thread.badge} " else ""
                        val unread = if (thread.unreadCount > 0) " (${thread.unreadCount})" else ""
                        Text("$badgePrefix${thread.title}$unread")
                    },
                    modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                )
            }
        }
        activeThread?.pinnedCard?.takeIf { it.isNotBlank() }?.let { pinned ->
            Spacer(Modifier.height(8.dp))
            AdaptiveCard(glassTier = env.glassTier) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.hva_pinned_status), color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    StatusBadge("Live", FaserfDarkColors.Ok)
                }
                Spacer(Modifier.height(4.dp))
                SimpleMarkdownTextBlock(pinned)
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (messages.isEmpty()) {
                item {
                    EmptyStateCard("Noch keine Nachrichten", "Schreibe eine Nachricht oder wähle einen Schnellbefehl.")
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    val isUser = msg.role.equals("user", ignoreCase = true)
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (isUser) "Du" else msg.role.replaceFirstChar(Char::uppercase), color = if (isUser) FaserfDarkColors.Info else FaserfDarkColors.Ok, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (msg.occurrenceCount > 1) StatusBadge("×${msg.occurrenceCount}", FaserfDarkColors.Info)
                                msg.resolvedBy?.takeIf { it.isNotBlank() }?.let { StatusBadge("Erledigt: $it", FaserfDarkColors.Ok) }
                                if (msg.queuedOffline) StatusBadge("Offline-Queue", FaserfDarkColors.Warn)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        SimpleMarkdownTextBlock(msg.content)
                        msg.expandableDetails?.takeIf { it.isNotBlank() }?.let { details ->
                            val open = expandedDetails[msg.id] == true
                            TextButton(onClick = { expandedDetails[msg.id] = !open }) {
                                Text(if (open) "Details ausblenden" else "Details anzeigen")
                            }
                            if (open) SimpleMarkdownTextBlock(details)
                        }
                        if (msg.actions.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(msg.actions, key = { "${msg.id}:${it.actionId}" }) { action ->
                                    AssistChip(
                                        onClick = {
                                            scope.launch {
                                                val resp = env.client.triggerThreadAction(
                                                    threadId = activeThreadId,
                                                    actionId = action.actionId,
                                                    messageId = msg.id,
                                                    confirmToken = action.confirmToken,
                                                )
                                                statusNote = if (resp != null) "Aktion '${action.label}' ausgeführt" else "Aktion '${action.label}' nicht erreichbar"
                                            }
                                        },
                                        enabled = action.resolvedBy.isNullOrBlank(),
                                        label = {
                                            val suffix = action.resolvedBy?.let { " ($it)" } ?: ""
                                            Text("${action.label}$suffix")
                                        },
                                        modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            items(quickPrompts) { prompt ->
                AssistChip(onClick = { sendMessage(prompt) }, label = { Text(prompt) }, modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)))
            }
        }
        if (statusNote.isNotBlank()) {
            Text(statusNote, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(stringResource(R.string.hva_ask_hermes)) },
                singleLine = false,
                maxLines = 3,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    voiceActive = !voiceActive
                    if (voiceActive) {
                        statusNote = "Spracheingabe aktiv…"
                        env.onRequestVoiceInput { spoken ->
                            voiceActive = false
                            if (spoken.isNotBlank()) draft = spoken
                            statusNote = if (spoken.isNotBlank()) "Sprache übernommen" else "Spracheingabe abgebrochen"
                        }
                    } else {
                        statusNote = "Spracheingabe gestoppt"
                    }
                },
                modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
            ) {
                Icon(if (voiceActive) Icons.Filled.MicOff else Icons.Filled.Mic, contentDescription = "Spracheingabe", tint = if (voiceActive) FaserfDarkColors.Err else FaserfDarkColors.Text)
            }
            IconButton(onClick = { sendMessage(draft) }, enabled = draft.isNotBlank(), modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp))) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Senden", tint = FaserfDarkColors.Info)
            }
        }
    }
}
