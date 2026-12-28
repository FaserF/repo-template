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
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.hermes.DailyBriefing
import de.faserf.ecosystem.hermes.NewsArticle
import de.faserf.ecosystem.hermes.addMemoryNote
import de.faserf.ecosystem.hermes.setNewsBookmark
import kotlinx.coroutines.launch

/** Category chips, story cards, clean Reader Mode & Daily AI Briefing with TTS toggle. */
@Composable
fun NewsBriefingsApp(env: HermesVirtualAppEnv, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val categories = listOf("Top", "Tech", "AI", "Finance", "Smart Home", "Saved")
    var selectedCategory by remember { mutableStateOf("Top") }
    var feedback by remember { mutableStateOf("") }
    val cached = remember { env.client.peekNews("") }
    var briefing by remember { mutableStateOf<DailyBriefing?>(cached?.briefing) }
    val articles = remember { mutableStateListOf<NewsArticle>().apply { cached?.articles?.let(::addAll) } }
    var readingArticle by remember { mutableStateOf<NewsArticle?>(null) }
    var ttsPlaying by remember { mutableStateOf(false) }
    var fromCache by remember { mutableStateOf(cached != null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableStateOf(0) }

    LaunchedEffect(selectedCategory, refreshTick) {
        isRefreshing = true
        val catParam = if (selectedCategory == "Top" || selectedCategory == "Saved") "" else selectedCategory
        val res = env.client.getNews(catParam)
        fromCache = res.fromCache
        briefing = res.data.briefing
        articles.clear()
        val list = if (selectedCategory == "Saved") res.data.articles.filter { it.saved } else res.data.articles
        articles.addAll(list)
        isRefreshing = false
    }

    val openArticle = readingArticle
    if (openArticle != null) {
        VirtualAppScaffold(
            title = "Reader Mode",
            subtitle = openArticle.source,
            env = env.copy(onBack = {
                if (ttsPlaying) {
                    ttsPlaying = false
                    env.onSpeakText("", false)
                }
                readingArticle = null
            }),
            modifier = modifier,
        ) {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    AdaptiveCard(glassTier = env.glassTier) {
                        Text(openArticle.title, color = FaserfDarkColors.Text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text("${openArticle.source} · ${openArticle.category} · ${openArticle.publishedAt}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(10.dp))
                        SimpleMarkdownTextBlock(openArticle.body.ifBlank { openArticle.summary.ifBlank { "No extracted article body available." } })
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    ttsPlaying = !ttsPlaying
                                    env.onSpeakText("${openArticle.title}. ${openArticle.summary.ifBlank { openArticle.body }}", ttsPlaying)
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(if (ttsPlaying) "Stop TTS" else "Read Aloud") }
                            if (openArticle.url.isNotBlank()) {
                                OutlinedButton(
                                    onClick = { env.onOpenExternalUrl(openArticle.url, openArticle.title) },
                                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                                ) { Text(stringResource(R.string.hva_open_original)) }
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val ok = env.client.addMemoryNote(
                                            title = openArticle.title,
                                            body = openArticle.summary.ifBlank { openArticle.body.take(400) },
                                            pinned = false,
                                            tags = listOf("news", openArticle.category.lowercase()),
                                        )
                                        env.refreshOutboxCount()
                                        feedback = if (ok) "Saved to Memory" else "Queued Memory note offline"
                                    }
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                            ) { Text(stringResource(R.string.hva_save_to_memory)) }
                        }
                        if (feedback.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(feedback, color = FaserfDarkColors.Info, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        return
    }

    VirtualAppScaffold(
        title = "News & Briefings",
        subtitle = "Personalized feed, Reader & daily AI summary",
        env = env,
        modifier = modifier,
        isRefreshing = isRefreshing,
        onRefresh = { refreshTick++ },
    ) {
        if (isRefreshing && articles.isEmpty() && briefing == null) {
            VirtualAppSkeletonBody(isTv = env.isTv)
            return@VirtualAppScaffold
        }
        if (fromCache) {
            OfflineBanner("Offline snapshot — saved stories remain readable.")
            Spacer(Modifier.height(8.dp))
        }
        AdaptiveChipRow(categories, selectedCategory, onSelect = { selectedCategory = it })
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            briefing?.let { daily ->
                item {
                    AdaptiveCard(glassTier = env.glassTier) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(daily.title, color = FaserfDarkColors.Info, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = {
                                    ttsPlaying = !ttsPlaying
                                    env.onSpeakText("${daily.title}. ${daily.summary}", ttsPlaying)
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                            ) {
                                Icon(if (ttsPlaying) Icons.Filled.Stop else Icons.Filled.RecordVoiceOver, contentDescription = "Toggle briefing TTS", tint = if (ttsPlaying) FaserfDarkColors.Err else FaserfDarkColors.Info)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(daily.summary, color = FaserfDarkColors.Text, style = MaterialTheme.typography.bodyMedium)
                        daily.bulletPoints.forEach { bullet ->
                            Text("• $bullet", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (articles.isEmpty()) {
                item { EmptyStateCard("No stories in '$selectedCategory'", "Pull refresh or pick another category.") }
            } else {
                items(articles, key = { it.id }) { article ->
                    AdaptiveCard(glassTier = env.glassTier, onClick = { readingArticle = article }) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(article.title, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(2.dp))
                                Text("${article.source} · ${article.category}", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                if (article.summary.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(article.summary, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                }
                            }
                            IconButton(
                                onClick = {
                                    val nextSaved = !article.saved
                                    val idx = articles.indexOfFirst { it.id == article.id }
                                    if (idx >= 0) articles[idx] = article.copy(saved = nextSaved)
                                    scope.launch {
                                        env.client.setNewsBookmark(
                                            articleId = article.id,
                                            saved = nextSaved,
                                            title = article.title,
                                            url = article.url,
                                        )
                                        env.refreshOutboxCount()
                                        feedback = if (nextSaved) "Bookmarked '${article.title}'" else "Removed bookmark"
                                    }
                                },
                                modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                            ) {
                                Icon(if (article.saved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, contentDescription = "Save article", tint = FaserfDarkColors.Info)
                            }
                        }
                    }
                }
            }
        }
    }
}
