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
    val youtubeTargetApp: String = "video_hub",
    val spotifyTargetApp: String = "music_hub",
    val dlnaTargetApp: String = "auto",
    val shortsTargetApp: String = "shorts_hub",
    val youtubeScreenId: String = "",
    val showYoutubePairingCodeOnAmbient: Boolean = false,
    val returnToAmbientOnStopSec: Int = 30,
    val returnToAmbientOnPauseSec: Int = 300,
    val returnInFullTvMode: Boolean = false,
    val autoWakeOnCast: Boolean = true,
    val mediaRouter2OutputSwitcherEnabled: Boolean = true,
    val hardwareVolumeRemoteControlEnabled: Boolean = true,
    val liveConnectMirrorEnabled: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("cast_only_mode", castOnlyMode)
        put("enable_spotify_connect", spotifyConnectEnabled)
        put("enable_youtube_lounge", youtubeLoungeEnabled)
        put("enable_dlna_dmr", dlnaDmrEnabled)
        put("enable_airplay", airplayEnabled)
        put("enable_screen_mirror", screenMirrorEnabled)
        put("youtube_target_app", youtubeTargetApp)
        put("spotify_target_app", spotifyTargetApp)
        put("dlna_target_app", dlnaTargetApp)
        put("shorts_target_app", shortsTargetApp)
        put("youtube_screen_id", youtubeScreenId)
        put("show_youtube_pairing_code_on_ambient", showYoutubePairingCodeOnAmbient)
        put("return_to_ambient_on_stop_sec", returnToAmbientOnStopSec)
        put("return_to_ambient_on_pause_sec", returnToAmbientOnPauseSec)
        put("return_in_full_tv_mode", returnInFullTvMode)
        put("auto_wake_on_cast", autoWakeOnCast)
        put("media_router2_output_switcher_enabled", mediaRouter2OutputSwitcherEnabled)
        put("hardware_volume_remote_control_enabled", hardwareVolumeRemoteControlEnabled)
        put("live_connect_mirror_enabled", liveConnectMirrorEnabled)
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
        SettingSpec("youtube_target_app", SettingType.String, "video_hub", description = "Preferred native Virtual App for YouTube Lounge / Cast", store = "ecosystem"),
        SettingSpec("spotify_target_app", SettingType.String, "music_hub", description = "Preferred native Virtual App for Spotify Connect", store = "ecosystem"),
        SettingSpec("dlna_target_app", SettingType.String, "auto", description = "Preferred native Virtual App for DLNA DMR", store = "ecosystem"),
        SettingSpec("shorts_target_app", SettingType.String, "shorts_hub", description = "Preferred native Virtual App for YouTube Shorts", store = "ecosystem"),
        SettingSpec("youtube_screen_id", SettingType.String, "", description = "Persisted YouTube Lounge screen ID for permanent phone pairing", store = "ecosystem"),
        SettingSpec("show_youtube_pairing_code_on_ambient", SettingType.Bool, "false", description = "Show discreet YouTube TV Link Code hint on Ambient screensaver", store = "ecosystem"),
        SettingSpec("return_to_ambient_on_stop_sec", SettingType.Int, "30", description = "Seconds after playback stop before returning to Ambient (0 = stay)", store = "ecosystem"),
        SettingSpec("return_to_ambient_on_pause_sec", SettingType.Int, "300", description = "Seconds while paused before returning to Ambient (0 = stay)", store = "ecosystem"),
        SettingSpec("return_in_full_tv_mode", SettingType.Bool, "false", description = "Auto-return from launched Virtual App in Full TV mode", store = "ecosystem"),
        SettingSpec("auto_wake_on_cast", SettingType.Bool, "true", description = "Wake and bring Cevlon to front on incoming cast", store = "ecosystem"),
        SettingSpec("media_router2_output_switcher_enabled", SettingType.Bool, "true", description = "Expose Cevlon receivers in Android System Output Switcher (MediaRouter2)", store = "ecosystem"),
        SettingSpec("hardware_volume_remote_control_enabled", SettingType.Bool, "true", description = "Allow hardware volume keys to steer remote cast receiver", store = "ecosystem"),
        SettingSpec("live_connect_mirror_enabled", SettingType.Bool, "true", description = "Mirror active remote Connect session inside native Virtual App", store = "ecosystem"),
    )

    fun load(prefs: SharedPreferences): CastOnlySettings = CastOnlySettings(
        castOnlyMode = prefs.getBoolean("cast_only_mode", false),
        spotifyConnectEnabled = prefs.getBoolean("enable_spotify_connect", true),
        youtubeLoungeEnabled = prefs.getBoolean("enable_youtube_lounge", true),
        dlnaDmrEnabled = prefs.getBoolean("enable_dlna_dmr", true),
        airplayEnabled = prefs.getBoolean("enable_airplay", false),
        screenMirrorEnabled = prefs.getBoolean("enable_screen_mirror", true),
        youtubeTargetApp = prefs.getString("youtube_target_app", "video_hub").orEmpty().ifBlank { "video_hub" },
        spotifyTargetApp = prefs.getString("spotify_target_app", "music_hub").orEmpty().ifBlank { "music_hub" },
        dlnaTargetApp = prefs.getString("dlna_target_app", "auto").orEmpty().ifBlank { "auto" },
        shortsTargetApp = prefs.getString("shorts_target_app", "shorts_hub").orEmpty().ifBlank { "shorts_hub" },
        youtubeScreenId = prefs.getString("youtube_screen_id", "").orEmpty(),
        showYoutubePairingCodeOnAmbient = prefs.getBoolean("show_youtube_pairing_code_on_ambient", false),
        returnToAmbientOnStopSec = prefs.getInt("return_to_ambient_on_stop_sec", 30).coerceIn(0, 3600),
        returnToAmbientOnPauseSec = prefs.getInt("return_to_ambient_on_pause_sec", 300).coerceIn(0, 7200),
        returnInFullTvMode = prefs.getBoolean("return_in_full_tv_mode", false),
        autoWakeOnCast = prefs.getBoolean("auto_wake_on_cast", true),
        mediaRouter2OutputSwitcherEnabled = prefs.getBoolean("media_router2_output_switcher_enabled", true),
        hardwareVolumeRemoteControlEnabled = prefs.getBoolean("hardware_volume_remote_control_enabled", true),
        liveConnectMirrorEnabled = prefs.getBoolean("live_connect_mirror_enabled", true),
    )

    fun applyPatch(cur: CastOnlySettings, obj: JSONObject): CastOnlySettings = cur.copy(
        castOnlyMode = obj.optBoolean("cast_only_mode", cur.castOnlyMode),
        spotifyConnectEnabled = obj.optBoolean("enable_spotify_connect", cur.spotifyConnectEnabled),
        youtubeLoungeEnabled = obj.optBoolean("enable_youtube_lounge", cur.youtubeLoungeEnabled),
        dlnaDmrEnabled = obj.optBoolean("enable_dlna_dmr", cur.dlnaDmrEnabled),
        airplayEnabled = obj.optBoolean("enable_airplay", cur.airplayEnabled),
        screenMirrorEnabled = obj.optBoolean("enable_screen_mirror", cur.screenMirrorEnabled),
        youtubeTargetApp = obj.optString("youtube_target_app", cur.youtubeTargetApp).ifBlank { cur.youtubeTargetApp },
        spotifyTargetApp = obj.optString("spotify_target_app", cur.spotifyTargetApp).ifBlank { cur.spotifyTargetApp },
        dlnaTargetApp = obj.optString("dlna_target_app", cur.dlnaTargetApp).ifBlank { cur.dlnaTargetApp },
        shortsTargetApp = obj.optString("shorts_target_app", cur.shortsTargetApp).ifBlank { cur.shortsTargetApp },
        youtubeScreenId = if (obj.has("youtube_screen_id")) obj.optString("youtube_screen_id") else cur.youtubeScreenId,
        showYoutubePairingCodeOnAmbient = obj.optBoolean("show_youtube_pairing_code_on_ambient", cur.showYoutubePairingCodeOnAmbient),
        returnToAmbientOnStopSec = obj.optInt("return_to_ambient_on_stop_sec", cur.returnToAmbientOnStopSec).coerceIn(0, 3600),
        returnToAmbientOnPauseSec = obj.optInt("return_to_ambient_on_pause_sec", cur.returnToAmbientOnPauseSec).coerceIn(0, 7200),
        returnInFullTvMode = obj.optBoolean("return_in_full_tv_mode", cur.returnInFullTvMode),
        autoWakeOnCast = obj.optBoolean("auto_wake_on_cast", cur.autoWakeOnCast),
        mediaRouter2OutputSwitcherEnabled = obj.optBoolean("media_router2_output_switcher_enabled", cur.mediaRouter2OutputSwitcherEnabled),
        hardwareVolumeRemoteControlEnabled = obj.optBoolean("hardware_volume_remote_control_enabled", cur.hardwareVolumeRemoteControlEnabled),
        liveConnectMirrorEnabled = obj.optBoolean("live_connect_mirror_enabled", cur.liveConnectMirrorEnabled),
    )

    fun writeDelta(ed: SharedPreferences.Editor, prev: CastOnlySettings, next: CastOnlySettings): Boolean {
        var dirty = false
        fun b(k: String, o: Boolean, n: Boolean) { if (o != n) { ed.putBoolean(k, n); dirty = true } }
        fun s(k: String, o: String, n: String) { if (o != n) { ed.putString(k, n); dirty = true } }
        fun i(k: String, o: Int, n: Int) { if (o != n) { ed.putInt(k, n); dirty = true } }
        b("cast_only_mode", prev.castOnlyMode, next.castOnlyMode)
        b("enable_spotify_connect", prev.spotifyConnectEnabled, next.spotifyConnectEnabled)
        b("enable_youtube_lounge", prev.youtubeLoungeEnabled, next.youtubeLoungeEnabled)
        b("enable_dlna_dmr", prev.dlnaDmrEnabled, next.dlnaDmrEnabled)
        b("enable_airplay", prev.airplayEnabled, next.airplayEnabled)
        b("enable_screen_mirror", prev.screenMirrorEnabled, next.screenMirrorEnabled)
        s("youtube_target_app", prev.youtubeTargetApp, next.youtubeTargetApp)
        s("spotify_target_app", prev.spotifyTargetApp, next.spotifyTargetApp)
        s("dlna_target_app", prev.dlnaTargetApp, next.dlnaTargetApp)
        s("shorts_target_app", prev.shortsTargetApp, next.shortsTargetApp)
        s("youtube_screen_id", prev.youtubeScreenId, next.youtubeScreenId)
        b("show_youtube_pairing_code_on_ambient", prev.showYoutubePairingCodeOnAmbient, next.showYoutubePairingCodeOnAmbient)
        i("return_to_ambient_on_stop_sec", prev.returnToAmbientOnStopSec, next.returnToAmbientOnStopSec)
        i("return_to_ambient_on_pause_sec", prev.returnToAmbientOnPauseSec, next.returnToAmbientOnPauseSec)
        b("return_in_full_tv_mode", prev.returnInFullTvMode, next.returnInFullTvMode)
        b("auto_wake_on_cast", prev.autoWakeOnCast, next.autoWakeOnCast)
        b("media_router2_output_switcher_enabled", prev.mediaRouter2OutputSwitcherEnabled, next.mediaRouter2OutputSwitcherEnabled)
        b("hardware_volume_remote_control_enabled", prev.hardwareVolumeRemoteControlEnabled, next.hardwareVolumeRemoteControlEnabled)
        b("live_connect_mirror_enabled", prev.liveConnectMirrorEnabled, next.liveConnectMirrorEnabled)
        return dirty
    }

    fun getValue(s: CastOnlySettings, key: String): Any? = when (key) {
        "cast_only_mode" -> s.castOnlyMode
        "enable_spotify_connect" -> s.spotifyConnectEnabled
        "enable_youtube_lounge" -> s.youtubeLoungeEnabled
        "enable_dlna_dmr" -> s.dlnaDmrEnabled
        "enable_airplay" -> s.airplayEnabled
        "enable_screen_mirror" -> s.screenMirrorEnabled
        "youtube_target_app" -> s.youtubeTargetApp
        "spotify_target_app" -> s.spotifyTargetApp
        "dlna_target_app" -> s.dlnaTargetApp
        "shorts_target_app" -> s.shortsTargetApp
        "youtube_screen_id" -> s.youtubeScreenId
        "show_youtube_pairing_code_on_ambient" -> s.showYoutubePairingCodeOnAmbient
        "return_to_ambient_on_stop_sec" -> s.returnToAmbientOnStopSec
        "return_to_ambient_on_pause_sec" -> s.returnToAmbientOnPauseSec
        "return_in_full_tv_mode" -> s.returnInFullTvMode
        "auto_wake_on_cast" -> s.autoWakeOnCast
        "media_router2_output_switcher_enabled" -> s.mediaRouter2OutputSwitcherEnabled
        "hardware_volume_remote_control_enabled" -> s.hardwareVolumeRemoteControlEnabled
        "live_connect_mirror_enabled" -> s.liveConnectMirrorEnabled
        else -> null
    }
}
