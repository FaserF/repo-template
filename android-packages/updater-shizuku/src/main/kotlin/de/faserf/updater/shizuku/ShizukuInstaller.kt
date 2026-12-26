package de.faserf.updater.shizuku

import android.content.Context
import android.os.Build
import de.faserf.updater.Installer
import de.faserf.updater.SessionInstaller
import de.faserf.updater.SplitApkInstaller
import java.io.File

/** Optional Shizuku installer plugin supporting single APKs and split bundles. Falls back to SessionInstaller. */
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
            val splits = SplitApkInstaller.extractSplits(apkFile, workDir, Build.SUPPORTED_ABIS.toList())
            val newProc = clazz.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            ).apply { isAccessible = true }
            if (splits.size == 1) {
                val proc = newProc.invoke(null, arrayOf("pm", "install", "-r", splits.first().absolutePath), null, null) as Process
                check(proc.waitFor() == 0) { "pm install exited with non-zero status" }
            } else {
                val total = splits.sumOf { it.length() }
                val create = newProc.invoke(null, arrayOf("pm", "install-create", "-r", "-S", total.toString()), null, null) as Process
                val out = create.inputStream.bufferedReader().readText()
                check(create.waitFor() == 0) { "pm install-create failed" }
                val sid = Regex("""\[(\d+)]""").find(out)?.groupValues?.get(1)
                    ?: error("No install session ID in output: $out")
                splits.forEachIndexed { idx, f ->
                    val w = newProc.invoke(
                        null,
                        arrayOf("pm", "install-write", "-S", f.length().toString(), sid, "split_$idx.apk", f.absolutePath),
                        null,
                        null,
                    ) as Process
                    check(w.waitFor() == 0) { "pm install-write failed for ${f.name}" }
                }
                val commit = newProc.invoke(null, arrayOf("pm", "install-commit", sid), null, null) as Process
                check(commit.waitFor() == 0) { "pm install-commit failed" }
            }
        }
        if (SplitApkInstaller.isSplitBundle(apkFile)) workDir.deleteRecursively()
        return if (ok.isSuccess) ok else fallback.install(context, apkFile, targetPackageName)
    }
}
