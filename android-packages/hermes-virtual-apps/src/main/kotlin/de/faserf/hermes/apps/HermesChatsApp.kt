// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.hermes.apps.R

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.HermesChatAction
import de.faserf.ecosystem.hermes.HermesChatMessage
import de.faserf.ecosystem.hermes.HermesChatThread
import de.faserf.ecosystem.hermes.HermesDomainClient
import de.faserf.ecosystem.hermes.rollbackActionReceipt
import kotlinx.coroutines.launch

/**
 * Formats a thread switcher chip label without duplicating words that already appear
 * in both `badge` and `title` (fixes `"🛡️ Infra Infra & Ops"` -> `"🛡️ Infra & Ops"`).
 */
internal fun formatThreadChipLabel(badge: String, title: String, unreadCount: Int): String {
    val cleanTitle = title.trim()
    val cleanBadge = badge.trim()
    val badgeParts = cleanBadge.split(Regex("\\s+")).filter { it.isNotBlank() }
    val titleLower = cleanTitle.lowercase()
    val dedupedParts = badgeParts.filterIndexed { idx, token ->
        // Always keep leading non-letter emoji/symbol; drop duplicate word prefix matching title.
        if (idx == 0 && token.none { it.isLetterOrDigit() }) return@filterIndexed true
        !titleLower.startsWith(token.lowercase())
    }
    val prefix = if (dedupedParts.isNotEmpty()) "${dedupedParts.joinToString(" ")} " else ""
    val unread = if (unreadCount > 0) " ($unreadCount)" else ""
    return "$prefix$cleanTitle$unread".trim()
}

