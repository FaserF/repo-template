// SPDX-License-Identifier: MIT
package de.faserf.cast.receivers

/**
 * Target native Virtual App selected when an incoming Cast / Connect session arrives.
 * Zero generic cast UI: Cevlon always launches and steers the integrated native app.
 */
enum class VirtualAppCastTarget(
    val wire: String,
    val labelEn: String,
    val labelDe: String,
) {
    AUTO("auto", "Auto (Match Content)", "Auto (Nach Inhalt)"),
    VIDEO_HUB("video_hub", "Video Hub (SmartTube-style)", "Video Hub (SmartTube-Stil)"),
    MUSIC_HUB("music_hub", "Music Hub (Spotify-style)", "Music Hub (Spotify-Stil)"),
    CINEMA("cinema", "Cinema (Jellyfin/Media)", "Cinema (Jellyfin/Medien)"),
    SHORTS_HUB("shorts_hub", "Shorts Hub", "Shorts Hub"),
    EXTERNAL("external", "External App", "Externe App"),
    ;

    fun localizedLabel(language: String): String =
        if (language.lowercase().startsWith("de")) labelDe else labelEn

    companion object {
        fun fromWire(raw: String?): VirtualAppCastTarget = when (raw?.trim()?.lowercase()) {
            "video", "video_hub", "youtube", "smarttube" -> VIDEO_HUB
            "music", "music_hub", "spotify", "audio" -> MUSIC_HUB
            "cinema", "jellyfin", "movie" -> CINEMA
            "shorts", "shorts_hub" -> SHORTS_HUB
            "external" -> EXTERNAL
            else -> AUTO
        }
    }
}

/** User-configurable preferred native Virtual App per incoming cast protocol. */
data class ProtocolTargetPreferences(
    val youtubeTarget: VirtualAppCastTarget = VirtualAppCastTarget.VIDEO_HUB,
    val spotifyTarget: VirtualAppCastTarget = VirtualAppCastTarget.MUSIC_HUB,
    val dlnaTarget: VirtualAppCastTarget = VirtualAppCastTarget.AUTO,
    val shortsTarget: VirtualAppCastTarget = VirtualAppCastTarget.SHORTS_HUB,
) {
    fun toMap(): Map<String, String> = mapOf(
        "youtube_target_app" to youtubeTarget.wire,
        "spotify_target_app" to spotifyTarget.wire,
        "dlna_target_app" to dlnaTarget.wire,
        "shorts_target_app" to shortsTarget.wire,
    )

    companion object {
        fun fromMap(map: Map<String, Any?>): ProtocolTargetPreferences = ProtocolTargetPreferences(
            youtubeTarget = VirtualAppCastTarget.fromWire(map["youtube_target_app"] as? String).let {
                if (it == VirtualAppCastTarget.AUTO) VirtualAppCastTarget.VIDEO_HUB else it
            },
            spotifyTarget = VirtualAppCastTarget.fromWire(map["spotify_target_app"] as? String).let {
                if (it == VirtualAppCastTarget.AUTO) VirtualAppCastTarget.MUSIC_HUB else it
            },
            dlnaTarget = VirtualAppCastTarget.fromWire(map["dlna_target_app"] as? String),
            shortsTarget = VirtualAppCastTarget.fromWire(map["shorts_target_app"] as? String).let {
                if (it == VirtualAppCastTarget.AUTO) VirtualAppCastTarget.SHORTS_HUB else it
            },
        )
    }
}

/**
 * Configurable policy governing when a launched native Virtual App returns to Ambient/Home
 * after playback stops or remains paused.
 */
data class CastIdleReturnPolicy(
    val returnToAmbientOnStopSec: Int = 30,
    val returnToAmbientOnPauseSec: Int = 300,
    val returnInFullTvMode: Boolean = false,
    val returnInDesktopMode: Boolean = false,
    val autoWakeAndBringToFront: Boolean = true,
)

/**
 * Centralized pure-JVM router mapping Cast/Connect events onto Cevlon's native Virtual Apps
 * (Spotify Connect & SmartTube style) and evaluating configurable Ambient return rules.
 */
