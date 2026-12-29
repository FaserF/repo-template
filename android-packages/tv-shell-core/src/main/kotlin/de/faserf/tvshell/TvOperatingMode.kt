// SPDX-License-Identifier: MIT
package de.faserf.tvshell

/**
 * High-level operating mode for TV surfaces (Android TV, Linux TV OS, HA Add-on HDMI, Windows TV Mode).
 *
 * - [FULL_TV]: Full Google-TV-style launcher with tabs, hero, apps, media rows, and drawers.
 * - [CAST_ONLY]: Permanent Chromecast-style ambient screensaver with discreet phone-control hint;
 *   automatically switches to fullscreen playback on incoming cast/handoff and returns when idle.
 */
enum class TvOperatingMode(
    val wire: String,
    val labelEn: String,
    val labelDe: String,
    val descriptionEn: String,
    val descriptionDe: String,
) {
    FULL_TV(
        wire = "full_tv",
        labelEn = "Full TV Launcher",
        labelDe = "Vollständiger TV-Launcher",
        descriptionEn = "Apps, Media, Home Assistant, Hermes & Settings on screen",
        descriptionDe = "Apps, Medien, Home Assistant, Hermes & Einstellungen am TV",
    ),
    CAST_ONLY(
        wire = "cast_only",
        labelEn = "Cast-Only (Ambient)",
        labelDe = "Nur Cast (Ambient)",
        descriptionEn = "Chromecast-style screensaver; control & cast everything from your phone",
        descriptionDe = "Chromecast-Bildschirmschoner; Steuerung & Cast komplett vom Handy",
    ),
    ;

    fun localizedLabel(language: String): String =
        if (language.lowercase().startsWith("de")) labelDe else labelEn

    fun localizedDescription(language: String): String =
        if (language.lowercase().startsWith("de")) descriptionDe else descriptionEn

    companion object {
        fun fromWire(raw: String?): TvOperatingMode = when (raw?.trim()?.lowercase()) {
            "cast_only", "cast-only", "castonly", "ambient_only", "chromecast" -> CAST_ONLY
            else -> FULL_TV
        }
    }
}

/**
 * Persisted startup mode for Desktop hosts (Windows/Linux).
 * Defaults to [DESKTOP] so normal PC usage stays unchanged unless opted into Big Picture / Cast-Only.
 */
enum class DesktopStartupMode(
    val wire: String,
    val labelEn: String,
    val labelDe: String,
) {
    DESKTOP("desktop", "Desktop (Default)", "Desktop (Standard)"),
    TV_BIG_PICTURE("tv", "TV (Big Picture)", "TV (Big Picture)"),
    CAST_ONLY("cast_only", "Cast-Only (Ambient)", "Nur Cast (Ambient)"),
    ;

    fun localizedLabel(language: String): String =
        if (language.lowercase().startsWith("de")) labelDe else labelEn

    companion object {
        fun fromWire(raw: String?): DesktopStartupMode = when (raw?.trim()?.lowercase()) {
            "tv", "big_picture", "big-picture", "tv_big_picture", "couch" -> TV_BIG_PICTURE
            "cast_only", "cast-only", "castonly", "ambient", "chromecast" -> CAST_ONLY
            else -> DESKTOP
        }
    }
}

/** Monitor selection policy when entering fullscreen TV / Cast-Only mode on multi-monitor PCs. */
enum class FullscreenMonitorTarget(
    val wire: String,
    val labelEn: String,
    val labelDe: String,
) {
    CURRENT("current", "Current Monitor", "Aktueller Monitor"),
    PRIMARY("primary", "Primary Monitor", "Primärer Monitor"),
    REMEMBERED("remembered", "Remembered Monitor", "Gemerkter Monitor"),
    ;

    fun localizedLabel(language: String): String =
        if (language.lowercase().startsWith("de")) labelDe else labelEn

    companion object {
        fun fromWire(raw: String?): FullscreenMonitorTarget = when (raw?.trim()?.lowercase()) {
            "primary", "main" -> PRIMARY
            "remembered", "saved", "last" -> REMEMBERED
            else -> CURRENT
        }
    }
}

