// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.designsystem.R
import de.faserf.designsystem.dpad.faserfFocus

data class FaserfDeepLinkPreviewUiModel(
    val title: String,
    val subtitle: String = "",
    val badgeLabel: String = "",
    val rawUrl: String = "",
    val isLoading: Boolean = false,
    val isSessionInvite: Boolean = false,
    val isCollection: Boolean = false,
    val trackCount: Int = 1,
    val errorMessage: String = "",
)

/**
 * Shared Phone & TV D-Pad-ready preview modal for Spotify / YouTube Music / Jam invite links.
 * Never auto-plays audio; callers bind explicit Play / Shuffle / Queue / Join Session actions.
 */
@Composable
fun FaserfDeepLinkPreviewModal(
    model: FaserfDeepLinkPreviewUiModel,
    isTv: Boolean,
    artworkSlot: (@Composable () -> Unit)? = null,
    onPlayNow: () -> Unit,
    onPlayNextOrShuffle: () -> Unit,
    onAddToQueue: () -> Unit,
    onJoinSession: () -> Unit,
    onOpenSecondary: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF50F172A))
                .navigationBarsPadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (model.isSessionInvite) "Session Invite" else "Open Music Link",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(50), accent = Color.White) else it },
                ) {
                    Icon(Icons.Rounded.Close, "Close", tint = Color.White)
                }
            }

            if (model.isLoading) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Column {
                        Text(stringResource(R.string.ds_deeplink_resolving), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(model.rawUrl, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                return@Column
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (artworkSlot != null) {
                    Box(modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp))) { artworkSlot() }
                } else {
                    Surface(color = cs.primaryContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.size(64.dp)) {
                        Icon(
                            if (model.isSessionInvite) Icons.Rounded.Groups else Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = cs.onPrimaryContainer,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(model.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (model.subtitle.isNotBlank()) {
                        Text(model.subtitle, color = Color(0xFFCBD5E1), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (model.badgeLabel.isNotBlank()) {
                        Text(model.badgeLabel, color = cs.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (model.errorMessage.isNotBlank()) {
                Text(model.errorMessage, color = Color(0xFFFCA5A5), fontSize = 12.sp)
            } else if (model.isSessionInvite) {
                Button(
                    onClick = onJoinSession,
                    modifier = Modifier.fillMaxWidth().let { if (isTv) it.faserfFocus(RoundedCornerShape(50), accent = cs.primary) else it },
                ) {
                    Icon(Icons.Rounded.Groups, null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.ds_deeplink_join_together), modifier = Modifier.padding(start = 8.dp), maxLines = 1)
                }
                OutlinedButton(
                    onClick = onOpenSecondary,
                    modifier = Modifier.fillMaxWidth().let { if (isTv) it.faserfFocus(RoundedCornerShape(50), accent = Color.White) else it },
                ) {
                    Text(stringResource(R.string.ds_deeplink_open_together))
                }
            } else {
                Button(
                    onClick = onPlayNow,
                    modifier = Modifier.fillMaxWidth().let { if (isTv) it.faserfFocus(RoundedCornerShape(50), accent = cs.primary) else it },
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
                    Text(if (model.isCollection) "Play All (${model.trackCount})" else "Play Now", modifier = Modifier.padding(start = 6.dp), maxLines = 1)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onPlayNextOrShuffle,
                        modifier = Modifier.weight(1f).let { if (isTv) it.faserfFocus(RoundedCornerShape(50), accent = Color.White) else it },
                    ) {
                        Icon(if (model.isCollection) Icons.Rounded.Shuffle else Icons.Rounded.QueuePlayNext, null, modifier = Modifier.size(16.dp))
                        Text(if (model.isCollection) "Shuffle" else "Play Next", modifier = Modifier.padding(start = 4.dp), maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onAddToQueue,
                        modifier = Modifier.weight(1f).let { if (isTv) it.faserfFocus(RoundedCornerShape(50), accent = Color.White) else it },
                    ) {
                        Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.ds_deeplink_queue), modifier = Modifier.padding(start = 4.dp), maxLines = 1)
                    }
                }
            }
        }
    }
}
