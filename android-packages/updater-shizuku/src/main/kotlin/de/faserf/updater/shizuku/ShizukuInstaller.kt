// SPDX-License-Identifier: MIT
package de.faserf.updater.shizuku

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import de.faserf.updater.Installer
import de.faserf.updater.SessionInstaller
import de.faserf.updater.SplitApkInstaller
import java.io.File
import java.lang.reflect.Method

/**
 * Shizuku installer supporting single APKs and split bundles (`.apkm`/`.xapk`/`.apks`).
 * Streams APK bytes over stdin into `pm install-create` / `pm install-write -S <bytes> <sid> <name> -`
 * so Shizuku's UID 2000 (`shell`) never hits `EACCES` reading app-private `cacheDir` on Android 11–18.
 * Falls back cleanly to [SessionInstaller] when Shizuku is disabled, ungranted, or fails.
 */
class ShizukuInstaller(
    private val enabled: Boolean = false,
    private val fallback: Installer = SessionInstaller(),
) : Installer {
    override suspend fun install(context: Context, apkFile: File): Result<Unit> =
        install(context, apkFile, targetPackageName = null)

    override suspend fun install(
        context: Context,
        apkFile: File,
        targetPackageName: String?,
    ): Result<Unit> {
        if (!enabled) return fallback.install(context, apkFile, targetPackageName)
        val workDir = File(context.cacheDir, "faserf_shizuku_${System.nanoTime()}")
        val ok = runCatching {
            val clazz = Class.forName("rikka.shizuku.Shizuku")
            val ping = clazz.getMethod("pingBinder").invoke(null) as? Boolean ?: false
            check(ping) { "Shizuku binder not running" }
            val perm = clazz.getMethod("checkSelfPermission").invoke(null) as? Int
            check(perm == PackageManager.PERMISSION_GRANTED) { "Shizuku permission not granted" }
            val splits = SplitApkInstaller.extractSplits(apkFile, workDir, Build.SUPPORTED_ABIS.toList())
            check(splits.isNotEmpty()) { "No APK files found in bundle" }
            val newProc = clazz.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            ).apply { isAccessible = true }

            val total = splits.sumOf { it.length() }
            check(total > 0L) { "Empty APK payload" }
            val createOut = runShizukuCmd(newProc, arrayOf("pm", "install-create", "-r", "-S", total.toString()))
            val sid = Regex("""\[(\d+)]""").find(createOut)?.groupValues?.get(1)
                ?: error("No install session ID in output: $createOut")

            var committed = false
            try {
                splits.forEachIndexed { idx, file ->
                    streamSplitToSession(newProc, sid, "split_$idx.apk", file)
                }
                val commitOut = runShizukuCmd(newProc, arrayOf("pm", "install-commit", sid))
                check(commitOut.contains("Success", ignoreCase = true) || commitOut.isBlank()) {
                    "pm install-commit failed: $commitOut"
                }
                committed = true
            } finally {
                if (!committed) {
                    runCatching { runShizukuCmd(newProc, arrayOf("pm", "install-abandon", sid)) }
                }
            }
        }
        if (SplitApkInstaller.isSplitBundle(apkFile)) workDir.deleteRecursively()
        return if (ok.isSuccess) ok else fallback.install(context, apkFile, targetPackageName)
    }

    private fun runShizukuCmd(newProc: Method, cmd: Array<String>): String {
        val proc = newProc.invoke(null, cmd, null, null) as Process
        val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val err = proc.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val code = proc.waitFor()
        val combined = listOf(out.trim(), err.trim()).filter { it.isNotBlank() }.joinToString(" | ")
        check(code == 0) { "${cmd.joinToString(" ")} failed (exit $code): $combined" }
        return combined
    }

    private fun streamSplitToSession(newProc: Method, sid: String, splitName: String, file: File) {
        val len = file.length()
        val cmd = arrayOf("pm", "install-write", "-S", len.toString(), sid, splitName, "-")
        val proc = newProc.invoke(null, cmd, null, null) as Process
        file.inputStream().use { input ->
            proc.outputStream.use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
                output.flush()
            }
        }
        val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val err = proc.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val code = proc.waitFor()
        if (code != 0) {
            val combined = listOf(out.trim(), err.trim()).filter { it.isNotBlank() }.joinToString(" | ")
            error("pm install-write failed for ${file.name} (exit $code): $combined")
        }
    }
}
