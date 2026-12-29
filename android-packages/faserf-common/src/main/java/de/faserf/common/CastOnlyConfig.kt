// SPDX-License-Identifier: MIT
package de.faserf.common

import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Centralized opt-in Cast-Only & multi-protocol receiver settings shared across Android TV,
 * Android Phone, Linux TV OS, HA Add-on, and Desktop.
 */
data class CastOnlySettings(
    val castOnlyMode: Boolean = false,
    val spotifyConnectEnabled: Boolean = true,
    val youtubeLoungeEnabled: Boolean = true,
    val dlnaDmrEnabled: Boolean = true,
    val airplayEnabled: Boolean = false,
    val screenMirrorEnabled: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("cast_only_mode", castOnlyMode)
        put("enable_spotify_connect", spotifyConnectEnabled)
        put("enable_youtube_lounge", youtubeLoungeEnabled)
        put("enable_dlna_dmr", dlnaDmrEnabled)
        put("enable_airplay", airplayEnabled)
        put("enable_screen_mirror", screenMirrorEnabled)
    }
}

object CastOnlyConfig {
    val SPECS: List<SettingSpec> = listOf(
        SettingSpec("cast_only_mode", SettingType.Bool, "false", description = "Opt-in Chromecast-style permanent Ambient screensaver mode", store = "ecosystem"),
        SettingSpec("enable_spotify_connect", SettingType.Bool, "true", description = "Advertise Spotify Connect receiver", store = "ecosystem"),
        SettingSpec("enable_youtube_lounge", SettingType.Bool, "true", description = "Advertise YouTube Lounge MDX / DIAL receiver", store = "ecosystem"),
        SettingSpec("enable_dlna_dmr", SettingType.Bool, "true", description = "Advertise UPnP/DLNA MediaRenderer receiver", store = "ecosystem"),
        SettingSpec("enable_airplay", SettingType.Bool, "false", description = "Enable optional AirPlay receiver (uxplay on Linux)", store = "ecosystem"),
        SettingSpec("enable_screen_mirror", SettingType.Bool, "true", description = "Enable /ws/cast H.264+PCM screen/audio mirror receiver", store = "ecosystem"),
    )

    fun load(prefs: SharedPreferences): CastOnlySettings = CastOnlySettings(
        castOnlyMode = prefs.getBoolean("cast_only_mode", false),
        spotifyConnectEnabled = prefs.getBoolean("enable_spotify_connect", true),
        youtubeLoungeEnabled = prefs.getBoolean("enable_youtube_lounge", true),
        dlnaDmrEnabled = prefs.getBoolean("enable_dlna_dmr", true),
        airplayEnabled = prefs.getBoolean("enable_airplay", false),
        screenMirrorEnabled = prefs.getBoolean("enable_screen_mirror", true),
    )

    fun applyPatch(cur: CastOnlySettings, obj: JSONObject): CastOnlySettings = cur.copy(
        castOnlyMode = obj.optBoolean("cast_only_mode", cur.castOnlyMode),
        spotifyConnectEnabled = obj.optBoolean("enable_spotify_connect", cur.spotifyConnectEnabled),
        youtubeLoungeEnabled = obj.optBoolean("enable_youtube_lounge", cur.youtubeLoungeEnabled),
        dlnaDmrEnabled = obj.optBoolean("enable_dlna_dmr", cur.dlnaDmrEnabled),
        airplayEnabled = obj.optBoolean("enable_airplay", cur.airplayEnabled),
        screenMirrorEnabled = obj.optBoolean("enable_screen_mirror", cur.screenMirrorEnabled),
    )

    fun writeDelta(ed: SharedPreferences.Editor, prev: CastOnlySettings, next: CastOnlySettings): Boolean {
        var dirty = false
        fun b(k: String, o: Boolean, n: Boolean) { if (o != n) { ed.putBoolean(k, n); dirty = true } }
        b("cast_only_mode", prev.castOnlyMode, next.castOnlyMode)
        b("enable_spotify_connect", prev.spotifyConnectEnabled, next.spotifyConnectEnabled)
        b("enable_youtube_lounge", prev.youtubeLoungeEnabled, next.youtubeLoungeEnabled)
        b("enable_dlna_dmr", prev.dlnaDmrEnabled, next.dlnaDmrEnabled)
        b("enable_airplay", prev.airplayEnabled, next.airplayEnabled)
        b("enable_screen_mirror", prev.screenMirrorEnabled, next.screenMirrorEnabled)
        return dirty
    }

    fun getValue(s: CastOnlySettings, key: String): Any? = when (key) {
        "cast_only_mode" -> s.castOnlyMode
        "enable_spotify_connect" -> s.spotifyConnectEnabled
        "enable_youtube_lounge" -> s.youtubeLoungeEnabled
        "enable_dlna_dmr" -> s.dlnaDmrEnabled
        "enable_airplay" -> s.airplayEnabled
        "enable_screen_mirror" -> s.screenMirrorEnabled
        else -> null
    }
}
