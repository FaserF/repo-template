// SPDX-License-Identifier: MIT
package de.faserf.cast.receivers

/**
 * Unified events emitted by external cast receivers (YouTube Lounge MDX, DLNA DMR,
 * AirPlay bridge, and `/ws/cast` H.264+PCM screen/audio mirror).
 */
sealed interface IncomingExternalCastEvent {
    val sourceProtocol: String

    data class PlayUrl(
        override val sourceProtocol: String,
        val url: String,
        val title: String = "",
        val artist: String = "",
        val artworkUrl: String = "",
        val mimeType: String = "",
        val startPositionMs: Long = 0L,
    ) : IncomingExternalCastEvent

    data class PlayYouTubeVideo(
        val videoId: String,
        val listId: String = "",
        val startSeconds: Long = 0L,
        val title: String = "",
        override val sourceProtocol: String = "youtube_lounge",
    ) : IncomingExternalCastEvent

    data class Play(override val sourceProtocol: String) : IncomingExternalCastEvent
    data class Pause(override val sourceProtocol: String) : IncomingExternalCastEvent
    data class Stop(override val sourceProtocol: String) : IncomingExternalCastEvent
    data class SeekMs(override val sourceProtocol: String, val positionMs: Long) : IncomingExternalCastEvent
    data class SetVolume(override val sourceProtocol: String, val volumePercent: Int) : IncomingExternalCastEvent

    data class ScreenMirrorFrame(
        val isAudio: Boolean,
        val timestampUs: Long,
        val payload: ByteArray,
        override val sourceProtocol: String = "ws_cast_mirror",
    ) : IncomingExternalCastEvent

    data class ScreenMirrorStopped(
        override val sourceProtocol: String = "ws_cast_mirror",
    ) : IncomingExternalCastEvent

    data class PairingCodeUpdated(
        val code: String,
        override val sourceProtocol: String = "youtube_lounge",
    ) : IncomingExternalCastEvent
}

/** Callback implemented by host players (`mpv` on Linux/Desktop, Cinema/Video/Music on Android TV). */
fun interface ExternalCastReceiverCallback {
    fun onExternalCastEvent(event: IncomingExternalCastEvent)
}

/** Live playback state snapshot returned to DLNA / YouTube Lounge senders for smart sync. */
data class ExternalCastPlaybackState(
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volumePercent: Int = 100,
    val currentUri: String = "",
    val currentTitle: String = "",
)
