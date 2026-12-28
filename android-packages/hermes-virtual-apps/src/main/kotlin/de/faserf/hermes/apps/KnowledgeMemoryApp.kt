// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.hermes.apps.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import de.faserf.ecosystem.hermes.ActionReceipt
import de.faserf.ecosystem.hermes.MemoryEntry
import de.faserf.ecosystem.hermes.OpenWikiPage
import de.faserf.ecosystem.hermes.addMemoryNote
import de.faserf.ecosystem.hermes.getOpenWikiPages
import de.faserf.ecosystem.hermes.rollbackActionReceipt
import de.faserf.ecosystem.hermes.setMemoryNotePinned
import de.faserf.ecosystem.hermes.synthesizeOpenWiki
import kotlinx.coroutines.launch

/** 4-tab Knowledge hub: Search & Notes, Pinned, OpenWiki, and Action Receipts with Undo / Rollback. */
@Composable
fun KnowledgeMemoryApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var noteTitle by remember { mutableStateOf("") }
    var noteBody by remember { mutableStateOf("") }
    var wikiRepo by remember { mutableStateOf("") }
    val entries = remember { mutableStateListOf<MemoryEntry>() }
    val wikiPages = remember { mutableStateListOf<OpenWikiPage>() }
    val receipts = remember { mutableStateListOf<ActionReceipt>() }
    var fromCache by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }

    LaunchedEffect(refreshTick) {
        val res = env.client.searchMemory(query)
        val wikiRes = env.client.getOpenWikiPages()
        fromCache = res.fromCache && wikiRes.fromCache
        entries.clear(); entries.addAll(res.data.entries)
        receipts.clear(); receipts.addAll(res.data.receipts)
        wikiPages.clear(); wikiPages.addAll(wikiRes.data)
    }

    VirtualAppScaffold(
        title = "Knowledge",
        subtitle = "Hybrid RAG memory, OpenWiki & action receipts",
        env = env,
        modifier = modifier,
        onRefresh = { refreshTick++ },
    ) {
        if (fromCache) {
            OfflineBanner("Offline cache — new notes queue safely into the outbox.")
            Spacer(Modifier.height(8.dp))
        }
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.hva_search)) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.hva_pinned)) })
            Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text(stringResource(R.string.hva_openwiki)) })
            Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text(stringResource(R.string.hva_receipts)) })
        }
        Spacer(Modifier.height(8.dp))
        if (feedback.isNotBlank()) {
            Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(6.dp))
        }
        when (tab) {
            0 -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text(stringResource(R.string.hva_search_rag_hint)) }, modifier = Modifier.weight(1f), singleLine = true)
                    Button(
                        onClick = {
                            scope.launch {
                                val res = env.client.searchMemory(query)
                                fromCache = res.fromCache
                                entries.clear(); entries.addAll(res.data.entries)
                                receipts.clear(); receipts.addAll(res.data.receipts)
                                feedback = "Found ${entries.size} matching memory entries"
                            }
                        },
                        modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                    ) { Text(stringResource(R.string.hva_search)) }
                }
                Spacer(Modifier.height(8.dp))
                AdaptiveCard(glassTier = env.glassTier) {
                    Text(stringResource(R.string.hva_add_note), color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = noteTitle, onValueChange = { noteTitle = it }, placeholder = { Text(stringResource(R.string.hva_note_title)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = noteBody, onValueChange = { noteBody = it }, placeholder = { Text(stringResource(R.string.hva_durable_fact_hint)) }, modifier = Modifier.weight(1f), maxLines = 2)
                        Button(
                            onClick = {
                                val t = noteTitle.trim().ifBlank { "Note" }
                                val b = noteBody.trim()
                                if (b.isEmpty()) return@Button
                                val item = MemoryEntry("local_${System.currentTimeMillis()}", t, b, 1f, pinned = true, tags = listOf("note"))
                                entries.add(0, item)
                                scope.launch {
                                    val live = env.client.addMemoryNote(title = t, body = b, pinned = true, tags = listOf("note"))
                                    env.refreshOutboxCount()
                                    feedback = if (live) "Saved note '$t'" else "Saved note '$t' (queued offline)"
                                }
                                noteTitle = ""; noteBody = ""
                            },
                            enabled = noteBody.isNotBlank(),
                            modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                        ) { Text(stringResource(R.string.hva_save)) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (entries.isEmpty()) {
                        item { EmptyStateCard("No memory matches", "Try a search query or save a new note above.") }
                    } else {
                        items(entries, key = { it.id }) { entry ->
                            MemoryCard(entry = entry, env = env, onTogglePin = {
                                val next = !entry.pinned
                                val idx = entries.indexOfFirst { it.id == entry.id }
                                if (idx >= 0) entries[idx] = entry.copy(pinned = next)
                                scope.launch {
                                    env.client.setMemoryNotePinned(entry.id, next)
                                    env.refreshOutboxCount()
                                }
                            })
                        }
                    }
                }
            }
            1 -> {
                val pinnedList = entries.filter { it.pinned }
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pinnedList.isEmpty()) {
                        item { EmptyStateCard("No pinned memories", "Pin important notes from the Search tab.") }
                    } else {
                        items(pinnedList, key = { it.id }) { entry ->
                            MemoryCard(entry = entry, env = env, onTogglePin = {
                                val idx = entries.indexOfFirst { it.id == entry.id }
                                if (idx >= 0) entries[idx] = entry.copy(pinned = false)
                            })
                        }
                    }
                }
            }
            2 -> LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    AdaptiveCard(glassTier = env.glassTier) {
                        Text(stringResource(R.string.hva_openwiki_kb), color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = wikiRepo, onValueChange = { wikiRepo = it }, placeholder = { Text(stringResource(R.string.hva_repo_slug_hint)) }, modifier = Modifier.weight(1f), singleLine = true)
                            Button(
                                onClick = {
                                    val r = wikiRepo.trim()
                                    if (r.isEmpty()) return@Button
                                    wikiRepo = ""
                                    scope.launch {
                                        val ok = env.client.synthesizeOpenWiki(r)
                                        env.refreshOutboxCount()
                                        feedback = if (ok) "Synthesizing wiki for $r" else "Queued wiki synthesis for $r"
                                        refreshTick++
                                    }
                                },
                                enabled = wikiRepo.isNotBlank(),
                            ) { Text(stringResource(R.string.hva_synthesize)) }
                        }
                    }
                }
                if (wikiPages.isEmpty()) {
                    item { EmptyStateCard("No OpenWiki pages yet", "Synthesize a repository wiki above or pull refresh.") }
                } else {
                    items(wikiPages, key = { it.repo }) { page ->
                        AdaptiveCard(glassTier = env.glassTier) {
                            Text(page.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                            Text("${page.repo} · ${page.updatedAt.ifBlank { "synced" }}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                            Spacer(Modifier.height(4.dp))
                            SimpleMarkdownTextBlock(page.summary.ifBlank { page.markdown.take(280) })
                        }
                    }
                }
            }
            else -> LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (receipts.isEmpty()) {
                    item { EmptyStateCard("No action receipts", "Autonomous Hermes actions and rollbacks appear here.") }
                } else {
                    items(receipts, key = { it.id }) { rec ->
                        AdaptiveCard(glassTier = env.glassTier) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(rec.action, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                    Text(rec.timestamp.ifBlank { "recorded" }, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                }
                                StatusBadge(rec.status.uppercase(), healthColor(rec.status))
                            }
                            if (rec.reversible) {
                                Spacer(Modifier.height(6.dp))
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val ok = env.client.rollbackActionReceipt(rec.id)
                                            env.refreshOutboxCount()
                                            feedback = if (ok) "Rolled back '${rec.action}'" else "Rollback queued for '${rec.action}'"
                                        }
                                    },
                                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                ) { Text(stringResource(R.string.hva_rollback)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryCard(entry: MemoryEntry, env: HermesVirtualAppEnv, onTogglePin: () -> Unit) {
    AdaptiveCard(glassTier = env.glassTier) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(entry.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                Text(entry.content, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
                Text("Score ${(entry.score * 100).toInt()}%${if (entry.tags.isNotEmpty()) " · ${entry.tags.joinToString(", ")}" else ""}", color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelSmall)
            }
            IconButton(onClick = onTogglePin, modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp))) {
                Icon(if (entry.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, contentDescription = "Pin memory", tint = if (entry.pinned) FaserfDarkColors.Warn else FaserfDarkColors.TextMuted)
            }
        }
    }
}
