// SPDX-License-Identifier: MIT
package de.faserf.tvshell

/**
 * Canonical 10-ft Google TV top navigation tabs shared between Android TV,
 * Linux TV OS, and Windows Couch TV Mode.
 */
enum class TvShellTab(val wire: String, val labelEn: String, val labelDe: String) {
    FOR_YOU("for_you", "Start", "Start"),
    MOVIES("movies", "Movies", "Filme"),
    SERIES("series", "Series", "Serien"),
    COLLECTIONS("collections", "Collections", "Sammlungen"),
    SEERR("seerr", "Seerr", "Seerr"),
    LIVE_TV("live_tv", "Live TV", "Live-TV"),
    MUSIC("music", "Music", "Musik"),
    HOME_ASSISTANT("home", "Home", "Zuhause"),
    HERMES("hermes", "Hermes", "Hermes"),
    AGENTS("agents", "Agents", "Agenten"),
    STORE("store", "Store", "Store"),
    WIDGETS("widgets", "Widgets", "Widgets"),
    ;

    fun localizedLabel(language: String): String =
        if (language.lowercase().startsWith("de")) labelDe else labelEn

    companion object {
        fun fromWire(raw: String?): TvShellTab =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: FOR_YOU
    }
}

/**
 * Unified remote control actions arriving from keyboard, Linux `evdev` gamepads,
 * `libcec`, Windows XInput, Companion `:8765` WebSocket, or Home Assistant MQTT.
 */
enum class TvRemoteAction(val wire: String) {
    DPAD_UP("DPAD_UP"),
    DPAD_DOWN("DPAD_DOWN"),
    DPAD_LEFT("DPAD_LEFT"),
    DPAD_RIGHT("DPAD_RIGHT"),
    SELECT("SELECT"),
    BACK("BACK"),
    HOME("HOME"),
    MENU("MENU"),
    SEARCH("SEARCH"),
    PLAY_PAUSE("PLAY_PAUSE"),
    PLAY("PLAY"),
    PAUSE("PAUSE"),
    STOP("STOP"),
    SEEK_FORWARD("SEEK_FORWARD"),
    SEEK_BACKWARD("SEEK_BACKWARD"),
    VOL_UP("VOL_UP"),
    VOL_DOWN("VOL_DOWN"),
    MUTE("MUTE"),
    POWER_SLEEP("POWER_SLEEP"),
    SWITCH_TO_TV_MODE("SWITCH_TO_TV_MODE"),
    SWITCH_TO_DESKTOP_MODE("SWITCH_TO_DESKTOP_MODE"),
    ;

    companion object {
        private val aliases: Map<String, TvRemoteAction> = mapOf(
            "up" to DPAD_UP,
            "dpad_up" to DPAD_UP,
            "key_up" to DPAD_UP,
            "arrowup" to DPAD_UP,
            "down" to DPAD_DOWN,
            "dpad_down" to DPAD_DOWN,
            "key_down" to DPAD_DOWN,
            "arrowdown" to DPAD_DOWN,
            "left" to DPAD_LEFT,
            "dpad_left" to DPAD_LEFT,
            "key_left" to DPAD_LEFT,
            "arrowleft" to DPAD_LEFT,
            "right" to DPAD_RIGHT,
            "dpad_right" to DPAD_RIGHT,
            "key_right" to DPAD_RIGHT,
            "arrowright" to DPAD_RIGHT,
            "ok" to SELECT,
            "enter" to SELECT,
            "select" to SELECT,
            "dpad_center" to SELECT,
            "center" to SELECT,
            "key_ok" to SELECT,
            "back" to BACK,
            "escape" to BACK,
            "esc" to BACK,
            "key_back" to BACK,
            "home" to HOME,
            "homepage" to HOME,
            "guide" to HOME,
            "key_home" to HOME,
            "key_homepage" to HOME,
            "menu" to MENU,
            "settings" to MENU,
            "key_menu" to MENU,
            "search" to SEARCH,
            "key_search" to SEARCH,
            "play_pause" to PLAY_PAUSE,
            "playpause" to PLAY_PAUSE,
            "media_play_pause" to PLAY_PAUSE,
            "play" to PLAY,
            "pause" to PAUSE,
            "stop" to STOP,
            "ff" to SEEK_FORWARD,
            "fast_forward" to SEEK_FORWARD,
            "seek_forward" to SEEK_FORWARD,
            "rw" to SEEK_BACKWARD,
            "rewind" to SEEK_BACKWARD,
            "seek_backward" to SEEK_BACKWARD,
            "vol_up" to VOL_UP,
            "volume_up" to VOL_UP,
            "volumeup" to VOL_UP,
            "vol_down" to VOL_DOWN,
            "volume_down" to VOL_DOWN,
            "volumedown" to VOL_DOWN,
            "mute" to MUTE,
            "volume_mute" to MUTE,
            "sleep" to POWER_SLEEP,
            "power" to POWER_SLEEP,
            "power_sleep" to POWER_SLEEP,
            "tv_mode" to SWITCH_TO_TV_MODE,
            "switch_tv_mode" to SWITCH_TO_TV_MODE,
            "switch_to_tv_mode" to SWITCH_TO_TV_MODE,
            "desktop_mode" to SWITCH_TO_DESKTOP_MODE,
            "switch_desktop_mode" to SWITCH_TO_DESKTOP_MODE,
            "switch_to_desktop_mode" to SWITCH_TO_DESKTOP_MODE,
        )

        fun parse(raw: String?): TvRemoteAction? {
            if (raw.isNullOrBlank()) return null
            val normalized = raw.trim().lowercase().replace('-', '_')
            return aliases[normalized]
                ?: entries.firstOrNull { it.wire.equals(raw.trim(), ignoreCase = true) }
        }
    }
}

/** Shared TV Settings overlay categories matching Android TV and Linux/Windows TV Mode. */
enum class TvSettingsSection(val wire: String, val labelEn: String, val labelDe: String) {
    BLUETOOTH("bluetooth", "Remotes & Bluetooth", "Fernbedienungen & Bluetooth"),
    NETWORK("network", "Network & Internet", "Netzwerk & Internet"),
    DISPLAY_SOUND("display_sound", "Display & Sound", "Bild & Ton"),
    HUB_HA("hub_ha", "Hub & Home Assistant", "Hub & Home Assistant"),
    UI_MODE("ui_mode", "Interface Mode", "Oberflächenmodus"),
    SYSTEM_OTA("system_ota", "System & Updates", "System & Updates"),
    PROFILES("profiles", "Profiles & Kids", "Profile & Kinder"),
    POWER("power", "Power & Boot", "Energie & Start"),
    ;

    fun localizedLabel(language: String): String =
        if (language.lowercase().startsWith("de")) labelDe else labelEn
}
