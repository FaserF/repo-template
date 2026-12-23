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
    suspend fun install(context: Context, apkFile: File, targetPackageName: String?): Result<Unit> =
        install(context, apkFile)
}

/** Tiered PackageInstaller: silent API 31+/34+ -> user prompt -> ACTION_VIEW fallback.
 * Supports single APKs and split-APK bundles (`.apkm`, `.xapk`, `.apks`). */
class SessionInstaller(
    private val fileProviderAuthority: String? = null,
) : Installer {
    override suspend fun install(context: Context, apkFile: File): Result<Unit> =
        install(context, apkFile, targetPackageName = null)

    override suspend fun install(
        context: Context,
        apkFile: File,
        targetPackageName: String?,
    ): Result<Unit> = runCatching {
        val workDir = File(context.cacheDir, "faserf_splits_${System.nanoTime()}")
        val splits = try {
            SplitApkInstaller.extractSplits(apkFile, workDir, Build.SUPPORTED_ABIS.toList())
        } catch (t: Throwable) {
            workDir.deleteRecursively()
            throw t
        }
        try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val token = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_TOKEN, token).apply()

            val effectivePkg = targetPackageName?.takeIf { it.isNotBlank() }
                ?: if (!SplitApkInstaller.isSplitBundle(apkFile)) {
                    runCatching {
                        context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)?.packageName
                    }.getOrNull()
                } else {
                    null
                }
            val trySilent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (effectivePkg == null || effectivePkg == context.packageName)
            val ok = runCatching { commitSession(context, splits, effectivePkg, token, silent = trySilent) }.isSuccess
            if (!ok && trySilent) {
                val promptOk = runCatching { commitSession(context, splits, effectivePkg, token, silent = false) }.isSuccess
                if (!promptOk && splits.size == 1) launchActionView(context, splits.first())
                else if (!promptOk) error("Split APK install session failed")
            } else if (!ok) {
                if (splits.size == 1) launchActionView(context, splits.first())
                else error("Split APK install session failed")
            }
        } finally {
            if (SplitApkInstaller.isSplitBundle(apkFile)) workDir.deleteRecursively()
        }
    }

    private fun commitSession(
        context: Context,
        apks: List<File>,
        targetPackageName: String?,
        token: String,
        silent: Boolean,
    ) {
        val totalSize = apks.sumOf { it.length() }
        val pi = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            if (!targetPackageName.isNullOrBlank()) setAppPackageName(targetPackageName)
            setSize(totalSize)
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
            apks.forEachIndexed { idx, file ->
                val splitName = if (apks.size == 1) "base.apk" else "split_${idx}_${file.name}"
                session.openWrite(splitName, 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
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
