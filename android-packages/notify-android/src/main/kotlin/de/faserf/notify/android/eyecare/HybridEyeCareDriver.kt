// SPDX-License-Identifier: MIT
package de.faserf.notify.android.eyecare

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import de.faserf.notify.eyecare.CircadianTargetState
import de.faserf.notify.eyecare.ManualOverrideGuard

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
    val activeBackendDetail: String = "",
    val permissionHint: String = "",
)

/**
 * Layered hybrid eye-care driver:
 * 1. Native Night Display (`WRITE_SECURE_SETTINGS`) when `config_nightDisplayAvailable` is true.
 * 2. Optional privileged `SurfaceFlinger` 4x4 hardware color matrix (Shizuku / Root) on Android TV.
 * 3. Safe `TYPE_APPLICATION_OVERLAY` fallback capped below Android's tapjacking limit (0.74f)
 *    with automatic pause on installers/settings and smooth ARGB transitions.
 */
class HybridEyeCareDriver(
    context: Context,
    private val isTvDevice: Boolean,
    privilegedShellExecutor: ((String) -> Boolean)? = null,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = appContext.getSystemService(WindowManager::class.java)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    private val hardwareColorDriver = TvHardwareColorDriver(privilegedShellExecutor)
    private val overrideGuard = ManualOverrideGuard()
    private var overlayView: View? = null
    private var overlayAnimator: ValueAnimator? = null
    private var lastAppliedArgb: Int = 0
    private var sensitivePackagePaused: Boolean = false
    private var lastEvaluatedState: CircadianTargetState = CircadianTargetState.INACTIVE

    private var hardwareSnapshotTaken: Boolean = false
    private var origNightActivated: Int? = null
    private var origNightTemp: Int? = null
    private var origReduceBright: Int? = null
    private var origReduceBrightLevel: Int? = null
    private var origDaltonizerMode: Int? = null
    private var weEnabledNight: Boolean = false
    private var weEnabledDim: Boolean = false
    private var weEnabledGrayscale: Boolean = false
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

    /** Returns `true` when Android Battery Saver owns display power/color settings. */
    fun isBatterySaverActive(): Boolean {
        val pmSave = runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(false)
        val globalSave = runCatching { Settings.Global.getInt(appContext.contentResolver, KEY_LOW_POWER, 0) == 1 }.getOrDefault(false)
        return pmSave || globalSave
    }

    /** Explicitly clears manual override holds (e.g. when the user toggles EyeCare back on). */
    fun clearManualOverrides() {
        overrideGuard.clearOverride(CH_NIGHT_DISPLAY)
        overrideGuard.clearOverride(CH_EXTRA_DIM)
        overrideGuard.clearOverride(CH_GRAYSCALE)
    }

    fun hasNativeNightDisplay(): Boolean {
        val res = appContext.resources
        val id = res.getIdentifier("config_nightDisplayAvailable", "bool", "android")
        return if (id != 0) runCatching { res.getBoolean(id) }.getOrDefault(false) else !isTvDevice
    }

    /** Kept strictly below Android 12+'s `0.80f` `maxObscuringOpacityForTouch` tapjacking gate. */
    fun maxSafeOverlayAlpha(): Float = if (Build.VERSION.SDK_INT >= 31) 0.74f else 0.78f

    /**
     * Immediately hides/restores the fallback overlay when a package installer, update screen,
     * or permission controller is in the foreground. Hardware tiers stay untouched.
     */
    fun setSensitivePackagePaused(paused: Boolean) {
        if (sensitivePackagePaused == paused) return
        sensitivePackagePaused = paused
        if (lastDriverMode == "tv_overlay" || lastDriverMode == "overlay_fallback" || overlayView != null) {
            if (paused) {
                runOnMain { overlayView?.visibility = View.GONE }
            } else if (lastEvaluatedState.active) {
                applyOverlay(lastEvaluatedState.overlayArgb)
            }
        }
    }

    fun apply(state: CircadianTargetState) {
        lastEvaluatedState = state
        val canSecure = canWriteSecureSettings()
        val canOverlay = canDrawOverlay()
        val nativeAvailable = hasNativeNightDisplay()
        val useHardware = nativeAvailable && canSecure

        // Hands-off while Android Battery Saver (low_power=1) owns the display.
        if (isBatterySaverActive()) {
            removeOverlay()
            if (hardwareColorDriver.isActive) hardwareColorDriver.reset()
            lastDriverMode = "battery_saver_yield"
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

        if (!state.active) {
            removeOverlay()
            if (hardwareColorDriver.isActive) hardwareColorDriver.reset()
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
        var activeApplied = false
        if (useHardware) {
            removeOverlay()
            if (hardwareColorDriver.isActive) hardwareColorDriver.reset()
            grayscaleOn = applyHardware(state)
            lastDriverMode = "hardware_native"
            activeApplied = true
        } else if (hardwareColorDriver.isSupported && hardwareColorDriver.apply(state.kelvin, state.extraDimFraction, state.grayscaleRequested)) {
            removeOverlay()
            grayscaleOn = state.grayscaleRequested
            lastDriverMode = "tv_hardware_matrix"
            activeApplied = true
        } else if (canOverlay) {
            if (sensitivePackagePaused) {
                runOnMain { overlayView?.visibility = View.GONE }
            } else {
                applyOverlay(state.overlayArgb)
            }
            lastDriverMode = if (isTvDevice) "tv_overlay" else "overlay_fallback"
            activeApplied = !sensitivePackagePaused && overlayView != null
        } else {
            lastDriverMode = "permission_missing"
        }

        lastStatus = EyeCareDriverStatus(
            mode = lastDriverMode,
            active = state.active && activeApplied,
            kelvin = state.kelvin,
            extraDimPct = (state.extraDimFraction * 100f).toInt(),
            grayscaleActive = grayscaleOn,
            overlayAttached = overlayView != null && !sensitivePackagePaused,
            hasWriteSecureSettings = canSecure,
            hasOverlayPermission = canOverlay,
            hasNativeNightDisplay = nativeAvailable,
            activeBackendDetail = backendDetailFor(lastDriverMode, isTvDevice),
            permissionHint = permissionHintFor(lastDriverMode, isTvDevice, nativeAvailable, canSecure, canOverlay),
        )
    }

    private fun backendDetailFor(mode: String, isTv: Boolean): String = when (mode) {
        "hardware_native" -> "Night Display (Hardware)"
        "tv_hardware_matrix" -> "SurfaceFlinger Matrix (Shizuku/Root)"
        "tv_overlay" -> "TV Safe Overlay (HWC in-window in launcher)"
        "overlay_fallback" -> "Overlay Fallback"
        "battery_saver_yield" -> "Battery Saver Yield"
        "cinema_pause" -> "2h Cinema Pause"
        "permission_missing" -> if (isTv) "Missing Overlay/Shizuku permission" else "Missing WRITE_SECURE_SETTINGS/Overlay"
        else -> "Idle"
    }

    private fun permissionHintFor(
        mode: String,
        isTv: Boolean,
        nativeAvailable: Boolean,
        canSecure: Boolean,
        canOverlay: Boolean,
    ): String = when {
        mode == "hardware_native" || mode == "tv_hardware_matrix" -> ""
        nativeAvailable && !canSecure -> "Grant WRITE_SECURE_SETTINGS via ADB/Shizuku for native hardware Night Display."
        isTv && !canOverlay -> "Enable Overlay permission or Shizuku for system-wide TV color matrix."
        !canOverlay -> "Grant Display Over Other Apps permission as fallback."
        else -> ""
    }

    fun release() {
        removeOverlay()
        if (hardwareColorDriver.isActive) hardwareColorDriver.reset()
        if (hardwareSnapshotTaken && canWriteSecureSettings()) {
            restoreHardwareSnapshot()
        }
    }

    private fun applyHardware(state: CircadianTargetState): Boolean {
        val cr = appContext.contentResolver
        val boundary = state.stageLabel
        val nowMs = System.currentTimeMillis()
        if (!hardwareSnapshotTaken) {
            origNightActivated = getSecureInt(cr, KEY_NIGHT_DISPLAY_ACTIVATED)
            origNightTemp = getSecureInt(cr, KEY_NIGHT_DISPLAY_TEMP)
            origReduceBright = getSecureInt(cr, KEY_REDUCE_BRIGHT_ACTIVATED)
            origReduceBrightLevel = getSecureInt(cr, KEY_REDUCE_BRIGHT_LEVEL)
            origDaltonizerMode = getSecureInt(cr, KEY_DALTONIZER_MODE)
            hardwareSnapshotTaken = true
        }
        val curNight = getSecureInt(cr, KEY_NIGHT_DISPLAY_ACTIVATED)?.toString()
        if (!overrideGuard.shouldYieldToManual(CH_NIGHT_DISPLAY, curNight, boundary, nowMs)) {
            runCatching {
                Settings.Secure.putInt(cr, KEY_NIGHT_DISPLAY_ACTIVATED, 1)
                Settings.Secure.putInt(cr, KEY_NIGHT_DISPLAY_TEMP, state.kelvin.coerceIn(1800, 6500))
                weEnabledNight = true
                overrideGuard.recordAutomationWrite(CH_NIGHT_DISPLAY, "1", boundary)
            }
        }
        val dimActive = state.extraDimFraction >= 0.03f
        val targetDim = if (dimActive) "1" else "0"
        val curDim = getSecureInt(cr, KEY_REDUCE_BRIGHT_ACTIVATED)?.toString()
        if (!overrideGuard.shouldYieldToManual(CH_EXTRA_DIM, curDim, boundary, nowMs) && (dimActive || weEnabledDim)) {
            runCatching {
                Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_ACTIVATED, if (dimActive) 1 else 0)
                if (dimActive) {
                    val level = (state.extraDimFraction * 100f).toInt().coerceIn(10, 70)
                    Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_LEVEL, level)
                }
                weEnabledDim = dimActive
                overrideGuard.recordAutomationWrite(CH_EXTRA_DIM, targetDim, boundary)
            }
        }
        // Only touch daltonizer when wind-down explicitly requests it or we previously enabled it.
        var grayscaleApplied = false
        val wantGrayscale = state.grayscaleRequested
        if (wantGrayscale || weEnabledGrayscale) {
            val curGray = getSecureInt(cr, KEY_DALTONIZER_ENABLED)?.toString()
            if (!overrideGuard.shouldYieldToManual(CH_GRAYSCALE, curGray, boundary, nowMs)) {
                runCatching {
                    if (wantGrayscale) {
                        Settings.Secure.putInt(cr, KEY_DALTONIZER_MODE, 0)
                        Settings.Secure.putInt(cr, KEY_DALTONIZER_ENABLED, 1)
                        weEnabledGrayscale = true
                        grayscaleApplied = true
                        overrideGuard.recordAutomationWrite(CH_GRAYSCALE, "1", boundary)
                    } else {
                        Settings.Secure.putInt(cr, KEY_DALTONIZER_ENABLED, 0)
                        origDaltonizerMode?.let { Settings.Secure.putInt(cr, KEY_DALTONIZER_MODE, it) }
                        weEnabledGrayscale = false
                        overrideGuard.recordAutomationWrite(CH_GRAYSCALE, "0", boundary)
                    }
                }
            }
        }
        return grayscaleApplied
    }

    private fun restoreHardwareSnapshot() {
        val cr = appContext.contentResolver
        val nowMs = System.currentTimeMillis()
        val boundary = "off"
        if (weEnabledNight) {
            val cur = getSecureInt(cr, KEY_NIGHT_DISPLAY_ACTIVATED)?.toString()
            if (!overrideGuard.shouldYieldToManual(CH_NIGHT_DISPLAY, cur, boundary, nowMs)) {
                runCatching { origNightActivated?.let { Settings.Secure.putInt(cr, KEY_NIGHT_DISPLAY_ACTIVATED, it) } }
                runCatching { origNightTemp?.let { Settings.Secure.putInt(cr, KEY_NIGHT_DISPLAY_TEMP, it) } }
            }
            weEnabledNight = false
        }
        if (weEnabledDim) {
            val cur = getSecureInt(cr, KEY_REDUCE_BRIGHT_ACTIVATED)?.toString()
            if (!overrideGuard.shouldYieldToManual(CH_EXTRA_DIM, cur, boundary, nowMs)) {
                runCatching { origReduceBright?.let { Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_ACTIVATED, it) } }
                runCatching { origReduceBrightLevel?.let { Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_LEVEL, it) } }
            }
            weEnabledDim = false
        }
        if (weEnabledGrayscale) {
            val cur = getSecureInt(cr, KEY_DALTONIZER_ENABLED)?.toString()
            if (!overrideGuard.shouldYieldToManual(CH_GRAYSCALE, cur, boundary, nowMs)) {
                runCatching { Settings.Secure.putInt(cr, KEY_DALTONIZER_ENABLED, 0) }
                runCatching { origDaltonizerMode?.let { Settings.Secure.putInt(cr, KEY_DALTONIZER_MODE, it) } }
            }
            weEnabledGrayscale = false
        }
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
                existing.visibility = View.VISIBLE
                if (lastAppliedArgb != argb) {
                    if (isTvDevice) {
                        overlayAnimator?.cancel()
                        overlayAnimator = null
                        existing.setBackgroundColor(argb)
                    } else {
                        animateOverlayColor(existing, lastAppliedArgb, argb)
                    }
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
            val flags = resolveOverlayWindowFlags(isTvDevice)
            val params = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT,
            ).apply {
                title = "FaserF EyeCare Filter"
                alpha = resolveOverlayWindowAlpha(Build.VERSION.SDK_INT, maxSafeOverlayAlpha())
            }
            runCatching {
                windowManager.addView(view, params)
                overlayView = view
                lastAppliedArgb = argb
            }
        }
    }

    private fun animateOverlayColor(view: View, fromArgb: Int, toArgb: Int) {
        overlayAnimator?.cancel()
        val startColor = (view.background as? ColorDrawable)?.color ?: fromArgb
        overlayAnimator = ValueAnimator.ofArgb(startColor, toArgb).apply {
            duration = 240L
            addUpdateListener { anim ->
                view.setBackgroundColor(anim.animatedValue as Int)
            }
            start()
        }
    }

    private fun removeOverlay() {
        if (overlayView == null && overlayAnimator == null) return
        runOnMain {
            overlayAnimator?.cancel()
            overlayAnimator = null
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
        private const val KEY_LOW_POWER = "low_power"
        private const val CH_NIGHT_DISPLAY = "night_display"
        private const val CH_EXTRA_DIM = "extra_dim"
        private const val CH_GRAYSCALE = "grayscale"
        private const val BASE_OVERLAY_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        internal fun resolveOverlayWindowFlags(
            isTvDevice: Boolean,
            baseFlags: Int = BASE_OVERLAY_FLAGS,
            hwAccelFlag: Int = WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        ): Int = if (isTvDevice) baseFlags else (baseFlags or hwAccelFlag)

        internal fun resolveOverlayWindowAlpha(sdkInt: Int, maxSafeAlpha: Float): Float =
            if (sdkInt >= 31) maxSafeAlpha else 1.0f

        fun formatArgbHex(argb: Int): String = String.format("#%08X", argb)
        fun isTransparent(argb: Int): Boolean = Color.alpha(argb) == 0
    }
}
