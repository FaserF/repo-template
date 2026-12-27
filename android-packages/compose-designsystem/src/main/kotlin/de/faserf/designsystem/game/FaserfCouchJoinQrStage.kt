// SPDX-License-Identifier: MIT
package de.faserf.designsystem.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.R
import androidx.compose.ui.unit.sp

data class FaserfCouchSeatChip(
    val id: String,
    val name: String,
    val emoji: String = "🎮",
    val isVip: Boolean = false,
)

/** Jackbox-style big-screen TV/Desktop room join card with pure-JVM vector QR code. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FaserfCouchJoinQrStage(
    roomCode: String,
    joinUrl: String,
    modifier: Modifier = Modifier,
    title: String = "Join on Your Phone",
    subtitle: String = "Scan QR to claim a seat or play natively in the app",
    seats: List<FaserfCouchSeatChip> = emptyList(),
    compact: Boolean = false,
    onRotateLink: (() -> Unit)? = null,
    onStartGame: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = Color(0xFF131126),
        border = BorderStroke(1.dp, Color(0x38A78BFA)),
    ) {
        Row(
            modifier = Modifier.padding(if (compact) 12.dp else 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp),
        ) {
            FaserfQrCodeCanvas(payload = joinUrl.ifBlank { roomCode }, size = if (compact) 100.dp else 172.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
            ) {
                Text(
                    text = title.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFC4B5FD),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                )
                Text(
                    text = roomCode,
                    fontFamily = FontFamily.Monospace,
                    fontSize = if (compact) 26.sp else 40.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 6.sp,
                    color = Color.White,
                )
                if (!compact) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFCBD5E1),
                    )
                }
                if (seats.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        seats.forEach { seat ->
                            Text(
                                text = "${seat.emoji} ${seat.name}${if (seat.isVip) " ★" else ""}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (seat.isVip) Color(0xFFFDE68A) else Color.White,
                                modifier = Modifier
                                    .background(Color(0x28FFFFFF), RoundedCornerShape(999.dp))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                if (onStartGame != null || onRotateLink != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (onStartGame != null) {
                            Button(onClick = onStartGame) { Text(stringResource(R.string.ds_couch_start)) }
                        }
                        if (onRotateLink != null) {
                            OutlinedButton(onClick = onRotateLink) { Text(stringResource(R.string.ds_couch_rotate_link)) }
                        }
                    }
                }
            }
        }
    }
}
