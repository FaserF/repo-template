package de.faserf.mediacore.engine

enum class DeckSlot { A, B }

data class DualDeckConfig(
    val transitionStyle: TransitionStyle = TransitionStyle.SMART,
    val crossfadeSeconds: Int = 4,
    val gaplessEnabled: Boolean = true,
    val skipSilenceEnabled: Boolean = false,
    val normalizeLufs: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val abLoopStartMs: Long? = null,
    val abLoopEndMs: Long? = null,
    val sleepTimerEndEpochMs: Long? = null,
)

data class DualDeckSnapshot(
    val activeDeck: DeckSlot = DeckSlot.A,
    val isCrossfading: Boolean = false,
    val prebufferedNext: Boolean = false,
    val transitionProgress: Float = 0f,
    val sleepFadeFactor: Float = 1.0f,
)

/**
 * Pure-JVM state machine orchestrating Dual-ExoPlayer pre-buffering (`T - crossfade - 4s`),
 * A-B looping, and exponential fade-out Sleep Timer without Android dependencies.
 */
class DualDeckStateMachine(var config: DualDeckConfig = DualDeckConfig()) {
    var snapshot: DualDeckSnapshot = DualDeckSnapshot()
        private set

    fun standbyDeck(): DeckSlot = if (snapshot.activeDeck == DeckSlot.A) DeckSlot.B else DeckSlot.A

    fun checkAbLoopSeekMs(positionMs: Long): Long? {
        val start = config.abLoopStartMs ?: return null
        val end = config.abLoopEndMs ?: return null
        if (end <= start) return null
        return if (positionMs >= end) start else null
    }

    fun computeSleepFadeFactor(nowEpochMs: Long, fadeWindowMs: Long = 30_000L): Float {
        val end = config.sleepTimerEndEpochMs ?: return 1.0f
        val remaining = end - nowEpochMs
        if (remaining <= 0L) return 0.0f
        if (remaining >= fadeWindowMs) return 1.0f
        val t = remaining.toFloat() / fadeWindowMs.toFloat()
        return t * t
    }

    fun tick(
        positionMs: Long,
        durationMs: Long,
        nowEpochMs: Long,
        outgoingAlbum: String = "",
        incomingAlbum: String = "",
    ): DualDeckSnapshot {
        val sleepFactor = computeSleepFadeFactor(nowEpochMs)
        val gaplessBypass = TransitionEngine.shouldUseGaplessBypass(
            config.gaplessEnabled, outgoingAlbum, incomingAlbum,
        )
        val xfadeMs = if (gaplessBypass || config.crossfadeSeconds <= 0) 0L else config.crossfadeSeconds * 1000L
        val prebufferLeadMs = xfadeMs + 4_000L
        val remainingMs = (durationMs - positionMs).coerceAtLeast(0L)

        val shouldPrebuffer = durationMs > 0L && remainingMs <= prebufferLeadMs
        val isCrossfading = xfadeMs > 0L && durationMs > xfadeMs && remainingMs <= xfadeMs
        val progress = if (isCrossfading) {
            (1f - remainingMs.toFloat() / xfadeMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        snapshot = snapshot.copy(
            prebufferedNext = shouldPrebuffer,
            isCrossfading = isCrossfading,
            transitionProgress = progress,
            sleepFadeFactor = sleepFactor,
        )
        return snapshot
    }

    fun commitDeckSwap(): DualDeckSnapshot {
        snapshot = DualDeckSnapshot(activeDeck = standbyDeck())
        return snapshot
    }
}
