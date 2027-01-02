package de.faserf.designsystem.motion

import android.os.SystemClock
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw

/**
 * Draw-phase monotonic playback progress clock (zero Compose snapshot writes, zero recompositions).
 * Accepts an injectable [uptimeProvider] for pure-JVM unit tests without Robolectric.
 */
class PlaybackProgressClock(
    initialPositionMs: Long = 0L,
    initialDurationMs: Long = 0L,
    initialSpeed: Float = 0f,
    private val uptimeProvider: () -> Long = { SystemClock.uptimeMillis() },
) {
    @Volatile var anchorPositionMs: Long = initialPositionMs
        private set
    @Volatile var anchorUptimeMs: Long = uptimeProvider()
        private set
    @Volatile var durationMs: Long = initialDurationMs
        private set
    @Volatile var speed: Float = initialSpeed
        private set

    fun update(positionMs: Long, durationMs: Long, isPlaying: Boolean, playbackSpeed: Float = 1f) {
        anchorPositionMs = positionMs.coerceAtLeast(0L)
        anchorUptimeMs = uptimeProvider()
        this.durationMs = durationMs.coerceAtLeast(0L)
        speed = if (isPlaying) playbackSpeed.coerceAtLeast(0f) else 0f
    }

    fun currentPositionMs(nowUptimeMs: Long = uptimeProvider()): Long {
        val elapsed = (nowUptimeMs - anchorUptimeMs).coerceAtLeast(0L)
        val extrapolated = anchorPositionMs + (elapsed * speed).toLong()
        return if (durationMs > 0L) extrapolated.coerceIn(0L, durationMs) else extrapolated.coerceAtLeast(0L)
    }

    fun fraction(nowUptimeMs: Long = uptimeProvider()): Float {
        if (durationMs <= 0L) return 0f
        return (currentPositionMs(nowUptimeMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
}

/**
 * Imperative signal allowing a draw-only `Modifier.Node` to invalidate its draw layer
 * at 120Hz without triggering Compose recomposition.
 */
class DrawInvalidationSignal {
    private val listeners = mutableSetOf<() -> Unit>()

    fun register(callback: () -> Unit) {
        synchronized(listeners) { listeners.add(callback) }
    }

    fun unregister(callback: () -> Unit) {
        synchronized(listeners) { listeners.remove(callback) }
    }

    fun invalidate() {
        val snapshot = synchronized(listeners) { listeners.toList() }
        snapshot.forEach { it() }
    }
}

private class DrawInvalidationNode(
    var signal: DrawInvalidationSignal,
    var onDrawBlock: ContentDrawScope.() -> Unit,
) : Modifier.Node(), DrawModifierNode {
    private val callback: () -> Unit = { invalidateDraw() }

    override fun onAttach() {
        signal.register(callback)
    }

    override fun onDetach() {
        signal.unregister(callback)
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        onDrawBlock()
    }
}

private data class DrawInvalidationElement(
    val signal: DrawInvalidationSignal,
    val onDrawBlock: ContentDrawScope.() -> Unit,
) : ModifierNodeElement<DrawInvalidationNode>() {
    override fun create(): DrawInvalidationNode = DrawInvalidationNode(signal, onDrawBlock)
    override fun update(node: DrawInvalidationNode) {
        if (node.signal !== signal) {
            node.signal = signal
        }
        node.onDrawBlock = onDrawBlock
        node.invalidateDraw()
    }
}

/**
 * Registers an overlay draw pass driven by [signal] at 120Hz without recomposition.
 * Draws the wrapped node's content first, then invokes [onDraw] on top.
 */
fun Modifier.drawInvalidation(
    signal: DrawInvalidationSignal,
    onDraw: ContentDrawScope.() -> Unit,
): Modifier = this then DrawInvalidationElement(signal, onDraw)
