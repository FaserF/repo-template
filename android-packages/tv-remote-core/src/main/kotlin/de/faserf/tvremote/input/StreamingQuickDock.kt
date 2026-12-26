// SPDX-License-Identifier: MIT
package de.faserf.tvremote.input

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import de.faserf.tvremote.R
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
    val region: String = "Global",
    val fallbackPackages: List<String> = emptyList(),
) {
    /** Returns Android TV primary package followed by Fire TV / legacy package fallbacks. */
    val candidatePackages: List<String>
        get() = listOf(packageName) + fallbackPackages
}

/**
 * 65+ global & regional streaming quick-launch presets with Fire TV fallbacks
 * and persistent pinning of up to 3 favorites.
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
        // Global
        StreamingPreset("netflix", "Netflix", "com.netflix.ninja", 0xFFE50914, "Global"),
        StreamingPreset("youtube", "YouTube", "com.google.android.youtube.tv", 0xFFFF0000, "Global", listOf("com.amazon.firetv.youtube")),
        StreamingPreset("smarttube", "SmartTube", "com.teamsmart.videomanager.tv", 0xFFCC181E, "Global"),
        StreamingPreset("prime", "Prime Video", "com.amazon.amazonvideo.livingroom", 0xFF00A8E1, "Global", listOf("com.amazon.amazonvideo.livingroom.nvidia", "com.amazon.firebat", "com.amazon.avod")),
        StreamingPreset("disney", "Disney+", "com.disney.disneyplus", 0xFF113CCF, "Global"),
        StreamingPreset("max", "HBO Max", "com.wbd.stream", 0xFF002BE7, "Global", listOf("com.hbo.hbonow")),
        StreamingPreset("apple_tv", "Apple TV", "com.apple.atve.androidtv.appletv", 0xFF1C1C1E, "Global", listOf("com.apple.atve.amazon.appletv")),
        StreamingPreset("paramount", "Paramount+", "com.cbs.ott", 0xFF0064FF, "Global"),
        StreamingPreset("crunchyroll", "Crunchyroll", "com.crunchyroll.crunchyroid", 0xFFF47521, "Global"),
        StreamingPreset("twitch", "Twitch", "tv.twitch.android.app", 0xFF9146FF, "Global", listOf("tv.twitch.android.viewer")),
        // Self-hosted & Media
        StreamingPreset("jellyfin", "Jellyfin", "org.jellyfin.androidtv", 0xFF864AD2, "Self-hosted"),
        StreamingPreset("wholphin", "Wholphin", "com.github.damontecres.wholphin", 0xFF3C73AB, "Self-hosted"),
        StreamingPreset("plex", "Plex", "com.plexapp.android", 0xFFE5A00D, "Self-hosted"),
        StreamingPreset("kodi", "Kodi", "org.xbmc.kodi", 0xFF17B2E7, "Self-hosted"),
        StreamingPreset("emby", "Emby", "tv.emby.embyatv", 0xFF52B54B, "Self-hosted"),
        StreamingPreset("symfonium", "Symfonium", "app.symfonik.music.player", 0xFF3F51B5, "Self-hosted"),
        StreamingPreset("stremio", "Stremio", "com.stremio.one", 0xFF7B5BF5, "Self-hosted"),
        StreamingPreset("vlc", "VLC", "org.videolan.vlc", 0xFFFF8800, "Self-hosted"),
        StreamingPreset("mediahub", "Media Hub", "de.faserf.mediahub", 0xFF4873DE, "Self-hosted"),
        // US
        StreamingPreset("hulu", "Hulu", "com.hulu.livingroomplus", 0xFF1CE783, "US", listOf("com.hulu.plus")),
        StreamingPreset("peacock", "Peacock", "com.peacocktv.peacockandroid", 0xFFFFDC23, "US", listOf("com.peacock.peacockfiretv")),
        StreamingPreset("tubi", "Tubi", "com.tubitv", 0xFFFA382F, "US", listOf("com.tubitv.ott")),
        StreamingPreset("pluto", "Pluto TV", "tv.pluto.android", 0xFFFFDE2B, "US"),
        StreamingPreset("youtube_tv", "YouTube TV", "com.google.android.youtube.tvunplugged", 0xFFFF0000, "US", listOf("com.amazon.firetv.youtube.tv")),
        StreamingPreset("sling", "Sling TV", "com.sling", 0xFF0E8AE6, "US"),
        StreamingPreset("fubo", "Fubo", "com.fubo.firetv.screen", 0xFFFA4616, "US"),
        StreamingPreset("philo", "Philo", "com.philo.philo.google", 0xFF5B2D90, "US", listOf("com.philo.philo")),
        StreamingPreset("starz", "Starz", "com.bydeluxe.d3.android.program.starz", 0xFF111111, "US", listOf("com.starz.starzplay.firetv")),
        // Europe
        StreamingPreset("ard", "ARD Mediathek", "de.swr.avp.ard.tv", 0xFF005AA0, "Europe", listOf("de.swr.avp.ard")),
        StreamingPreset("zdf", "ZDF Mediathek", "com.zdf.android.mediathek", 0xFFFA7D19, "Europe"),
        StreamingPreset("arte", "ARTE", "tv.arte.plus7", 0xFFFF5000, "Europe"),
        StreamingPreset("joyn", "Joyn", "de.prosiebensat1digital.seventv", 0xFF111111, "Europe"),
        StreamingPreset("rtlplus", "RTL+", "de.rtli.tvnow", 0xFF111111, "Europe", listOf("de.cbc.tvnow.firetv")),
        StreamingPreset("canalplus", "Canal+", "com.canal.android.canal", 0xFF111111, "Europe"),
        StreamingPreset("francetv", "france.tv", "fr.francetv.pluzz", 0xFF1E28C8, "Europe"),
        StreamingPreset("tf1plus", "TF1+", "fr.tf1.mytf1", 0xFF1E3CFF, "Europe"),
        StreamingPreset("m6plus", "M6+", "fr.m6.m6replay", 0xFFD8201E, "Europe", listOf("fr.m6.m6replay.firetv")),
        StreamingPreset("viaplay", "Viaplay", "com.viaplay.android", 0xFF2B0D47, "Europe"),
        StreamingPreset("svtplay", "SVT Play", "se.svt.android.svtplay", 0xFF1F9D55, "Europe"),
        StreamingPreset("nrktv", "NRK TV", "no.nrk.tv", 0xFF1F2433, "Europe"),
        StreamingPreset("drtv", "DRTV", "dk.dr.tvplayer", 0xFFE2001A, "Europe"),
        StreamingPreset("npostart", "NPO Start", "nl.uitzendinggemist", 0xFFFF6D00, "Europe"),
        StreamingPreset("videoland", "Videoland", "nl.rtl.videoland.v2", 0xFFE50040, "Europe", listOf("nl.rtl.videoland.v2.firetv")),
        StreamingPreset("raiplay", "RaiPlay", "it.rainet.androidtv", 0xFF1052A3, "Europe"),
        StreamingPreset("mediaset", "Mediaset Infinity", "it.mediaset.infinitytv", 0xFF0B2A5A, "Europe"),
        StreamingPreset("atresplayer", "atresplayer", "com.antena3.atresplayer.tv", 0xFFFF6600, "Europe"),
        StreamingPreset("rtveplay", "RTVE Play", "com.rtve.androidtv", 0xFFF65A0A, "Europe"),
        StreamingPreset("rakuten", "Rakuten TV", "tv.wuaki.apptv", 0xFFBF0000, "Europe"),
        StreamingPreset("skyshowtime", "SkyShowtime", "com.skyshowtime.skyshowtime.google", 0xFF6A2CF0, "Europe"),
        // UK / Canada / Australia
        StreamingPreset("bbciplayer", "BBC iPlayer", "bbc.iplayer.android", 0xFFF54997, "UK", listOf("uk.co.bbc.iplayer")),
        StreamingPreset("itvx", "ITVX", "air.ITVMobilePlayer", 0xFFDEEB52, "UK"),
        StreamingPreset("channel4", "Channel 4", "com.channel4.ondemand", 0xFF111111, "UK"),
        StreamingPreset("channel5", "Channel 5", "com.channel5.my5", 0xFFDF1E5A, "UK", listOf("com.mobileiq.demand5")),
        StreamingPreset("now", "NOW", "com.bskyb.nowtv.beta", 0xFF1BC8B0, "UK"),
        StreamingPreset("crave", "Crave", "ca.bellmedia.cravetv", 0xFF1B3BD8, "Canada"),
        StreamingPreset("cbcgem", "CBC Gem", "ca.cbc.android.cbctv", 0xFFD52B1E, "Canada"),
        StreamingPreset("stan", "Stan", "au.com.stan.and", 0xFF0072FB, "Australia"),
        StreamingPreset("binge", "Binge", "au.com.streamotion.ares.tv", 0xFF5925C9, "Australia"),
        StreamingPreset("abciview", "ABC iview", "au.net.abc.iview", 0xFF00838F, "Australia"),
        StreamingPreset("sbs", "SBS On Demand", "com.sbs.ondemand.tv", 0xFF1B2E51, "Australia"),
        // India / Asia / LatAm / MEA / Sports
        StreamingPreset("jiohotstar", "JioHotstar", "in.startv.hotstar", 0xFF0F1F7A, "India"),
        StreamingPreset("zee5", "Zee5", "com.graymatrix.did", 0xFFEC2B8D, "India", listOf("com.zee5.amazon")),
        StreamingPreset("sonyliv", "SonyLIV", "com.sonyliv", 0xFF111111, "India", listOf("com.onemainstream.sonyliv.android")),
        StreamingPreset("globoplay", "Globoplay", "com.globo.globotv", 0xFFFB0D44, "LatAm"),
        StreamingPreset("vix", "ViX", "com.univision.prendetv", 0xFFFF5F00, "LatAm"),
        StreamingPreset("iqiyi", "iQIYI", "com.iqiyi.i18n.tv", 0xFF00CC36, "Asia"),
        StreamingPreset("viki", "Rakuten Viki", "com.viki.android", 0xFF0098FF, "Asia", listOf("com.viki.kindle")),
        StreamingPreset("bilibili", "Bilibili", "com.bstar.intl.tv", 0xFF00A1D6, "Asia"),
        StreamingPreset("shahid", "Shahid", "net.mbc.shahidTV", 0xFF00B140, "MEA"),
        StreamingPreset("dazn", "DAZN", "com.dazn", 0xFF111111, "Sports"),
        // Music
        StreamingPreset("spotify", "Spotify", "com.spotify.tv.android", 0xFF1DB954, "Music"),
        StreamingPreset("amazon_music", "Amazon Music", "com.amazon.music.tv", 0xFF25D1DA, "Music", listOf("com.amazon.bueller.music")),
        StreamingPreset("tidal", "Tidal", "com.aspiro.tidal", 0xFF111111, "Music"),
        StreamingPreset("deezer", "Deezer", "deezer.android.app", 0xFFA238FF, "Music"),
        StreamingPreset("soundcloud", "SoundCloud", "com.soundcloud.android", 0xFFFF5500, "Music"),
        StreamingPreset("tunein", "TuneIn", "tunein.player", 0xFF14D8CC, "Music"),
    )
}

@Composable
fun StreamingQuickDockRow(
    pinned: List<StreamingPreset>,
    glassTier: FaserfGlassTier,
    onLaunch: (StreamingPreset) -> Unit,
    modifier: Modifier = Modifier,
    onEditPins: (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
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
            if (onEditPins != null) {
                TextButton(onClick = onEditPins) {
                    Text(stringResource(R.string.tvr_edit), fontSize = 11.sp, color = FaserfDarkColors.TextMuted)
                }
            }
        }
    }
}