/** Channel through which first-run setup was completed. */
enum class SetupCompletionChannel(val wire: String) {
    LOCAL_REMOTE("local_remote"),
    PHONE_QR_ZERO_TOUCH("phone_qr_zero_touch"),
}

/**
 * Canonical policy for auto-selecting the TV operating mode during first-run setup:
 * - Zero-touch QR completion (no remote/keyboard/CEC interaction on TV) defaults to [TvOperatingMode.CAST_ONLY].
 * - Setup with local remote/keyboard/CEC interaction defaults to [TvOperatingMode.FULL_TV], while
 *   presenting both options in the final setup step.
 */
object TvModeSelectionPolicy {
    fun defaultModeForSetup(
        hadLocalRemoteInteraction: Boolean,
        completionChannel: SetupCompletionChannel,
    ): TvOperatingMode = if (!hadLocalRemoteInteraction && completionChannel == SetupCompletionChannel.PHONE_QR_ZERO_TOUCH) {
        TvOperatingMode.CAST_ONLY
    } else {
        TvOperatingMode.FULL_TV
    }

    fun resolveFinalMode(
        explicitChoice: TvOperatingMode?,
        hadLocalRemoteInteraction: Boolean,
        completionChannel: SetupCompletionChannel,
    ): TvOperatingMode = explicitChoice ?: defaultModeForSetup(hadLocalRemoteInteraction, completionChannel)
}

/**
 * Toggleable receiver protocols exposed by Linux TV OS, HA Add-on, Desktop, and Android TV.
 * `castOnlyMode` is strictly opt-in (`false` by default).
 */
data class CastReceiverConfig(
    val castOnlyMode: Boolean = false,
    val spotifyConnectEnabled: Boolean = true,
    val youtubeLoungeEnabled: Boolean = true,
    val dlnaDmrEnabled: Boolean = true,
    val airplayEnabled: Boolean = false,
    val screenMirrorEnabled: Boolean = true,
) {
    val operatingMode: TvOperatingMode
        get() = if (castOnlyMode) TvOperatingMode.CAST_ONLY else TvOperatingMode.FULL_TV

    fun withOperatingMode(mode: TvOperatingMode): CastReceiverConfig =
        copy(castOnlyMode = mode == TvOperatingMode.CAST_ONLY)

    fun activeProtocolLabels(): List<String> = buildList {
        add("Cevlon Cast")
        if (screenMirrorEnabled) add("Screen Mirror")
        if (spotifyConnectEnabled) add("Spotify Connect")
        if (youtubeLoungeEnabled) add("YouTube Lounge")
        if (dlnaDmrEnabled) add("DLNA")
        if (airplayEnabled) add("AirPlay")
    }

    fun toMap(): Map<String, Boolean> = mapOf(
        "cast_only_mode" to castOnlyMode,
        "enable_spotify_connect" to spotifyConnectEnabled,
        "enable_youtube_lounge" to youtubeLoungeEnabled,
        "enable_dlna_dmr" to dlnaDmrEnabled,
        "enable_airplay" to airplayEnabled,
        "enable_screen_mirror" to screenMirrorEnabled,
    )

    companion object {
        fun fromMap(map: Map<String, Any?>): CastReceiverConfig = CastReceiverConfig(
            castOnlyMode = (map["cast_only_mode"] as? Boolean) ?: false,
            spotifyConnectEnabled = (map["enable_spotify_connect"] as? Boolean) ?: true,
            youtubeLoungeEnabled = (map["enable_youtube_lounge"] as? Boolean) ?: true,
            dlnaDmrEnabled = (map["enable_dlna_dmr"] as? Boolean) ?: true,
            airplayEnabled = (map["enable_airplay"] as? Boolean) ?: false,
            screenMirrorEnabled = (map["enable_screen_mirror"] as? Boolean) ?: true,
        )
    }
}
