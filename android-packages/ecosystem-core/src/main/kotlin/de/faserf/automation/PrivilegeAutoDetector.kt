// SPDX-License-Identifier: MIT
package de.faserf.automation

import android.content.Context
import android.content.pm.PackageManager
import de.faserf.ecosystem.logging.FaserfLogger
import java.io.File

/**
 * Live Shizuku bridge detection state shared across all FaserF Android apps & modules.
 */
enum class ShizukuDetectionStatus {
    GRANTED,
    NEEDS_PERMISSION,
    INSTALLED_NOT_RUNNING,
    NOT_INSTALLED,
}

/**
 * Snapshot of automatically detected privileged shell backends on the current device.
 */
data class PrivilegeEnvironment(
    val shizukuStatus: ShizukuDetectionStatus,
    val shizukuInstalledPackage: String? = null,
    val rootSuPath: String? = null,
    val rootManagerPackage: String? = null,
) {
    val shizukuReady: Boolean get() = shizukuStatus == ShizukuDetectionStatus.GRANTED
    val rootAvailable: Boolean get() = rootSuPath != null || rootManagerPackage != null

    /** Concise human-readable status summary for permission health badges & feedback banners. */
    fun summaryLabel(): String = buildList {
        when (shizukuStatus) {
            ShizukuDetectionStatus.GRANTED -> add("Shizuku Ready")
            ShizukuDetectionStatus.NEEDS_PERMISSION -> add("Shizuku Needs Auth")
            ShizukuDetectionStatus.INSTALLED_NOT_RUNNING -> add("Shizuku Stopped")
            ShizukuDetectionStatus.NOT_INSTALLED -> Unit
        }
        if (rootSuPath != null) add("Root (${File(rootSuPath).name})")
        else if (rootManagerPackage != null) add("Root Manager")
    }.ifEmpty { listOf("No Shizuku/Root") }.joinToString(" · ")
}

/**
 * Centralized, zero-hard-dependency Shizuku & Root auto-detector and shell runner.
 *
 * Uses reflection against `rikka.shizuku.Shizuku` / `ShizukuProvider` so library modules
 * stay decoupled while automatically detecting Shizuku & Root whenever the host app bundles them.
 */
object PrivilegeAutoDetector {
    private const val TAG = "PrivilegeAutoDetector"
    private const val SHIZUKU_CLASS = "rikka.shizuku.Shizuku"
    private const val SHIZUKU_PROVIDER_CLASS = "rikka.shizuku.ShizukuProvider"

    val SHIZUKU_PACKAGES: List<String> = listOf(
        "moe.shizuku.privileged.api",
        "moe.shizuku.manager",
    )

    val ROOT_MANAGER_PACKAGES: List<String> = listOf(
        "com.topjohnwu.magisk",
        "me.weishu.kernelsu",
        "com.rifsxd.ksunext",
        "me.bmax.apatch",
    )

