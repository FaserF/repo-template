// SPDX-License-Identifier: MIT
package de.faserf.tvremote.input

import de.faserf.tvremote.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.transport.NowPlayingState
import de.faserf.tvremote.transport.RemoteKey

/**
 * Live Now Playing bottom strip + expandable Player sheet with Search YouTube and Open in Media Hub.
 */
@Composable
fun RemoteNowPlayingBar(
    state: NowPlayingState,
    glassTier: FaserfGlassTier,
    onSendKey: (RemoteKey) -> Unit,
    onSearchYouTube: (String) -> Unit,
    onOpenInMediaHub: (NowPlayingState) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val headline = state.title.ifBlank { if (state.appLabel.isNotBlank()) state.appLabel else "Nothing playing on TV" }
    val sub = listOf(state.artist, state.appLabel).filter { it.isNotBlank() }.joinToString(" • ")

    GlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .faserfFocus(shape = RoundedCornerShape(16.dp))
            .clickable { expanded = true },
        tier = glassTier,
        shape = RoundedCornerShape(16.dp),
        fill = FaserfDarkColors.Surface2.copy(alpha = 0.92f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = headline,
                    color = FaserfDarkColors.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        color = FaserfDarkColors.TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TextButton(onClick = { onSendKey(RemoteKey.PLAY_PAUSE) }) {
                Text(if (state.isPlaying) "Pause" else "Play", color = FaserfEcoAccents.App.accentTextDark)
            }
            TextButton(onClick = { onSendKey(RemoteKey.NEXT) }) {
                Text(stringResource(R.string.tvr_action_next), color = FaserfDarkColors.TextMuted)
            }
        }
    }

    if (expanded) {
        Dialog(onDismissRequest = { expanded = false }) {
            GlassSurface(
                tier = glassTier,
                shape = RoundedCornerShape(22.dp),
                fill = FaserfDarkColors.Surface,
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(stringResource(R.string.tvr_now_playing), color = FaserfDarkColors.TextMuted, fontSize = 12.sp)
                    Text(headline, color = FaserfDarkColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (sub.isNotBlank()) {
                        Text(sub, color = FaserfDarkColors.TextMuted, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onSendKey(RemoteKey.PREVIOUS) }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.tvr_action_prev))
                        }
                        Button(onClick = { onSendKey(RemoteKey.PLAY_PAUSE) }, modifier = Modifier.weight(1f)) {
                            Text(if (state.isPlaying) "Pause" else "Play")
                        }
                        OutlinedButton(onClick = { onSendKey(RemoteKey.NEXT) }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.tvr_action_next))
                        }
                    }
                    Button(
                        onClick = {
                            onOpenInMediaHub(state)
                            expanded = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.tvr_open_media_hub))
                    }
                    OutlinedButton(
                        onClick = {
                            onSearchYouTube(state.title.ifBlank { "music" })
                            expanded = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.tvr_search_youtube))
                    }
                    TextButton(onClick = { expanded = false }, modifier = Modifier.align(Alignment.End)) {
                        Text(stringResource(R.string.tvr_action_close))
                    }
                }
            }
        }
    }
}
