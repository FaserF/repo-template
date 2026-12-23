package de.faserf.updater.root

import android.content.Context
import de.faserf.updater.Installer
import de.faserf.updater.SessionInstaller
import java.io.File

/** Optional root (su) installer plugin (off by default). Falls back to SessionInstaller. */
class RootInstaller(
    private val enabled: Boolean = false,
    private val fallback: Installer = SessionInstaller(),
) : Installer {
    override suspend fun install(context: Context, apkFile: File): Result<Unit> {
        if (!enabled) return fallback.install(context, apkFile)
        val ok = runCatching {
            val size = apkFile.length()
            val cmd = "sid=$(pm install-create -S $size | grep -oE '[0-9]+' | head -n1); " +
                "cat '${apkFile.absolutePath}' | pm install-write -S $size \$sid base.apk - && pm install-commit \$sid"
            val proc = ProcessBuilder("su", "-c", cmd).start()
            check(proc.waitFor() == 0) { "Root pm install failed" }
        }
        return if (ok.isSuccess) ok else fallback.install(context, apkFile)
    }
}
