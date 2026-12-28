// SPDX-License-Identifier: MIT
package de.faserf.wallpaperstyle

/**
 * Pure-Kotlin retention configuration for paused/stopped system MediaSessions
 * displayed across launcher Home surfaces (TV Split Hero Stage, Continue card, Mini-Player).
 */
data class MediaSessionRetentionConfig(
    val pauseGraceMs: Long = DEFAULT_PAUSE_GRACE_MS,
    val stopGraceMs: Long = DEFAULT_STOP_GRACE_MS,
) {
    companion object {
        const val DEFAULT_PAUSE_GRACE_MS: Long = 15L * 60_000L
        const val DEFAULT_STOP_GRACE_MS: Long = 5L * 60_000L
    }
}

/**
 * Normalized snapshot of a live platform `MediaController` evaluated by [MediaSessionRetentionPolicy].
 */
data class MediaSessionCandidate(
    val packageName: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val artworkUrl: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val state: MediaPlaybackStatus = MediaPlaybackStatus.IDLE,
    val canSkipPrev: Boolean = true,
    val canSkipNext: Boolean = true,
    val updatedAtMs: Long = 0L,
    val sessionAlive: Boolean = true,
    val hasArtworkBitmap: Boolean = false,
) {
    val hasMeaningfulMetadata: Boolean
        get() = title.isNotBlank() || artist.isNotBlank()

    val isEligibleForRetention: Boolean
        get() = hasMeaningfulMetadata || packageName.isNotBlank()

    val fingerprint: String
        get() = listOf(
            packageName.trim().lowercase(),
            title.trim().lowercase(),
            artist.trim().lowercase(),
        ).joinToString("|")
}

/**
 * Sticky session state produced by [MediaSessionRetentionPolicy.reconcile].
 * [isRetained] is true when the UI is holding a paused/stopped/destroyed session within grace.
 */
data class RetainedMediaSession(
    val candidate: MediaSessionCandidate,
    val isRetained: Boolean,
    val isResumableFromRetention: Boolean,
    val remainingGraceMs: Long,
) {
    val sessionFingerprint: String get() = candidate.fingerprint
}

/**
 * Deterministic sticky-session policy solving transient MediaSession drops on Android TV / Phone
 * when switching from a media app back to the launcher:
 * - Ranks live controllers so `PAUSED` with metadata always beats an empty `IDLE` session.
 * - Retains `PAUSED` sessions for [MediaSessionRetentionConfig.pauseGraceMs] (default 15 min).
 * - Retains `STOPPED` or destroyed/empty sessions for [MediaSessionRetentionConfig.stopGraceMs] (default 5 min).
 * - Honors explicit user dismissal per session fingerprint until playback resumes or track changes.
 */