object NativeVirtualAppCastRouter {
    private val AUDIO_EXTENSIONS = listOf(".mp3", ".flac", ".ogg", ".opus", ".m4a", ".wav", ".aac")

    fun isYouTubeShortsUrl(urlOrId: String): Boolean {
        val lower = urlOrId.lowercase()
        return lower.contains("/shorts/") || lower.contains("youtube.com/shorts")
    }

    fun isYouTubeUrl(urlOrId: String): Boolean {
        val lower = urlOrId.lowercase()
        return lower.contains("youtube.com/") || lower.contains("youtu.be/") || lower.contains("music.youtube.com/")
    }

    fun isAudioUrlOrMime(url: String, mimeType: String = ""): Boolean {
        val mime = mimeType.lowercase()
        if (mime.startsWith("audio/")) return true
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return AUDIO_EXTENSIONS.any { path.endsWith(it) }
    }

    fun resolveTarget(
        event: IncomingExternalCastEvent,
        prefs: ProtocolTargetPreferences = ProtocolTargetPreferences(),
    ): VirtualAppCastTarget = when (event) {
        is IncomingExternalCastEvent.PlayYouTubeVideo -> {
            if (isYouTubeShortsUrl(event.videoId)) prefs.shortsTarget
            else if (prefs.youtubeTarget == VirtualAppCastTarget.AUTO) VirtualAppCastTarget.VIDEO_HUB
            else prefs.youtubeTarget
        }
        is IncomingExternalCastEvent.PlayUrl -> when {
            event.sourceProtocol.equals("spotify_connect", ignoreCase = true) ->
                if (prefs.spotifyTarget == VirtualAppCastTarget.AUTO) VirtualAppCastTarget.MUSIC_HUB else prefs.spotifyTarget
            isYouTubeShortsUrl(event.url) ->
                if (prefs.shortsTarget == VirtualAppCastTarget.AUTO) VirtualAppCastTarget.SHORTS_HUB else prefs.shortsTarget
            isYouTubeUrl(event.url) ->
                if (prefs.youtubeTarget == VirtualAppCastTarget.AUTO) VirtualAppCastTarget.VIDEO_HUB else prefs.youtubeTarget
            prefs.dlnaTarget != VirtualAppCastTarget.AUTO -> prefs.dlnaTarget
            isAudioUrlOrMime(event.url, event.mimeType) -> VirtualAppCastTarget.MUSIC_HUB
            else -> VirtualAppCastTarget.CINEMA
        }
        is IncomingExternalCastEvent.QueueAdd -> when {
            event.sourceProtocol.equals("spotify_connect", ignoreCase = true) ->
                if (prefs.spotifyTarget == VirtualAppCastTarget.AUTO) VirtualAppCastTarget.MUSIC_HUB else prefs.spotifyTarget
            event.sourceProtocol.equals("youtube_lounge", ignoreCase = true) ->
                if (prefs.youtubeTarget == VirtualAppCastTarget.AUTO) VirtualAppCastTarget.VIDEO_HUB else prefs.youtubeTarget
            isAudioUrlOrMime(event.uriOrId) -> VirtualAppCastTarget.MUSIC_HUB
            else -> VirtualAppCastTarget.CINEMA
        }
        else -> VirtualAppCastTarget.AUTO
    }

    fun shouldReturnToAmbient(
        isCastOnlyMode: Boolean,
        isFullTvMode: Boolean,
        isDesktopMode: Boolean,
        isPlaying: Boolean,
        isPaused: Boolean,
        idleMs: Long,
        policy: CastIdleReturnPolicy = CastIdleReturnPolicy(),
    ): Boolean {
        if (isPlaying) return false
        val modeEligible = isCastOnlyMode ||
            (isFullTvMode && policy.returnInFullTvMode) ||
            (isDesktopMode && policy.returnInDesktopMode)
        if (!modeEligible) return false
        val thresholdSec = if (isPaused) policy.returnToAmbientOnPauseSec else policy.returnToAmbientOnStopSec
        if (thresholdSec <= 0) return false
        return idleMs >= thresholdSec * 1000L
    }
}
