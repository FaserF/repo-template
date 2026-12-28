// SPDX-License-Identifier: MIT
package de.faserf.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.ecosystem.platform.PixelHapticsEngine

/**
 * Native inline Home Assistant Assist sheet rendered right inside Universal Search.
 * HA Assist acts as the primary self-hosted voice/command interface (routing to HA, Hermes,
 * OmniRoute) with 1-tap escalation to persistent Hermes Chat for complex topics.
 */
@Composable
fun InlineHaAssistSheetCard(
    visible: Boolean,
    transcript: String,
    replyText: String?,
    isProcessing: Boolean,
    errorText: String?,
    affectedEntities: List<String> = emptyList(),
    ttsEnabled: Boolean = false,
    german: Boolean = true,
    reducedMotion: Boolean = false,
    onToggleTts: () -> Unit = {},
    onContinueHermes: (() -> Unit)? = null,
    onAskGemini: (() -> Unit)? = null,
    onDismiss: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    AnimatedVisibility(
        visible = visible,
        enter = if (reducedMotion) fadeIn(snap()) else fadeIn(FaserfMotion.fastTween()) + expandVertically(),
        exit = if (reducedMotion) fadeOut(snap()) else fadeOut(FaserfMotion.fastTween()) + shrinkVertically(),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(scheme.secondaryContainer.copy(alpha = 0.88f))
                .border(1.dp, scheme.primary.copy(alpha = 0.34f), RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Home, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                Text(
                    text = if (german) "Home Assistant Assist" else "Home Assistant Assist",
                    color = scheme.onSecondaryContainer,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onToggleTts, modifier = Modifier.size(28.dp)) {
                    Icon(
                        if (ttsEnabled) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                        contentDescription = "TTS",
                        tint = scheme.onSecondaryContainer.copy(alpha = 0.78f),
                        modifier = Modifier.size(16.dp),
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = scheme.onSecondaryContainer, modifier = Modifier.size(16.dp))
                }
            }
            if (transcript.isNotBlank()) {
                Text(
                    text = "“$transcript”",
                    color = scheme.onSecondaryContainer.copy(alpha = 0.76f),
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                isProcessing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                    Text(
                        if (german) "Assist verarbeitet…" else "Assist processing…",
                        color = scheme.onSecondaryContainer,
                        fontSize = 12.5.sp,
                    )
                }
                !errorText.isNullOrBlank() -> Text(errorText, color = scheme.error, fontSize = 12.5.sp)
                !replyText.isNullOrBlank() -> Text(replyText, color = scheme.onSecondaryContainer, fontSize = 13.5.sp, lineHeight = 19.sp)
            }
            if (affectedEntities.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    affectedEntities.take(5).forEach { ent ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(scheme.primary.copy(alpha = 0.16f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(ent, color = scheme.onSecondaryContainer, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            if (onContinueHermes != null || onAskGemini != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onContinueHermes != null) {
                        AssistMiniChip(
                            label = if (german) "In Hermes weiterführen" else "Continue in Hermes",
                            icon = { Icon(Icons.Rounded.Chat, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(13.dp)) },
                            onClick = onContinueHermes,
                        )
                    }
                    if (onAskGemini != null) {
                        AssistMiniChip(
                            label = if (german) "Gemini fragen" else "Ask Gemini",
                            icon = { Icon(Icons.Rounded.AutoAwesome, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(13.dp)) },
                            onClick = onAskGemini,
                        )
                    }
                }
            }
        }
    }
}

/** Smart contextual action bar showing ONLY the buttons recommended by [QueryIntentRouter]. */
@Composable
fun SmartContextualActionBar(
    recommendation: SearchActionRecommendation,
    german: Boolean,
    reducedMotion: Boolean = false,
    onHaAssist: () -> Unit,
    onGoogleAi: () -> Unit,
    onGoogleWeb: () -> Unit,
    onGemini: () -> Unit,
    onHermesChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    AnimatedVisibility(
        visible = recommendation.showBar,
        enter = if (reducedMotion) fadeIn(snap()) else fadeIn(FaserfMotion.fastTween()) + expandVertically(),
        exit = if (reducedMotion) fadeOut(snap()) else fadeOut(FaserfMotion.fastTween()) + shrinkVertically(),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            recommendation.allActions.forEachIndexed { idx, action ->
                val isPrimary = idx == 0
                val bg = if (isPrimary) scheme.primaryContainer else scheme.surfaceContainerHigh.copy(alpha = 0.88f)
                val fg = if (isPrimary) scheme.onPrimaryContainer else scheme.onSurface
                val (label, icon, cb) = when (action) {
                    SearchActionKind.HA_ASSIST -> Triple(
                        if (german) "HA Assist" else "HA Assist",
                        Icons.Rounded.Mic,
                        onHaAssist,
                    )
                    SearchActionKind.GOOGLE_AI -> Triple("Google AI", Icons.Rounded.AutoAwesome, onGoogleAi)
                    SearchActionKind.GOOGLE_WEB -> Triple("Web", Icons.Rounded.Search, onGoogleWeb)
                    SearchActionKind.GEMINI -> Triple("Gemini", Icons.Rounded.AutoAwesome, onGemini)
                    SearchActionKind.HERMES_CHAT -> Triple("Hermes", Icons.Rounded.Chat, onHermesChat)
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(bg)
                        .border(0.5.dp, scheme.outlineVariant.copy(alpha = if (isPrimary) 0.45f else 0.25f), RoundedCornerShape(16.dp))
                        .clickable {
                            runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
                            cb()
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(icon, null, tint = fg, modifier = Modifier.size(15.dp))
                    Text(label, color = fg, fontSize = 12.5.sp, fontWeight = if (isPrimary) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun AssistMiniChip(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(scheme.primaryContainer.copy(alpha = 0.85f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        icon()
        Text(label, color = scheme.onPrimaryContainer, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
