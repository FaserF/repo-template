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
 * Semantic colors shared by [EpisodeContinuityBadge] and [EpisodeContinuityCallout].
 */
object EpisodeContinuityPalette {
    val FinaleAccent = Color(0xFFF59E0B)
    val NextSeasonAccent = Color(0xFF38BDF8)
    val FewLeftAccent = Color(0xFF94A3B8)

    fun accentForMilestone(milestoneName: String): Color = when (milestoneName.uppercase()) {
        "SERIES_FINALE", "SEASON_FINALE" -> FinaleAccent
        "NEXT_IS_NEW_SEASON" -> NextSeasonAccent
        "FEW_LEFT_IN_SEASON" -> FewLeftAccent
        else -> NextSeasonAccent
    }
}

/**
 * Compact pill badge rendered on Continue Watching cards and Player OSD headers
 * for `Season Finale`, `Series Finale / Last Episode`, `Next: Season X`, and remaining-episode cues.
 */
@Composable
fun EpisodeContinuityBadge(
    milestoneName: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    if (label.isBlank() || milestoneName.equals("NONE", ignoreCase = true)) return
    val accent = EpisodeContinuityPalette.accentForMilestone(milestoneName)
    val shape = RoundedCornerShape(999.dp)
    Text(
        text = label,
        color = accent,
        fontSize = 9.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.2.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(shape)
            .background(Color(0xD90A101E))
            .border(0.8.dp, accent.copy(alpha = 0.65f), shape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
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
            .background(accent.copy(alpha = 0.14f))
            .border(0.8.dp, accent.copy(alpha = 0.45f), shape)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = hint,
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
