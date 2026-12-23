package de.faserf.updater

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

interface Installer {
    suspend fun install(context: Context, apkFile: File): Result<Unit>
}

/** Tiered PackageInstaller: silent API 31+/34+ -> user prompt -> ACTION_VIEW fallback. */
class SessionInstaller(
    private val fileProviderAuthority: String? = null,
) : Installer {
    override suspend fun install(context: Context, apkFile: File): Result<Unit> = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val token = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_TOKEN, token).apply()

        val trySilent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val ok = runCatching { commitSession(context, apkFile, token, silent = trySilent) }.isSuccess
        if (!ok && trySilent) {
            val promptOk = runCatching { commitSession(context, apkFile, token, silent = false) }.isSuccess
            if (!promptOk) launchActionView(context, apkFile)
        } else if (!ok) {
            launchActionView(context, apkFile)
        }
    }

    private fun commitSession(context: Context, apkFile: File, token: String, silent: Boolean) {
        val pi = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apkFile.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(
                    if (silent) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                    else PackageInstaller.SessionParams.USER_ACTION_REQUIRED,
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                setRequestUpdateOwnership(true)
            }
        }
        val sessionId = pi.createSession(params)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_SESSION_ID, sessionId).apply()
        pi.openSession(sessionId).use { session ->
            session.openWrite("base.apk", 0, apkFile.length()).use { out ->
                apkFile.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, UpdateResultReceiver::class.java).putExtra(EXTRA_TOKEN, token)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        }
    }

    private fun launchActionView(context: Context, apkFile: File) {
        val authority = fileProviderAuthority ?: "${context.packageName}.fileprovider"
        val uri: Uri = FileProvider.getUriForFile(context, authority, apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    companion object {
        const val PREFS = "faserf_updater_session"
        const val KEY_TOKEN = "token"
        const val KEY_SESSION_ID = "session_id"
        const val EXTRA_TOKEN = "faserf_update_token"
    }
}

class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val expected = context.getSharedPreferences(SessionInstaller.PREFS, Context.MODE_PRIVATE)
            .getString(SessionInstaller.KEY_TOKEN, null)
        val got = intent.getStringExtra(SessionInstaller.EXTRA_TOKEN)
        if (expected == null || expected != got) return

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(confirm)
            }
        }
    }
}
