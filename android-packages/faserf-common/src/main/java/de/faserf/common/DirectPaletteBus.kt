// SPDX-License-Identifier: MIT
package de.faserf.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Direct in-process Ambilight palette pushed by the TV Launcher or Screensaver
 * (`HermesTvDreamService`), bypassing MediaProjection to save CPU and power.
 */
data class DirectAmbilightPalette(
    val source: String,
    val dominantRgb: Int,
    val leftRgb: Int = dominantRgb,
    val rightRgb: Int = dominantRgb,
    val topRgb: Int = dominantRgb,
    val brightnessScale: Float = 1.0f,
    val transitionSeconds: Double = 5.0,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun normalized(): DirectAmbilightPalette = copy(
        source = source.trim().lowercase(),
        brightnessScale = brightnessScale.coerceIn(0.05f, 1.20f),
        transitionSeconds = transitionSeconds.coerceIn(0.5, 30.0),
    )
}

/**
 * Source-isolated palette bus shared between `HermesTvDreamService`, `TvShellCoordinator`,
 * and `AmbilightController`. Calling [clear] only clears if [source] currently owns the bus.
 */
object DirectPaletteBus {
    private val _state = MutableStateFlow<DirectAmbilightPalette?>(null)
    val state: StateFlow<DirectAmbilightPalette?> = _state.asStateFlow()

    @Synchronized
    fun publish(palette: DirectAmbilightPalette) {
        _state.value = palette.normalized()
    }

    @Synchronized
    fun updateBrightnessScale(source: String, brightnessScale: Float, transitionSeconds: Double = 8.0) {
        val current = _state.value ?: return
        if (!current.source.equals(source.trim(), ignoreCase = true)) return
        _state.value = current.copy(
            brightnessScale = brightnessScale.coerceIn(0.05f, 1.20f),
            transitionSeconds = transitionSeconds.coerceIn(0.5, 30.0),
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    @Synchronized
    fun clear(source: String) {
        val current = _state.value ?: return
        if (current.source.equals(source.trim(), ignoreCase = true)) {
            _state.value = null
        }
    }

    @Synchronized
    fun resetForTest() {
        _state.value = null
    }
}
