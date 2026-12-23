package de.faserf.updater.shizuku

import android.content.Context
import de.faserf.updater.Installer
import de.faserf.updater.SessionInstaller
import java.io.File

/** Optional Shizuku installer plugin (off by default). Falls back to SessionInstaller. */
class ShizukuInstaller(
    private val enabled: Boolean = false,
    private val fallback: Installer = SessionInstaller(),
) : Installer {
    override suspend fun install(context: Context, apkFile: File): Result<Unit> {
        if (!enabled) return fallback.install(context, apkFile)
        val ok = runCatching {
            val clazz = Class.forName("rikka.shizuku.Shizuku")
            val ping = clazz.getMethod("pingBinder").invoke(null) as? Boolean ?: false
            check(ping) { "Shizuku binder not running" }
            val proc = clazz.getMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
                .invoke(null, arrayOf("pm", "install", "-r", apkFile.absolutePath), null, null) as Process
            check(proc.waitFor() == 0) { "pm install exited with non-zero status" }
        }
        return if (ok.isSuccess) ok else fallback.install(context, apkFile)
    }
}
