// SPDX-License-Identifier: MIT
package de.faserf.notify.android.eyecare

import kotlin.math.pow

/**
 * Pure 4x4 RGB color-matrix builder + optional privileged `SurfaceFlinger` hardware driver
 * for Android TV devices without native Night Display (`config_nightDisplayAvailable`).
 *
 * Uses an injected shell executor (e.g. Shizuku / Root) so `notify-android` keeps zero
 * hard dependency on privileged IPC libraries.
 */
class TvHardwareColorDriver(
    private val shellExecutor: ((String) -> Boolean)? = null,
) {
    @Volatile
    private var probed: Boolean = false

    @Volatile
    private var supported: Boolean = false

    @Volatile
    private var active: Boolean = false

    @Volatile
    private var lastAppliedKey: String = ""

    val isSupported: Boolean
        get() = shellExecutor != null && (!probed || supported)

    val isActive: Boolean
        get() = active

    fun apply(kelvin: Int, extraDimFraction: Float, grayscale: Boolean): Boolean {
        val executor = shellExecutor ?: return false
        if (probed && !supported) return false
        val safeKelvin = kelvin.coerceIn(MIN_KELVIN, MAX_KELVIN)
        val safeDim = extraDimFraction.coerceIn(0f, 0.70f)
        val key = "$safeKelvin:${(safeDim * 100f).toInt()}:$grayscale"
        if (active && lastAppliedKey == key) return true

        val matrix = computeWarmColorMatrix(safeKelvin, safeDim, grayscale)
        val cmd = buildSurfaceFlingerEnableCommand(matrix)
        val ok = runCatching { executor(cmd) }.getOrDefault(false)
        probed = true
        supported = ok || supported
        if (ok) {
            active = true
            lastAppliedKey = key
        }
        return ok
    }

    fun reset(): Boolean {
        val executor = shellExecutor ?: return false
        if (!active) return true
        val ok = runCatching { executor(SURFACE_FLINGER_RESET_CMD) }.getOrDefault(false)
        active = false
        lastAppliedKey = ""
        return ok
    }

    companion object {
        const val MIN_KELVIN = 1800
        const val MAX_KELVIN = 6500
        const val SURFACE_FLINGER_RESET_CMD = "service call SurfaceFlinger 1015 i32 0"

        /**
         * Packages where an obscuring `TYPE_APPLICATION_OVERLAY` must pause automatically
         * so Android's tapjacking protection never blocks APK updates, installs, or system prompts.
         */
        val SENSITIVE_OVERLAY_PAUSE_PACKAGES: Set<String> = setOf(
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.vending",
            "com.android.tv.settings",
            "com.google.android.apps.tv.launcherx.installer",
            "com.android.systemui",
        )

        /**
         * Returns a row-major 4x4 RGBA color matrix combining warm Planckian white-point
         * attenuation, extra brightness dimming, and optional Rec.709 luminance grayscale.
         */
        fun computeWarmColorMatrix(
            kelvin: Int,
            extraDimFraction: Float = 0f,
            grayscale: Boolean = false,
        ): FloatArray {
            val temp = kelvin.coerceIn(MIN_KELVIN, MAX_KELVIN) / 100.0
            val rRaw = 255.0
            val gRaw = (99.4708025861 * kotlin.math.ln(temp) - 161.1195681661).coerceIn(0.0, 255.0)
            val bRaw = if (temp <= 19.0) {
                0.0
            } else {
                (138.5177312231 * kotlin.math.ln(temp - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
            }

            // Normalize relative to D65 so 6500K produces an exact identity matrix.
            val normT = ((kelvin.coerceIn(MIN_KELVIN, MAX_KELVIN) - MIN_KELVIN).toFloat() /
                (MAX_KELVIN - MIN_KELVIN).toFloat()).coerceIn(0f, 1f)
            val rGain = (rRaw / 255.0).toFloat()
            val gGain = (gRaw / 255.0).toFloat() * (1f - normT) + normT
            val bGain = (bRaw / 255.0).toFloat().pow(1.0f) * (1f - normT) + normT

            val dim = (1f - extraDimFraction.coerceIn(0f, 0.70f) * 0.55f).coerceIn(0.35f, 1f)
            val rf = (rGain * dim).coerceIn(0f, 1f)
            val gf = (gGain * dim).coerceIn(0f, 1f)
            val bf = (bGain * dim).coerceIn(0f, 1f)

            return if (grayscale) {
                val lr = 0.2126f
                val lg = 0.7152f
                val lb = 0.0722f
                floatArrayOf(
                    lr * rf, lg * rf, lb * rf, 0f,
                    lr * gf, lg * gf, lb * gf, 0f,
                    lr * bf, lg * bf, lb * bf, 0f,
                    0f, 0f, 0f, 1f,
                )
            } else {
                floatArrayOf(
                    rf, 0f, 0f, 0f,
                    0f, gf, 0f, 0f,
                    0f, 0f, bf, 0f,
                    0f, 0f, 0f, 1f,
                )
            }
        }

        fun buildSurfaceFlingerEnableCommand(matrix: FloatArray): String {
            require(matrix.size == 16) { "SurfaceFlinger color matrix requires 16 floats" }
            val args = matrix.joinToString(" ") { v -> "f ${String.format(java.util.Locale.US, "%.4f", v)}" }
            return "service call SurfaceFlinger 1015 i32 1 $args"
        }

        fun isSensitivePackage(packageName: String?): Boolean {
            if (packageName.isNullOrBlank()) return false
            return packageName in SENSITIVE_OVERLAY_PAUSE_PACKAGES
        }
    }
}
