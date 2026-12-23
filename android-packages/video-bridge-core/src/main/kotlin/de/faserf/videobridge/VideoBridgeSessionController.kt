package de.faserf.videobridge

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.util.Log

/**
 * Lightweight transport and metadata wrapper around [MediaSessionManager] for active
 * video backend sessions. Gracefully degrades when NotificationListener access is absent.
 */
class VideoBridgeSessionController(
    private val context: Context,
    private val notificationListenerComponent: ComponentName? = null,
) {
    fun getActiveController(
        allowedPackages: Set<String> = VideoBridgePackages.ALL_VIDEO_PACKAGES,
    ): MediaController? {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return null
        val sessions = try {
            manager.getActiveSessions(notificationListenerComponent)
        } catch (e: SecurityException) {
            Log.d(TAG, "NotificationListener access unavailable for active video sessions", e)
            return null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed retrieving active media sessions", e)
            return null
        }
        val filtered = sessions.filter { it.packageName in allowedPackages }
        return filtered.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: filtered.firstOrNull()
    }

    fun getSnapshot(
        allowedPackages: Set<String> = VideoBridgePackages.ALL_VIDEO_PACKAGES,
    ): VideoSessionSnapshot? {
        val controller = getActiveController(allowedPackages) ?: return null
        val metadata = controller.metadata
        val playbackState = controller.playbackState
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        val artUri = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ART_URI)
        val durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
        val positionMs = playbackState?.position?.coerceAtLeast(0L) ?: 0L
        val stateCode = playbackState?.state ?: PlaybackState.STATE_NONE

        return snapshotFrom(
            packageName = controller.packageName,
            title = title,
            artistOrChannel = artist,
            albumArtUri = artUri,
            positionMs = positionMs,
            durationMs = durationMs,
            stateCode = stateCode,
        )
    }

    fun play(allowedPackages: Set<String> = VideoBridgePackages.ALL_VIDEO_PACKAGES): Boolean {
        val controller = getActiveController(allowedPackages) ?: return false
        return try {
            controller.transportControls.play()
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed invoking play on ${controller.packageName}", e)
            false
        }
    }

    fun pause(allowedPackages: Set<String> = VideoBridgePackages.ALL_VIDEO_PACKAGES): Boolean {
        val controller = getActiveController(allowedPackages) ?: return false
        return try {
            controller.transportControls.pause()
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed invoking pause on ${controller.packageName}", e)
            false
        }
    }

    fun next(allowedPackages: Set<String> = VideoBridgePackages.ALL_VIDEO_PACKAGES): Boolean {
        val controller = getActiveController(allowedPackages) ?: return false
        return try {
            controller.transportControls.skipToNext()
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed invoking skipToNext on ${controller.packageName}", e)
            false
        }
    }

    fun previous(allowedPackages: Set<String> = VideoBridgePackages.ALL_VIDEO_PACKAGES): Boolean {
        val controller = getActiveController(allowedPackages) ?: return false
        return try {
            controller.transportControls.skipToPrevious()
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed invoking skipToPrevious on ${controller.packageName}", e)
            false
        }
    }

    fun seekTo(
        positionMs: Long,
        allowedPackages: Set<String> = VideoBridgePackages.ALL_VIDEO_PACKAGES,
    ): Boolean {
        val controller = getActiveController(allowedPackages) ?: return false
        return try {
            controller.transportControls.seekTo(positionMs.coerceAtLeast(0L))
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed invoking seekTo on ${controller.packageName}", e)
            false
        }
    }

    companion object {
        private const val TAG = "VideoBridgeSessionCtrl"

        fun snapshotFrom(
            packageName: String,
            title: String?,
            artistOrChannel: String?,
            albumArtUri: String?,
            positionMs: Long,
            durationMs: Long,
            stateCode: Int,
        ): VideoSessionSnapshot = VideoSessionSnapshot(
            packageName = packageName,
            title = title?.trim()?.ifEmpty { null },
            artistOrChannel = artistOrChannel?.trim()?.ifEmpty { null },
            albumArtUri = albumArtUri?.trim()?.ifEmpty { null },
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            isPlaying = stateCode == PlaybackState.STATE_PLAYING,
            playbackStateCode = stateCode,
        )
    }
}
