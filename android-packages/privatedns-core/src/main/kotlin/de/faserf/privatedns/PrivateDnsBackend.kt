// SPDX-License-Identifier: MIT
package de.faserf.privatedns

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import de.faserf.ecosystem.logging.FaserfLogger

/** Abstraction over Android Settings.Global writes for testability and tiered elevation. */
interface PrivateDnsBackend {
    val packageName: String
    fun readMode(): PrivateDnsMode
    fun readHostname(): String
    fun detectElevationTier(): PrivateDnsElevationTier
    fun writeGlobalSetting(key: String, value: String): Result<Unit>
}

/**
 * Production Android backend mirroring `karasevm/PrivateDNSAndroid` + multi-tier elevation:
 * 1. Direct `Settings.Global.putString` when `WRITE_SECURE_SETTINGS` is granted.
 * 2. Shizuku `newProcess` shell fallback (`settings put global ...`).
 * 3. Root `su -c` fallback.
 */
class AndroidPrivateDnsBackend(private val context: Context) : PrivateDnsBackend {
    private val app = context.applicationContext
    override val packageName: String get() = app.packageName

    override fun readMode(): PrivateDnsMode = runCatching {
        PrivateDnsMode.fromSetting(Settings.Global.getString(app.contentResolver, KEY_MODE))
    }.getOrDefault(PrivateDnsMode.OPPORTUNISTIC)

    override fun readHostname(): String = runCatching {
        Settings.Global.getString(app.contentResolver, KEY_SPECIFIER).orEmpty()
    }.getOrDefault("")

    override fun detectElevationTier(): PrivateDnsElevationTier = when {
        hasWriteSecureSettings() -> PrivateDnsElevationTier.WRITE_SECURE_SETTINGS
        isShizukuReady() -> PrivateDnsElevationTier.SHIZUKU
        isRootAvailable() -> PrivateDnsElevationTier.ROOT
        else -> PrivateDnsElevationTier.UNPRIVILEGED
    }

    override fun writeGlobalSetting(key: String, value: String): Result<Unit> {
        if (hasWriteSecureSettings()) {
            return runCatching {
                val ok = Settings.Global.putString(app.contentResolver, key, value)
                check(ok) { "Settings.Global.putString returned false for $key" }
            }
        }
        if (isShizukuReady()) {
            return runShizukuShell(arrayOf("settings", "put", "global", key, value))
        }
        if (isRootAvailable()) {
            return runRootShell("settings put global $key '$value'")
        }
        return Result.failure(SecurityException("No elevated backend available for $key"))
    }

    fun grantSelfViaShizuku(): Result<Unit> =
        if (isShizukuReady()) {
            runShizukuShell(arrayOf("pm", "grant", packageName, Manifest.permission.WRITE_SECURE_SETTINGS))
        } else {
            Result.failure(IllegalStateException("Shizuku binder not running"))
        }

    private fun hasWriteSecureSettings(): Boolean =
        ContextCompat.checkSelfPermission(app, Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun isShizukuReady(): Boolean = runCatching {
        val clazz = Class.forName("rikka.shizuku.Shizuku")
        val ping = clazz.getMethod("pingBinder").invoke(null) as? Boolean ?: false
        if (!ping) return@runCatching false
        val check = clazz.getMethod("checkSelfPermission").invoke(null) as? Int ?: -1
        check == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun runShizukuShell(cmd: Array<String>): Result<Unit> = runCatching {
        val clazz = Class.forName("rikka.shizuku.Shizuku")
        val newProc = clazz.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
        val proc = newProc.invoke(null, cmd, null, null) as Process
        val exit = proc.waitFor()
        check(exit == 0) { "Shizuku command exited with $exit" }
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Shizuku shell failed: ${err.message}", err)
    }

    private fun isRootAvailable(): Boolean = runCatching {
        val proc = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
        proc.waitFor() == 0
    }.getOrDefault(false)

    private fun runRootShell(cmd: String): Result<Unit> = runCatching {
        val proc = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val exit = proc.waitFor()
        check(exit == 0) { "su command exited with $exit" }
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Root shell failed: ${err.message}", err)
    }

    companion object {
        private const val TAG = "PrivateDnsBackend"
        const val KEY_MODE = "private_dns_mode"
        const val KEY_SPECIFIER = "private_dns_specifier"
    }
}