    val SU_PATHS: List<String> = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/vendor/bin/su",
        "/su/bin/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su",
        "/magisk/.core/bin/su",
    )

    /** Detects live Shizuku & Root availability on the current device. */
    fun detect(context: Context?): PrivilegeEnvironment {
        val shizukuPkg = context?.let { findInstalledPackage(it, SHIZUKU_PACKAGES) }
        val shizukuStatus = detectShizukuStatus(context, shizukuPkg)
        val suPath = findRootSuPath()
        val rootMgr = context?.let { findInstalledPackage(it, ROOT_MANAGER_PACKAGES) }
        return PrivilegeEnvironment(
            shizukuStatus = shizukuStatus,
            shizukuInstalledPackage = shizukuPkg,
            rootSuPath = suPath,
            rootManagerPackage = rootMgr,
        )
    }

    /** Returns live [ShizukuDetectionStatus], requesting non-provider binder when installed. */
    fun detectShizukuStatus(
        context: Context?,
        installedPackage: String? = context?.let { findInstalledPackage(it, SHIZUKU_PACKAGES) },
    ): ShizukuDetectionStatus {
        val binderAlive = runCatching {
            val cls = Class.forName(SHIZUKU_CLASS)
            val ping = cls.getMethod("pingBinder").invoke(null) as? Boolean ?: false
            val preV11 = cls.getMethod("isPreV11").invoke(null) as? Boolean ?: false
            ping && !preV11
        }.getOrDefault(false)

        if (binderAlive) {
            val granted = runCatching {
                val cls = Class.forName(SHIZUKU_CLASS)
                val perm = cls.getMethod("checkSelfPermission").invoke(null) as? Int
                perm == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            return if (granted) ShizukuDetectionStatus.GRANTED else ShizukuDetectionStatus.NEEDS_PERMISSION
        }

        if (installedPackage != null && context != null) {
            runCatching {
                val providerCls = Class.forName(SHIZUKU_PROVIDER_CLASS)
                providerCls.getMethod("requestBinderForNonProviderProcess", Context::class.java)
                    .invoke(null, context.applicationContext)
            }.onFailure { err ->
                FaserfLogger.d(TAG, "requestBinderForNonProviderProcess skipped: ${err.message}")
            }
            return ShizukuDetectionStatus.INSTALLED_NOT_RUNNING
        }

        return if (installedPackage != null) {
            ShizukuDetectionStatus.INSTALLED_NOT_RUNNING
        } else {
            ShizukuDetectionStatus.NOT_INSTALLED
        }
    }

    /** Finds the first existing `su` binary across standard Magisk/KernelSU/APatch/system paths and `PATH`. */
    fun findRootSuPath(
        extraPaths: List<String> = emptyList(),
        pathEnv: String = System.getenv("PATH").orEmpty(),
    ): String? = runCatching {
        val candidates = (SU_PATHS + extraPaths).firstOrNull { File(it).exists() }
        if (candidates != null) return@runCatching candidates
        pathEnv.split(File.pathSeparator)
            .filter { it.isNotBlank() }
            .map { File(it, "su") }
            .firstOrNull { it.exists() }
            ?.absolutePath
    }.getOrNull()

    fun isRootAvailable(): Boolean = findRootSuPath() != null

    /** Executes a shell command via Shizuku (`Shizuku.newProcess`) if binder is alive and authorized. */
    fun runShizukuCommand(command: String): Result<String> = runCatching {
        if (detectShizukuStatus(context = null) != ShizukuDetectionStatus.GRANTED) {
            error("Shizuku unavailable or permission denied")
        }
        val cls = Class.forName(SHIZUKU_CLASS)
        val method = cls.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
        val proc = method.invoke(null, arrayOf("sh", "-c", command), null, null) as? Process
            ?: error("Shizuku newProcess returned null")
        val outBuf = StringBuilder()
        val errBuf = StringBuilder()
        val outThread = Thread {
            outBuf.append(proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        }.apply { isDaemon = true; start() }
        val errThread = Thread {
            errBuf.append(proc.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        }.apply { isDaemon = true; start() }
        val exit = proc.waitFor()
        outThread.join(2_000L)
        errThread.join(2_000L)
        val out = outBuf.toString()
        val err = errBuf.toString()
        if (exit != 0) error(err.ifBlank { out.ifBlank { "Shizuku exit $exit" } })
        out.trim()
    }

    /** Executes a shell command via `su -c` when a root binary is present. */
    fun runRootCommand(command: String): Result<String> = runCatching {
        val su = findRootSuPath() ?: error("su binary not found")
        val proc = ProcessBuilder(su, "-c", command).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exit = proc.waitFor()
        if (exit != 0) error(out.ifBlank { "su exit $exit" })
        out.trim()
    }

    /** Localized, actionable detail string for `AutomationPermissionId.SHIZUKU_BRIDGE`. */
    fun shizukuDetail(status: ShizukuDetectionStatus, isDe: Boolean = false): String = when (status) {
        ShizukuDetectionStatus.GRANTED -> if (isDe) "Bereit" else "Ready"
        ShizukuDetectionStatus.NEEDS_PERMISSION -> if (isDe) "Shizuku freigeben" else "Authorize Shizuku"
        ShizukuDetectionStatus.INSTALLED_NOT_RUNNING -> if (isDe) "Shizuku-Dienst starten" else "Start Shizuku service"
        ShizukuDetectionStatus.NOT_INSTALLED -> if (isDe) "Shizuku installieren" else "Install Shizuku"
    }

    /** Localized, actionable detail string for `AutomationPermissionId.ROOT_SHELL`. */
    fun rootDetail(env: PrivilegeEnvironment, isDe: Boolean = false): String = when {
        env.rootSuPath != null -> if (isDe) "su verfügbar (${File(env.rootSuPath).name})" else "su available (${File(env.rootSuPath).name})"
        env.rootManagerPackage != null -> if (isDe) "Root-Manager erkannt" else "Root manager detected"
        else -> if (isDe) "Optional" else "Optional"
    }

    private fun findInstalledPackage(context: Context, packages: List<String>): String? {
        val pm = context.packageManager
        return packages.firstOrNull { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
        }
    }
}