/** Specialist thread switcher with unified shell, deduplicated badges & modern M3 pill composer. */
@Composable
fun HermesChatsApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val threads = remember { mutableStateListOf<HermesChatThread>().apply { env.client.peekThreads()?.let(::addAll) } }
    val messages = remember { mutableStateListOf<HermesChatMessage>() }
    val expandedDetails = remember { mutableStateMapOf<String, Boolean>() }
    var activeThreadId by remember { mutableStateOf(threads.firstOrNull()?.id ?: "infra") }
    var draft by remember { mutableStateOf("") }
    var voiceActive by remember { mutableStateOf(false) }
    var pendingDestructive by remember { mutableStateOf<Pair<String, HermesChatAction>?>(null) }
    var lastReceiptId by remember { mutableStateOf<String?>(null) }
    var fromCache by remember { mutableStateOf(threads.isNotEmpty()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var statusNote by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    val liveEvents = env.liveEventStream?.events()?.collectAsState(initial = null)?.value
    LaunchedEffect(liveEvents) {
        if (liveEvents != null && env.canLiveSync()) {
            refreshTick++
        }
    }

    pendingDestructive?.let { (messageId, action) ->
        AlertDialog(
            onDismissRequest = { pendingDestructive = null },
            title = { Text(stringResource(R.string.hva_confirm_action)) },
            text = { Text("Execute destructive action '${action.label}'?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDestructive = null
                        scope.launch {
                            val resp = env.client.triggerThreadAction(
                                threadId = activeThreadId,
                                actionId = action.actionId,
                                messageId = messageId,
                                confirmToken = action.confirmToken,
                            )
                            lastReceiptId = resp?.optString("receipt_id")?.takeIf { it.isNotBlank() }
                            statusNote = if (resp != null) "✓ ${action.label}" else "✗ ${action.label}"
                        }
                    },
                ) { Text(stringResource(R.string.hva_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDestructive = null }) { Text(stringResource(R.string.hva_cancel)) }
            },
        )
    }

    val quickPrompts = listOf(
        stringResource(R.string.hva_prompt_fleet),
        stringResource(R.string.hva_prompt_quotas),
        stringResource(R.string.hva_prompt_news),
        stringResource(R.string.hva_prompt_tasks),
    )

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

    val sentLiveMsg = stringResource(R.string.hva_chat_sent_live)
    val queuedOfflineMsg = stringResource(R.string.hva_chat_queued_offline)
    val voiceListeningMsg = stringResource(R.string.hva_chat_voice_listening)
    val voiceCapturedMsg = stringResource(R.string.hva_chat_voice_captured)
    val voiceStoppedMsg = stringResource(R.string.hva_chat_voice_stopped)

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
            statusNote = if (sentLive) sentLiveMsg else queuedOfflineMsg
        }
    }

    val activeThread = threads.firstOrNull { it.id == activeThreadId }

    VirtualAppScaffold(
        title = stringResource(R.string.hva_chats_title),
        subtitle = stringResource(R.string.hva_chats_subtitle),
        env = env,
        modifier = modifier,
        accentColor = Color(0xFF38BDF8),
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
        bottomBarSlot = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = if (env.isTv) 28.dp else 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    items(quickPrompts) { prompt ->
                        AssistChip(
                            onClick = { sendMessage(prompt) },
                            label = { Text(prompt, fontSize = 12.sp) },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)),
                        )
                    }
                }
                if (statusNote.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            statusNote,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f),
                        )
                        val rId = lastReceiptId
                        if (rId != null) {
                            AssistChip(
                                onClick = {
                                    lastReceiptId = null
                                    scope.launch {
                                        val ok = env.client.rollbackActionReceipt(rId)
                                        env.refreshOutboxCount()
                                        statusNote = if (ok) "Rolled back receipt $rId" else "Rollback queued for $rId"
                                    }
                                },
                                label = { Text(stringResource(R.string.hva_undo)) },
                            )
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(modifier = Modifier.weight(1f).padding(vertical = 6.dp)) {
                            if (draft.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.hva_ask_hermes),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                    fontSize = 15.sp,
                                )
                            }
                            BasicTextField(
                                value = draft,
                                onValueChange = { draft = it },
                                maxLines = 4,
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        IconButton(
                            onClick = {
                                voiceActive = !voiceActive
                                if (voiceActive) {
                                    statusNote = voiceListeningMsg
                                    env.onRequestVoiceInput { spoken ->
                                        voiceActive = false
                                        if (spoken.isNotBlank()) draft = spoken
                                        statusNote = if (spoken.isNotBlank()) voiceCapturedMsg else voiceStoppedMsg
                                    }
                                } else {
                                    statusNote = voiceStoppedMsg
                                }
                            },
                            modifier = Modifier.size(40.dp).faserfFocus(CircleShape),
                        ) {
                            Icon(
                                imageVector = if (voiceActive) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                                contentDescription = stringResource(R.string.hva_voice_input),
                                tint = if (voiceActive) FaserfDarkColors.Err else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        val canSend = draft.isNotBlank()
                        IconButton(
                            onClick = { sendMessage(draft) },
                            enabled = canSend,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(
                                    if (canSend) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceContainerHighest,
                                )
                                .faserfFocus(CircleShape),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.hva_send),
                                tint = if (canSend) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        },
    ) {
        if (isRefreshing && messages.isEmpty() && threads.isEmpty()) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache || !env.isOnline) {
            OfflineBanner(stringResource(R.string.hva_offline_cache_notice))
            Spacer(Modifier.height(8.dp))
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            items(threads, key = { it.id }) { thread ->
                FilterChip(
                    selected = thread.id == activeThreadId,
                    onClick = { activeThreadId = thread.id },
                    label = { Text(formatThreadChipLabel(thread.badge, thread.title, thread.unreadCount), maxLines = 1) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)),
                )
            }
        }
        activeThread?.pinnedCard?.takeIf { it.isNotBlank() }?.let { pinned ->
            Spacer(Modifier.height(8.dp))
            AdaptiveCard(glassTier = env.glassTier) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.hva_pinned_status), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    StatusBadge(stringResource(R.string.hva_live), FaserfDarkColors.Ok)
                }
                Spacer(Modifier.height(4.dp))
                SimpleMarkdownTextBlock(pinned)
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (messages.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = stringResource(R.string.hva_chat_empty_title),
                        detail = stringResource(R.string.hva_chat_empty_body),
                    )
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    val isUser = msg.role.equals("user", ignoreCase = true)
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (isUser) stringResource(R.string.hva_chat_you) else msg.role.replaceFirstChar(Char::uppercase),
                                color = if (isUser) MaterialTheme.colorScheme.primary else FaserfDarkColors.Ok,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (msg.occurrenceCount > 1) StatusBadge("×${msg.occurrenceCount}", MaterialTheme.colorScheme.primary)
                                msg.resolvedBy?.takeIf { it.isNotBlank() }?.let { StatusBadge("✓ $it", FaserfDarkColors.Ok) }
                                if (msg.queuedOffline) StatusBadge(stringResource(R.string.hva_queued), FaserfDarkColors.Warn)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        SimpleMarkdownTextBlock(msg.content)
                        if (msg.expandableDetails?.isNotBlank() == true || env.onCopyText != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                msg.expandableDetails?.takeIf { it.isNotBlank() }?.let { details ->
                                    val open = expandedDetails[msg.id] == true
                                    TextButton(onClick = { expandedDetails[msg.id] = !open }) {
                                        Text(stringResource(if (open) R.string.hva_hide_details else R.string.hva_show_details))
                                    }
                                    if (open) SimpleMarkdownTextBlock(details)
                                }
                                env.onCopyText?.let { copy ->
                                    TextButton(onClick = {
                                        copy(msg.content)
                                        statusNote = "Copied message"
                                    }) { Text(stringResource(R.string.hva_copy)) }
                                }
                            }
                        }
                        if (msg.actions.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(msg.actions, key = { "${msg.id}:${it.actionId}" }) { action ->
                                    AssistChip(
                                        onClick = {
                                            if (action.destructive) {
                                                pendingDestructive = msg.id to action
                                            } else {
                                                scope.launch {
                                                    val resp = env.client.triggerThreadAction(
                                                        threadId = activeThreadId,
                                                        actionId = action.actionId,
                                                        messageId = msg.id,
                                                        confirmToken = action.confirmToken,
                                                    )
                                                    lastReceiptId = resp?.optString("receipt_id")?.takeIf { it.isNotBlank() }
                                                    statusNote = if (resp != null) "✓ ${action.label}" else "✗ ${action.label}"
                                                }
                                            }
                                        },
                                        enabled = action.resolvedBy.isNullOrBlank(),
                                        label = {
                                            val suffix = action.resolvedBy?.let { " ($it)" } ?: ""
                                            Text("${action.label}$suffix")
                                        },
                                        modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)),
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
