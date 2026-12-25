// SPDX-License-Identifier: MIT
package de.faserf.notify.android.eyecare

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import de.faserf.notify.eyecare.CircadianTargetState

data class EyeCareDriverStatus(
    val mode: String,
    val active: Boolean,
    val kelvin: Int,
    val extraDimPct: Int,
    val grayscaleActive: Boolean,
    val overlayAttached: Boolean,
    val hasWriteSecureSettings: Boolean,
    val hasOverlayPermission: Boolean,
    val hasNativeNightDisplay: Boolean,
)

/**
 * Hybrid eye-care driver:
 * - On phones/devices supporting native Night Display with `WRITE_SECURE_SETTINGS`, drives
 *   zero-overhead hardware settings (`night_display_*`, `reduce_bright_colors_*`, optional
 *   `accessibility_display_daltonizer` wind-down grayscale), snapshotting & restoring user state.
 * - On Android TV (where Night Display is typically unavailable) or unprivileged phones,
 *   renders a single non-focusable, touch-transparent `TYPE_APPLICATION_OVERLAY` scrim.
 */
class HybridEyeCareDriver(
    context: Context,
    private val isTvDevice: Boolean,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = appContext.getSystemService(WindowManager::class.java)
    private var overlayView: View? = null
    private var lastAppliedArgb: Int = 0

    private var hardwareSnapshotTaken: Boolean = false
    private var origNightActivated: Int? = null
    private var origNightTemp: Int? = null
    private var origReduceBright: Int? = null
    private var origReduceBrightLevel: Int? = null
    private var origDaltonizerEnabled: Int? = null
    private var origDaltonizerMode: Int? = null
    private var lastDriverMode: String = "idle"
    private var lastStatus = EyeCareDriverStatus(
        mode = "idle",
        active = false,
        kelvin = 6500,
        extraDimPct = 0,
        grayscaleActive = false,
        overlayAttached = false,
        hasWriteSecureSettings = false,
        hasOverlayPermission = false,
        hasNativeNightDisplay = false,
    )

    val currentStatus: EyeCareDriverStatus get() = lastStatus

    fun canWriteSecureSettings(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun canDrawOverlay(): Boolean = Settings.canDrawOverlays(appContext)

    fun hasNativeNightDisplay(): Boolean {
        if (isTvDevice) return false
        val res = appContext.resources
        val id = res.getIdentifier("config_nightDisplayAvailable", "bool", "android")
        return if (id != 0) runCatching { res.getBoolean(id) }.getOrDefault(false) else true
    }

    fun maxSafeOverlayAlpha(): Float = if (Build.VERSION.SDK_INT >= 31) 0.72f else 0.85f

    fun apply(state: CircadianTargetState) {
        val canSecure = canWriteSecureSettings()
        val canOverlay = canDrawOverlay()
        val nativeAvailable = hasNativeNightDisplay()
        val useHardware = nativeAvailable && canSecure

        if (!state.active) {
            removeOverlay()
            if (hardwareSnapshotTaken && canSecure) {
                restoreHardwareSnapshot()
            }
            lastDriverMode = if (state.cinemaPaused) "cinema_pause" else "off"
            lastStatus = EyeCareDriverStatus(
                mode = lastDriverMode,
                active = false,
                kelvin = 6500,
                extraDimPct = 0,
                grayscaleActive = false,
                overlayAttached = false,
                hasWriteSecureSettings = canSecure,
                hasOverlayPermission = canOverlay,
                hasNativeNightDisplay = nativeAvailable,
            )
            return
        }

        var grayscaleOn = false
        if (useHardware) {
            removeOverlay()
            grayscaleOn = applyHardware(state)
            lastDriverMode = "hardware_native"
        } else if (canOverlay) {
            applyOverlay(state.overlayArgb)
            lastDriverMode = if (isTvDevice) "tv_overlay" else "overlay_fallback"
        } else {
            lastDriverMode = "permission_missing"
        }

        lastStatus = EyeCareDriverStatus(
            mode = lastDriverMode,
            active = state.active && (useHardware || overlayView != null),
            kelvin = state.kelvin,
            extraDimPct = (state.extraDimFraction * 100f).toInt(),
            grayscaleActive = grayscaleOn,
            overlayAttached = overlayView != null,
            hasWriteSecureSettings = canSecure,
            hasOverlayPermission = canOverlay,
            hasNativeNightDisplay = nativeAvailable,
        )
    }

    fun release() {
        removeOverlay()
        if (hardwareSnapshotTaken && canWriteSecureSettings()) {
            restoreHardwareSnapshot()
        }
    }

    private fun applyHardware(state: CircadianTargetState): Boolean {
        val cr = appContext.contentResolver
        if (!hardwareSnapshotTaken) {
            origNightActivated = getSecureInt(cr, KEY_NIGHT_DISPLAY_ACTIVATED)
            origNightTemp = getSecureInt(cr, KEY_NIGHT_DISPLAY_TEMP)
            origReduceBright = getSecureInt(cr, KEY_REDUCE_BRIGHT_ACTIVATED)
            origReduceBrightLevel = getSecureInt(cr, KEY_REDUCE_BRIGHT_LEVEL)
            origDaltonizerEnabled = getSecureInt(cr, KEY_DALTONIZER_ENABLED)
            origDaltonizerMode = getSecureInt(cr, KEY_DALTONIZER_MODE)
            hardwareSnapshotTaken = true
        }
        runCatching {
            Settings.Secure.putInt(cr, KEY_NIGHT_DISPLAY_ACTIVATED, 1)
            Settings.Secure.putInt(cr, KEY_NIGHT_DISPLAY_TEMP, state.kelvin.coerceIn(1800, 6500))
        }
        runCatching {
            val dimActive = state.extraDimFraction >= 0.03f
            Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_ACTIVATED, if (dimActive) 1 else 0)
            if (dimActive) {
                val level = (state.extraDimFraction * 100f).toInt().coerceIn(10, 70)
                Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_LEVEL, level)
            }
        }
        val wantGrayscale = state.grayscaleRequested
        runCatching {
            if (wantGrayscale) {
                Settings.Secure.putInt(cr, KEY_DALTONIZER_MODE, 0)
                Settings.Secure.putInt(cr, KEY_DALTONIZER_ENABLED, 1)
            } else if (origDaltonizerEnabled != null) {
                Settings.Secure.putInt(cr, KEY_DALTONIZER_ENABLED, origDaltonizerEnabled ?: 0)
                origDaltonizerMode?.let { Settings.Secure.putInt(cr, KEY_DALTONIZER_MODE, it) }
            }
        }
        return wantGrayscale
    }

    private fun restoreHardwareSnapshot() {
        val cr = appContext.contentResolver
        runCatching { origNightActivated?.let { Settings.Secure.putInt(cr, KEY_NIGHT_DISPLAY_ACTIVATED, it) } }
        runCatching { origNightTemp?.let { Settings.Secure.putInt(cr, KEY_NIGHT_DISPLAY_TEMP, it) } }
        runCatching { origReduceBright?.let { Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_ACTIVATED, it) } }
        runCatching { origReduceBrightLevel?.let { Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_LEVEL, it) } }
        runCatching { origDaltonizerEnabled?.let { Settings.Secure.putInt(cr, KEY_DALTONIZER_ENABLED, it) } }
        runCatching { origDaltonizerMode?.let { Settings.Secure.putInt(cr, KEY_DALTONIZER_MODE, it) } }
        hardwareSnapshotTaken = false
    }

    private fun applyOverlay(argb: Int) {
        if (argb == 0) {
            removeOverlay()
            return
        }
        runOnMain {
            val existing = overlayView
            if (existing != null) {
                if (lastAppliedArgb != argb) {
                    existing.setBackgroundColor(argb)
                    lastAppliedArgb = argb
                }
                return@runOnMain
            }
            if (!canDrawOverlay()) return@runOnMain
            val view = View(appContext).apply {
                setBackgroundColor(argb)
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            val params = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT,
            ).apply {
                title = "FaserF EyeCare Filter"
                if (Build.VERSION.SDK_INT >= 31) {
                    alpha = 0.99f
                }
            }
            runCatching {
                windowManager.addView(view, params)
                overlayView = view
                lastAppliedArgb = argb
            }
        }
    }

    private fun removeOverlay() {
        runOnMain {
            overlayView?.let { v ->
                runCatching { windowManager.removeViewImmediate(v) }
            }
            overlayView = null
            lastAppliedArgb = 0
        }
    }

    private fun getSecureInt(cr: android.content.ContentResolver, key: String): Int? =
        runCatching { Settings.Secure.getInt(cr, key) }.getOrNull()

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    companion object {
        private const val KEY_NIGHT_DISPLAY_ACTIVATED = "night_display_activated"
        private const val KEY_NIGHT_DISPLAY_TEMP = "night_display_color_temperature"
        private const val KEY_REDUCE_BRIGHT_ACTIVATED = "reduce_bright_colors_activated"
        private const val KEY_REDUCE_BRIGHT_LEVEL = "reduce_bright_colors_level"
        private const val KEY_DALTONIZER_ENABLED = "accessibility_display_daltonizer_enabled"
        private const val KEY_DALTONIZER_MODE = "accessibility_display_daltonizer"

        fun formatArgbHex(argb: Int): String = String.format("#%08X", argb)
        fun isTransparent(argb: Int): Boolean = Color.alpha(argb) == 0
    }
}
