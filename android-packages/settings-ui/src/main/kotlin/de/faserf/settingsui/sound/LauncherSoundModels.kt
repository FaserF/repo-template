// SPDX-License-Identifier: MIT
package de.faserf.settingsui.sound

/**
 * Curated calming acoustic profiles synthesized deterministically at 48 kHz PCM (zero binary assets).
 */
enum class SoundscapeProfile(
    val id: String,
    val displayName: String,
    val subtitle: String,
) {
    WARM_FELT_MARIMBA(
        id = "warm_felt_marimba",
        displayName = "Soft Click",
        subtitle = "Soft felt-hammer attack with warm D4/F#4/A4 rosewood resonance",
    ),
    PENTATONIC_RAINDROP_GLASS(
        id = "pentatonic_raindrop_glass",
        displayName = "Subtle Tone",
        subtitle = "Delicate glass water drops cycling softly across C5-D5-E5-G5-A5",
    ),
    VELVET_AIR_ZEN_CHIME(
        id = "velvet_air_zen_chime",
        displayName = "Quiet Chime",
        subtitle = "Ultra-soft filtered air puff on navigation with a warm bell on confirm",
    ),
    ;

    companion object {
        fun fromId(id: String?): SoundscapeProfile =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: WARM_FELT_MARIMBA
    }
}

enum class SoundCue {
    NAV_MOVE,
    CONFIRM_OPEN,
    BACK_DISMISS,
    TOGGLE_CHIME,
    REJECT_THUD,
    EDGE_BUMP,
}

/**
 * Strict playback surface gate. Launcher soundscapes ONLY play on Launcher Home and Launcher Settings
 * so media playback, music, cinema, web PWA, and background states are never disturbed.
 */
enum class LauncherSoundSurface(val id: String, val allowsLauncherSound: Boolean) {
    LAUNCHER_HOME("launcher_home", true),
    LAUNCHER_SETTINGS("launcher_settings", true),
    IN_APP_MEDIA("in_app_media", false),
    MUSIC_PLAYER("music_player", false),
    CINEMA_PLAYER("cinema_player", false),
    WEB_PWA("web_pwa", false),
    BACKGROUND("background", false),
}

/**
 * User configuration for the calming launcher soundscape engine.
 * Strictly opt-in (`enabled = false` by default).
 */
data class LauncherSoundConfig(
    val enabled: Boolean = false,
    val profile: SoundscapeProfile = SoundscapeProfile.WARM_FELT_MARIMBA,
    val volumePct: Int = 65,
) {
    val clampedVolumePct: Int get() = volumePct.coerceIn(0, 100)
    val normalizedGain: Float get() = clampedVolumePct / 100f
}
