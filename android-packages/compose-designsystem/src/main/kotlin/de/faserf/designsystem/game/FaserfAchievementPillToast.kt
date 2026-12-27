// SPDX-License-Identifier: MIT
package de.faserf.designsystem.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

enum class FaserfToastKind(val glyph: String, val accent: Color) {
    ACHIEVEMENT("🏆", Color(0xFFF59E0B)),
    QUEST("🎯", Color(0xFF38BDF8)),
    LEVEL_UP("⭐", Color(0xFFA78BFA)),
    ELO("📈", Color(0xFF34D399)),
}

data class FaserfCareerToast(
    val id: String,
    val kind: FaserfToastKind,
    val title: String,
    val subtitle: String = "",
    val xpReward: Int = 0,
)

/** Google Play Games-style slide-down pill toast overlay for cross-app rewards. */
@Composable
fun FaserfAchievementPillToast(
    toast: FaserfCareerToast?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    autoHideMs: Long = 4_200L,
) {
    LaunchedEffect(toast?.id) {
        if (toast != null && autoHideMs > 0L) {
            delay(autoHideMs)
            onDismiss()
        }
    }
    Box(
        modifier = modifier.fillMaxWidth().padding(top = 18.dp, start = 16.dp, end = 16.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visible = toast != null,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
        ) {
            val active = toast ?: return@AnimatedVisibility
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xEE0B0E18),
                border = BorderStroke(1.dp, active.kind.accent.copy(alpha = 0.55f)),
                shadowElevation = 12.dp,
                modifier = Modifier.clickable { onDismiss() },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(active.kind.accent.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(active.kind.glyph, fontSize = 16.sp)
                    }
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = active.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (active.subtitle.isNotBlank()) {
                            Text(
                                text = active.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFCBD5E1),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (active.xpReward > 0) {
                        Text(
                            text = "+${active.xpReward} XP",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF6EE7B7),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0x2E10B981))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}
