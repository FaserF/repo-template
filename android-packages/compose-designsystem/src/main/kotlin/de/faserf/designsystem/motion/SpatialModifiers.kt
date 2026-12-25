package de.faserf.designsystem.motion

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Applies a subtle barrel curve tilt up to [maxAngleDeg] (`18°`) as items scroll near viewport edges.
 * Uses `graphicsLayer` with zero recompositions.
 */
fun Modifier.barrelScrollCurve(
    normalizedDistanceFromCenter: Float,
    maxAngleDeg: Float = 18f,
): Modifier = graphicsLayer {
    val clamped = normalizedDistanceFromCenter.coerceIn(-1f, 1f)
    rotationX = -clamped * maxAngleDeg
    val scale = 1f - kotlin.math.abs(clamped) * 0.06f
    scaleX = scale
    scaleY = scale
    cameraDistance = 12f * density
}

/**
 * Lifecycle-bound low-pass parallax tilt (`0.30f` smoothing factor).
 * Registers strictly on `ON_START` and unregisters on `ON_STOP` -> `0%` background battery drain.
 */
@Stable
class ParallaxSensorState(private val alpha: Float = 0.30f) {
    var tiltX by mutableFloatStateOf(0f)
        private set
    var tiltY by mutableFloatStateOf(0f)
        private set

    fun ingestSample(rawX: Float, rawY: Float) {
        val nx = (rawX / 9.81f).coerceIn(-1f, 1f)
        val ny = (rawY / 9.81f).coerceIn(-1f, 1f)
        val nextX = tiltX + alpha * (nx - tiltX)
        val nextY = tiltY + alpha * (ny - tiltY)
        if (kotlin.math.abs(nextX - tiltX) >= 0.0045f) tiltX = nextX
        if (kotlin.math.abs(nextY - tiltY) >= 0.0045f) tiltY = nextY
    }

    fun reset() {
        tiltX = 0f
        tiltY = 0f
    }
}

@Composable
fun rememberParallaxSensorState(enabled: Boolean = true): ParallaxSensorState {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state = remember { ParallaxSensorState() }

    DisposableEffect(context, lifecycleOwner, enabled) {
        if (!enabled) {
            state.reset()
            return@DisposableEffect onDispose {}
        }
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size >= 2) state.ingestSample(event.values[0], event.values[1])
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        fun start() {
            if (manager != null && sensor != null) {
                runCatching { manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI) }
            }
        }
        fun stop() {
            runCatching { manager?.unregisterListener(listener) }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> start()
                Lifecycle.Event.ON_STOP -> stop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start()
        onDispose {
            stop()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    return state
}
