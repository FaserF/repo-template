package de.faserf.updater.root

import android.content.Context
import android.os.Build
import de.faserf.updater.Installer
import de.faserf.updater.SessionInstaller
import de.faserf.updater.SplitApkInstaller
import java.io.File

/** Optional root (su) installer plugin supporting single APKs and split bundles. Falls back to SessionInstaller. */
class RootInstaller(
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
        val workDir = File(context.cacheDir, "faserf_root_${System.nanoTime()}")
        val ok = runCatching {
            val splits = SplitApkInstaller.extractSplits(apkFile, workDir, Build.SUPPORTED_ABIS.toList())
            val total = splits.sumOf { it.length() }
            val writes = splits.mapIndexed { idx, f ->
                val escaped = f.absolutePath.replace("'", "'\\''")
                "cat '$escaped' | pm install-write -S ${f.length()} \$sid split_$idx.apk -"
            }.joinToString(" && ")
            val cmd = "sid=$(pm install-create -r -S $total | grep -oE '[0-9]+' | head -n1) && $writes && pm install-commit \$sid"
            val proc = ProcessBuilder("su", "-c", cmd).start()
            check(proc.waitFor() == 0) { "Root pm install failed" }
        }
        if (SplitApkInstaller.isSplitBundle(apkFile)) workDir.deleteRecursively()
        return if (ok.isSuccess) ok else fallback.install(context, apkFile, targetPackageName)
    }
}
