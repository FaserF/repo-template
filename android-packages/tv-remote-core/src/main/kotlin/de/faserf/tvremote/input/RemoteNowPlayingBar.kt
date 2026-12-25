// SPDX-License-Identifier: MIT
package de.faserf.tvremote.input

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.R
import de.faserf.tvremote.transport.NowPlayingState
import de.faserf.tvremote.transport.RemoteKey

/**
 * Rich Now Playing card with album-art styled tile, transport controls, and expandable
 * Player ModalBottomSheet with YouTube Search and Media Hub handoff.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    val headline = state.title.ifBlank {
        if (state.appLabel.isNotBlank()) state.appLabel else stringResource(R.string.tvr_nothing_playing)
    }
    val sub = listOf(state.artist, state.appLabel).filter { it.isNotBlank() }.joinToString(" • ")

    GlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .faserfFocus(shape = RoundedCornerShape(28.dp))
            .clickable { expanded = true },
        tier = glassTier,
        shape = RoundedCornerShape(28.dp),
        fill = FaserfDarkColors.Surface2,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                FaserfEcoAccents.Jellyfin.accent.copy(alpha = 0.55f),
                                FaserfEcoAccents.App.accent.copy(alpha = 0.55f),
                            ),
                        ),
                        RoundedCornerShape(16.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Album,
                    contentDescription = null,
                    tint = FaserfDarkColors.Text,
                    modifier = Modifier.size(26.dp),
                )
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = headline,
                    color = FaserfDarkColors.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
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

            IconButton(onClick = { onSendKey(RemoteKey.PREVIOUS) }, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Rounded.SkipPrevious,
                    contentDescription = stringResource(R.string.tvr_action_prev),
                    tint = FaserfDarkColors.TextMuted,
                )
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(FaserfEcoAccents.App.accent, CircleShape)
                    .clickable { onSendKey(RemoteKey.PLAY_PAUSE) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(if (state.isPlaying) R.string.tvr_action_pause else R.string.tvr_action_play),
                    tint = FaserfDarkColors.Text,
                )
            }
            IconButton(onClick = { onSendKey(RemoteKey.NEXT) }, modifier = Modifier.size(34.dp)) {
                Icon(
                    Icons.Rounded.SkipNext,
                    contentDescription = stringResource(R.string.tvr_action_next),
                    tint = FaserfDarkColors.TextMuted,
                )
            }
        }
    }

    if (expanded) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { expanded = false },
            sheetState = sheetState,
            containerColor = FaserfDarkColors.Surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.tvr_now_playing),
                    color = FaserfDarkColors.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .background(
                            Brush.linearGradient(
                                listOf(FaserfEcoAccents.Jellyfin.accent, FaserfEcoAccents.App.accent),
                            ),
                            RoundedCornerShape(28.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Album, contentDescription = null, tint = FaserfDarkColors.Text, modifier = Modifier.size(56.dp))
                }
                Text(
                    text = headline,
                    color = FaserfDarkColors.Text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (sub.isNotBlank()) {
                    Text(sub, color = FaserfDarkColors.TextMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { onSendKey(RemoteKey.PREVIOUS) },
                        modifier = Modifier.size(48.dp).background(FaserfDarkColors.Surface2, CircleShape),
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = stringResource(R.string.tvr_action_prev), tint = FaserfDarkColors.Text)
                    }
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .background(FaserfEcoAccents.App.accent, CircleShape)
                            .clickable { onSendKey(RemoteKey.PLAY_PAUSE) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(if (state.isPlaying) R.string.tvr_action_pause else R.string.tvr_action_play),
                            tint = FaserfDarkColors.Text,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    IconButton(
                        onClick = { onSendKey(RemoteKey.NEXT) },
                        modifier = Modifier.size(48.dp).background(FaserfDarkColors.Surface2, CircleShape),
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = stringResource(R.string.tvr_action_next), tint = FaserfDarkColors.Text)
                    }
                }

                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = {
                        onOpenInMediaHub(state)
                        expanded = false
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.tvr_open_media_hub), fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = {
                        onSearchYouTube(state.title.ifBlank { "music" })
                        expanded = false
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.tvr_search_youtube), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
