// SPDX-License-Identifier: MIT
package de.faserf.tvremote.input

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.tvremote.devices.TvKeyValueStore

data class StreamingPreset(
    val id: String,
    val name: String,
    val packageName: String,
    val badgeColorHex: Long = 0xFF4873DE,
)

/**
 * 20+ streaming quick-launch presets with persistent pinning of up to 3 favorites.
 */
class StreamingQuickDockStore(private val store: TvKeyValueStore) {
    fun pinnedIds(): List<String> {
        val raw = store.getString(KEY_PINNED, DEFAULT_PINNED.joinToString(","))
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_PINNED)
    }

    fun pinnedPresets(): List<StreamingPreset> =
        pinnedIds().mapNotNull { id -> StreamingPresets.all.firstOrNull { it.id == id } }

    fun togglePin(id: String): List<String> {
        val current = pinnedIds().toMutableList()
        if (current.contains(id)) {
            current.remove(id)
        } else {
            if (current.size >= MAX_PINNED) current.removeAt(0)
            current.add(id)
        }
        store.putString(KEY_PINNED, current.joinToString(","))
        return current
    }

    companion object {
        const val MAX_PINNED = 3
        private const val KEY_PINNED = "streaming_dock_pinned_v1"
        private val DEFAULT_PINNED = listOf("jellyfin", "youtube", "netflix")
    }
}

object StreamingPresets {
    val all: List<StreamingPreset> = listOf(
        StreamingPreset("netflix", "Netflix", "com.netflix.ninja", 0xFFE50914),
        StreamingPreset("youtube", "YouTube", "com.google.android.youtube.tv", 0xFFFF0000),
        StreamingPreset("smarttube", "SmartTube", "com.teamsmart.videomanager.tv", 0xFFCC181E),
        StreamingPreset("jellyfin", "Jellyfin", "org.jellyfin.androidtv", 0xFF864AD2),
        StreamingPreset("plex", "Plex", "com.plexapp.android", 0xFFE5A00D),
        StreamingPreset("prime", "Prime Video", "com.amazon.amazonvideo.livingroom", 0xFF00A8E1),
        StreamingPreset("disney", "Disney+", "com.disney.disneyplus", 0xFF113CCF),
        StreamingPreset("crunchyroll", "Crunchyroll", "com.crunchyroll.crunchyroid", 0xFFF47521),
        StreamingPreset("twitch", "Twitch", "tv.twitch.android.app", 0xFF9146FF),
        StreamingPreset("spotify", "Spotify", "com.spotify.tv.android", 0xFF1DB954),
        StreamingPreset("ard", "ARD Mediathek", "de.swr.avp.ard", 0xFF005AA0),
        StreamingPreset("zdf", "ZDF Mediathek", "com.zdf.android.mediathek", 0xFFFA7D19),
        StreamingPreset("arte", "ARTE", "tv.arte.plus7", 0xFFFF5000),
        StreamingPreset("max", "Max", "com.wbd.stream", 0xFF002BE7),
        StreamingPreset("apple_tv", "Apple TV", "com.apple.atve.androidtv.appletv", 0xFF1C1C1E),
        StreamingPreset("paramount", "Paramount+", "com.cbs.ott", 0xFF0064FF),
        StreamingPreset("pluto", "Pluto TV", "tv.pluto.android", 0xFFFFF200),
        StreamingPreset("tubi", "Tubi", "com.tubitv", 0xFFFA382F),
        StreamingPreset("kodi", "Kodi", "org.xbmc.kodi", 0xFF17B2E7),
        StreamingPreset("stremio", "Stremio", "com.stremio.one", 0xFF7B5BF5),
        StreamingPreset("vlc", "VLC", "org.videolan.vlc", 0xFFFF8800),
        StreamingPreset("mediahub", "Media Hub", "de.faserf.mediahub", 0xFF4873DE),
    )
}

@Composable
fun StreamingQuickDockRow(
    pinned: List<StreamingPreset>,
    glassTier: FaserfGlassTier,
    onLaunch: (StreamingPreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        pinned.take(StreamingQuickDockStore.MAX_PINNED).forEach { preset ->
            GlassSurface(
                modifier = Modifier
                    .weight(1f)
                    .faserfFocus(shape = RoundedCornerShape(14.dp))
                    .clickable { onLaunch(preset) },
                tier = glassTier,
                shape = RoundedCornerShape(14.dp),
                fill = FaserfDarkColors.Surface2,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp, horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = preset.name,
                        color = FaserfDarkColors.Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
