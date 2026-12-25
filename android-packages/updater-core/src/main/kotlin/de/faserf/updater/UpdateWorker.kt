package de.faserf.updater

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.util.concurrent.TimeUnit

class WhatsNewTracker(context: Context) {
    private val prefs = context.getSharedPreferences("faserf_updater_whats_new", Context.MODE_PRIVATE)

    fun shouldShow(currentVersionCode: Long): Boolean {
        val last = prefs.getLong("last_version_code", -1L)
        return last in 1 until currentVersionCode
    }

    fun markSeen(currentVersionCode: Long) {
        prefs.edit().putLong("last_version_code", currentVersionCode).apply()
    }
}

object UpdateNotifications {
    const val CHANNEL_ID = "faserf_app_updates"

    fun showAvailable(context: Context, title: String, version: String) {
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "App Updates", NotificationManager.IMPORTANCE_DEFAULT)
        mgr.createNotificationChannel(ch)
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText("Version $version is available")
            .setAutoCancel(true)
            .build()
        mgr.notify(7101, notif)
    }
}

/** Periodic 24h update check worker reading installed version at runtime. */
class UpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val repo = inputData.getString("owner_repo") ?: return Result.failure()
        val channel = UpdateChannel.fromWire(inputData.getString("channel"))
        val policy = AutoUpdatePolicy.fromWire(inputData.getString("policy"))
        val flavor = inputData.getString("flavor")?.takeIf { it.isNotBlank() }
        val abi = inputData.getString("abi")?.takeIf { it.isNotBlank() }
            ?: Build.SUPPORTED_ABIS.firstOrNull()?.takeIf { it.isNotBlank() }
        if (policy == AutoUpdatePolicy.OFF) return Result.success()

        val pm = applicationContext.packageManager
        val isTv = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val installed = pm.getPackageInfo(applicationContext.packageName, 0).versionName.orEmpty()
        val updateRepo = UpdateRepository(UpdateCacheStore(applicationContext), appName = applicationContext.packageName, appVersion = installed)
        return when (val res = updateRepo.check(repo, installed, channel, abi = abi, flavor = flavor, isTv = isTv)) {
            is AppUpdateCheck.Available -> {
                UpdateNotifications.showAvailable(applicationContext, applicationContext.applicationInfo.loadLabel(pm).toString(), res.target.tagName)
                if (policy == AutoUpdatePolicy.DOWNLOAD || policy == AutoUpdatePolicy.AUTO_INSTALL) {
                    val asset = res.asset
                    val sha = res.sha256
                    if (asset != null && sha != null) {
                        val dest = File(applicationContext.cacheDir, "updates/${asset.name}")
                        val dl = runCatching { ApkDownloader().download(asset.browserDownloadUrl, dest, sha, asset.size) }
                        if (dl.isSuccess && policy == AutoUpdatePolicy.AUTO_INSTALL) {
                            if (ApkVerifier.verifyApk(applicationContext, dest, sha, asset.size).ok) {
                                SessionInstaller().install(applicationContext, dest)
                            }
                        }
                    }
                }
                Result.success()
            }
            is AppUpdateCheck.UpToDate -> Result.success()
            is AppUpdateCheck.Failed -> Result.retry()
        }
    }

    companion object {
        fun schedule(
            context: Context,
            ownerRepo: String,
            channel: UpdateChannel = UpdateChannel.STABLE,
            policy: AutoUpdatePolicy = AutoUpdatePolicy.DOWNLOAD,
            wifiOnly: Boolean = true,
            flavor: String? = null,
            abi: String? = null,
        ) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val req = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setInputData(
                    androidx.work.workDataOf(
                        "owner_repo" to ownerRepo,
                        "channel" to channel.wire,
                        "policy" to policy.wire,
                        "flavor" to flavor,
                        "abi" to abi,
                    ),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("faserf_update_$ownerRepo", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