object MediaSessionRetentionPolicy {
    fun selectPreferredIndex(candidates: List<MediaSessionCandidate>): Int {
        if (candidates.isEmpty()) return -1
        var bestIdx = 0
        var bestScore = rankScore(candidates[0])
        for (i in 1 until candidates.size) {
            val score = rankScore(candidates[i])
            if (score > bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun rankScore(c: MediaSessionCandidate): Int {
        val stateScore = when (c.state) {
            MediaPlaybackStatus.PLAYING -> 400
            MediaPlaybackStatus.PAUSED -> 300
            MediaPlaybackStatus.STOPPED -> 150
            MediaPlaybackStatus.IDLE -> 50
        }
        val metaBonus = if (c.title.isNotBlank()) 40 else if (c.artist.isNotBlank()) 20 else 0
        val artBonus = if (c.artworkUrl.isNotBlank() || c.hasArtworkBitmap) 5 else 0
        val pkgBonus = if (c.packageName.isNotBlank()) 2 else 0
        return stateScore + metaBonus + artBonus + pkgBonus
    }

    fun reconcile(
        previous: RetainedMediaSession?,
        incoming: MediaSessionCandidate?,
        dismissedFingerprint: String?,
        nowMs: Long,
        config: MediaSessionRetentionConfig = MediaSessionRetentionConfig(),
    ): RetainedMediaSession? {
        if (incoming != null && incoming.state == MediaPlaybackStatus.PLAYING && incoming.isEligibleForRetention) {
            val merged = mergeMissingMetadata(previous?.candidate, incoming)
            val stamped = merged.copy(updatedAtMs = nowMs, sessionAlive = true)
            return RetainedMediaSession(
                candidate = stamped,
                isRetained = false,
                isResumableFromRetention = false,
                remainingGraceMs = Long.MAX_VALUE,
            )
        }

        if (incoming != null && incoming.state == MediaPlaybackStatus.PAUSED && incoming.isEligibleForRetention) {
            val merged = mergeMissingMetadata(previous?.candidate, incoming)
            if (dismissedFingerprint != null && merged.fingerprint == dismissedFingerprint) {
                return null
            }
            val stamped = merged.copy(updatedAtMs = nowMs, sessionAlive = true)
            return RetainedMediaSession(
                candidate = stamped,
                isRetained = true,
                isResumableFromRetention = false,
                remainingGraceMs = config.pauseGraceMs.coerceAtLeast(0L),
            )
        }

        if (incoming != null && incoming.state == MediaPlaybackStatus.STOPPED && incoming.hasMeaningfulMetadata) {
            val merged = mergeMissingMetadata(previous?.candidate, incoming)
            if (dismissedFingerprint != null && merged.fingerprint == dismissedFingerprint) {
                return null
            }
            val prevSameTrack = previous?.candidate?.takeIf {
                it.fingerprint == merged.fingerprint && it.updatedAtMs > 0L
            }
            val anchorMs = if (prevSameTrack != null && prevSameTrack.state == MediaPlaybackStatus.STOPPED) {
                prevSameTrack.updatedAtMs
            } else {
                nowMs
            }
            val remaining = remainingMs(anchorMs, nowMs, config.stopGraceMs)
            if (remaining <= 0L) return null
            val stamped = merged.copy(updatedAtMs = anchorMs, sessionAlive = incoming.sessionAlive)
            return RetainedMediaSession(
                candidate = stamped,
                isRetained = true,
                isResumableFromRetention = true,
                remainingGraceMs = remaining,
            )
        }

        // Empty controller list, onSessionDestroyed, or IDLE incoming -> hold previous within grace.
        val prev = previous?.candidate ?: return null
        if (!prev.hasMeaningfulMetadata && prev.packageName.isBlank()) return null
        if (dismissedFingerprint != null && prev.fingerprint == dismissedFingerprint) return null

        val wasPausedOrPlaying = prev.state == MediaPlaybackStatus.PAUSED || prev.state == MediaPlaybackStatus.PLAYING
        val anchorMs = when {
            prev.state == MediaPlaybackStatus.PLAYING -> nowMs
            prev.updatedAtMs > 0L -> prev.updatedAtMs
            else -> nowMs
        }
        val graceWindow = if (wasPausedOrPlaying) config.pauseGraceMs else config.stopGraceMs
        val remaining = remainingMs(anchorMs, nowMs, graceWindow)
        if (remaining <= 0L) return null

        val nextState = if (wasPausedOrPlaying) MediaPlaybackStatus.PAUSED else MediaPlaybackStatus.STOPPED
        return RetainedMediaSession(
            candidate = prev.copy(
                state = nextState,
                updatedAtMs = anchorMs,
                sessionAlive = false,
            ),
            isRetained = true,
            isResumableFromRetention = true,
            remainingGraceMs = remaining,
        )
    }

    /** Clears [dismissedFingerprint] once the user starts playing or switches to a different track. */
    fun shouldClearDismissal(
        dismissedFingerprint: String?,
        incoming: MediaSessionCandidate?,
    ): Boolean {
        if (dismissedFingerprint == null || incoming == null) return false
        if (!incoming.isEligibleForRetention) return false
        if (incoming.state == MediaPlaybackStatus.PLAYING) return true
        return incoming.hasMeaningfulMetadata && incoming.fingerprint != dismissedFingerprint
    }

    fun computeEffectiveProgressMs(
        basePosMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        elapsedMs: Long,
    ): Long {
        val safeBase = basePosMs.coerceAtLeast(0L)
        val raw = if (isPlaying && elapsedMs > 0L) safeBase + elapsedMs else safeBase
        return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw
    }

    private fun remainingMs(anchorMs: Long, nowMs: Long, graceMs: Long): Long {
        if (anchorMs <= 0L || graceMs <= 0L) return 0L
        val age = (nowMs - anchorMs).coerceAtLeast(0L)
        return (graceMs - age).coerceAtLeast(0L)
    }

    private fun mergeMissingMetadata(
        previous: MediaSessionCandidate?,
        incoming: MediaSessionCandidate,
    ): MediaSessionCandidate {
        if (previous == null) return incoming
        val samePackage = previous.packageName.equals(incoming.packageName, ignoreCase = true)
        if (!samePackage) return incoming
        val incomingBlankTitle = incoming.title.isBlank()
        val sameTitle = incoming.title.equals(previous.title, ignoreCase = true)
        if (!incomingBlankTitle && !sameTitle) return incoming
        return incoming.copy(
            title = incoming.title.ifBlank { previous.title },
            artist = incoming.artist.ifBlank { previous.artist },
            album = incoming.album.ifBlank { previous.album },
            artworkUrl = incoming.artworkUrl.ifBlank { previous.artworkUrl },
            durationMs = if (incoming.durationMs > 0L) incoming.durationMs else previous.durationMs,
            positionMs = if (incoming.positionMs > 0L) incoming.positionMs else previous.positionMs,
            hasArtworkBitmap = incoming.hasArtworkBitmap || previous.hasArtworkBitmap,
        )
    }
}
