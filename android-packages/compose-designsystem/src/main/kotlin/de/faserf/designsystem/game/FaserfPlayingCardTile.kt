// SPDX-License-Identifier: MIT
package de.faserf.designsystem.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus

enum class CardDeckFamily { ELEMENTAL, FRENCH, BAVARIAN, PHASE10 }

/** Tactile playing card composable supporting Elemental, French, Bavarian & Phase 10 decks. */
@Composable
fun FaserfPlayingCardTile(
    suitLabel: String,
    rankLabel: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    faceDown: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    width: Dp = 54.dp,
    height: Dp = 76.dp,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(10.dp)
    val border = when {
        selected -> BorderStroke(2.dp, Color(0xFFFBBF24))
        faceDown -> BorderStroke(1.dp, Color(0x44A78BFA))
        else -> BorderStroke(1.5.dp, accentColor.copy(alpha = 0.72f))
    }
    val clickMod = if (onClick != null && enabled) {
        Modifier.faserfFocus(shape).clickable(onClick = onClick)
    } else {
        Modifier
    }
    Surface(
        modifier = modifier
            .width(width)
            .height(height)
            .then(clickMod),
        shape = shape,
        color = if (faceDown) Color(0xFF1E1B4B) else Color(0xFFF8FAFC),
        border = border,
        shadowElevation = if (selected) 8.dp else 3.dp,
    ) {
        if (faceDown) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF312E81), Color(0xFF1E1B4B), Color(0xFF4C1D95)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text("◆", color = Color(0xFFC4B5FD), fontSize = 20.sp)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 5.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = rankLabel,
                    color = accentColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                )
                Box(modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(
                        text = suitLabel,
                        color = accentColor,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = rankLabel,
                    color = accentColor.copy(alpha = 0.65f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        }
    }
}
