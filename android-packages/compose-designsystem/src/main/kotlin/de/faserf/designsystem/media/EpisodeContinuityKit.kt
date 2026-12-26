// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Semantic colors and subtle cover-integrated formatting shared by
 * [EpisodeContinuityBadge] and [EpisodeContinuityCallout].
 */
object EpisodeContinuityPalette {
    val FinaleAccent = Color(0xFFE7B866)
    val NextSeasonAccent = Color(0xFF7DD3FC)
    val FewLeftAccent = Color(0xFF94A3B8)

    fun accentForMilestone(milestoneName: String): Color = when (milestoneName.uppercase()) {
        "SERIES_FINALE", "SEASON_FINALE" -> FinaleAccent
        "NEXT_IS_NEW_SEASON" -> NextSeasonAccent
        "FEW_LEFT_IN_SEASON" -> FewLeftAccent
        else -> NextSeasonAccent
    }

    /**
     * Shortens verbose continuity labels for subtle integration directly onto cover artwork
     * while preserving full context inside player OSD callouts.
     */
    fun compactCoverLabel(milestoneName: String, rawLabel: String): String {
        val trimmed = rawLabel.trim()
        if (trimmed.isEmpty()) return ""
        return when (milestoneName.uppercase()) {
            "NEXT_IS_NEW_SEASON" -> {
                val nextMatch = Regex("""S(\d+)""").find(trimmed)?.groupValues?.getOrNull(1)
                if (nextMatch != null) "Finale · Next S$nextMatch" else "Finale"
            }
            "SEASON_FINALE" -> "Season Finale"
            "SERIES_FINALE" -> if (trimmed.contains("Series", ignoreCase = true)) "Series Finale" else "Last Ep"
            "FEW_LEFT_IN_SEASON" -> {
                val count = Regex("""(\d+)""").find(trimmed)?.groupValues?.getOrNull(1)
                if (count != null) "$count left" else trimmed
            }
            else -> trimmed
        }
    }
}

/**
 * Understated frosted tag integrated cleanly onto Continue Watching cover artwork
 * for `Season Finale`, `Series Finale`, `Last Ep`, `Finale · Next SX`, and remaining-episode cues.
 */
@Composable
fun EpisodeContinuityBadge(
    milestoneName: String,
    label: String,
    compactOnCover: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val displayText = if (compactOnCover) {
        EpisodeContinuityPalette.compactCoverLabel(milestoneName, label)
    } else {
        label.trim()
    }
    if (displayText.isBlank() || milestoneName.equals("NONE", ignoreCase = true)) return
    val accent = EpisodeContinuityPalette.accentForMilestone(milestoneName)
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = displayText,
        color = accent.copy(alpha = if (compactOnCover) 0.88f else 0.96f),
        fontSize = if (compactOnCover) 8.5.sp else 9.5.sp,
        fontWeight = if (compactOnCover) FontWeight.Medium else FontWeight.SemiBold,
        letterSpacing = if (compactOnCover) 0.15.sp else 0.2.sp,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(shape)
            .background(Color(if (compactOnCover) 0x8F070C16 else 0xC20A101E))
            .border(
                width = if (compactOnCover) 0.5.dp else 0.8.dp,
                color = accent.copy(alpha = if (compactOnCover) 0.34f else 0.55f),
                shape = shape,
            )
            .padding(
                horizontal = if (compactOnCover) 5.5.dp else 7.dp,
                vertical = if (compactOnCover) 1.5.dp else 2.dp,
            ),
    )
}

/**
 * Informative callout strip rendered inside the Cinema Player Up-Next banner
 * when transitioning to a new season or reaching a season/series finale.
 */
@Composable
fun EpisodeContinuityCallout(
    milestoneName: String,
    hint: String,
    modifier: Modifier = Modifier,
) {
    if (hint.isBlank() || milestoneName.equals("NONE", ignoreCase = true)) return
    val accent = EpisodeContinuityPalette.accentForMilestone(milestoneName)
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.12f))
            .border(0.6.dp, accent.copy(alpha = 0.38f), shape)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = hint,
            color = accent.copy(alpha = 0.94f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
