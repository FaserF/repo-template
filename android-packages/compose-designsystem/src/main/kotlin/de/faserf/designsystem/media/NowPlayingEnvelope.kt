// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.runtime.Immutable

enum class NowPlayingSource {
    NONE,
    MUSIC,
    VIDEO,
    CINEMA,
    SYSTEM_MEDIA,
    REMOTE_DEVICE,
}

enum class MiniPlayerPresentation {
    TV_TOP_PILL,
    PHONE_DOCK_ISLAND,
    OVERLAY_BAR,
}

/**
 * Single cross-surface playback envelope unifying Music Hub, Video Hub, Cinema `:player`,
 * and platform `MediaSession` playback.
 */
@Immutable
data class NowPlayingEnvelope(
    val source: NowPlayingSource = NowPlayingSource.NONE,
    val title: String = "",
    val subtitle: String = "",
    val artworkUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val mediaId: String = "",
    val streamUrl: String = "",
    val packageName: String = "",
    val canSwitchAudioVideo: Boolean = false,
    val canSkipPrev: Boolean = false,
    val canSkipNext: Boolean = false,
    val isRetained: Boolean = false,
    val canDismiss: Boolean = false,
    val sessionFingerprint: String = "",
    val controlKind: MediaControlKind = MediaControlKind.MUSIC,
    val targetDeviceId: String = "",
    val targetDeviceName: String = "",
    val targetDeviceKind: TargetDeviceKind = TargetDeviceKind.LOCAL,
    val appLabel: String = "",
    val canSeek: Boolean = true,
    val canHandoff: Boolean = false,
    val handoffHint: String = "",
    val volumePercent: Int? = null,
    val isMuted: Boolean = false,
    val playbackSpeed: Float = 1.0f,
) {
    val isActive: Boolean get() = source != NowPlayingSource.NONE && (title.isNotBlank() || source == NowPlayingSource.REMOTE_DEVICE)

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val sourceLabel: String
        get() = when (source) {
            NowPlayingSource.MUSIC -> "Music"
            NowPlayingSource.VIDEO -> "Video"
            NowPlayingSource.CINEMA -> "Media"
            NowPlayingSource.SYSTEM_MEDIA -> "Media"
            NowPlayingSource.REMOTE_DEVICE -> targetDeviceName.ifBlank { "TV" }
            NowPlayingSource.NONE -> ""
        }

    companion object {
        val Empty = NowPlayingEnvelope()
    }
}

/**
 * Priority resolver for [NowPlayingEnvelope]:
 * 1. Actively playing source wins in order: CINEMA -> VIDEO -> MUSIC -> SYSTEM_MEDIA.
 * 2. Otherwise paused source wins in order: MUSIC -> VIDEO -> CINEMA -> SYSTEM_MEDIA.
 */
fun resolveNowPlayingEnvelope(
    music: NowPlayingEnvelope? = null,
    video: NowPlayingEnvelope? = null,
    cinema: NowPlayingEnvelope? = null,
    systemMedia: NowPlayingEnvelope? = null,
): NowPlayingEnvelope {
    val candidates = listOfNotNull(cinema, video, music, systemMedia).filter { it.isActive }
    candidates.firstOrNull { it.isPlaying }?.let { return it }
    val pausedOrder = listOfNotNull(music, video, cinema, systemMedia).filter { it.isActive }
    return pausedOrder.firstOrNull() ?: NowPlayingEnvelope.Empty
}
