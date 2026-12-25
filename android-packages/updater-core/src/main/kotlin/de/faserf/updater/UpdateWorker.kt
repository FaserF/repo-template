package de.faserf.updater

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.UpdateNotificationPermissionHelper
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

/**
 * Dual-channel update notification publisher with Android 13+ permission guard,
 * `BigTextStyle`, deep-link `contentIntent`, and "What's New" action button.
 */
object UpdateNotifications {
    const val CHANNEL_ID = FaserfNotificationChannelRegistry.CH_SYS_UPDATES
    const val FLEET_CHANNEL_ID = FaserfNotificationChannelRegistry.CH_FLEET_UPDATES
    const val NOTIFICATION_ID_APP = 7101
    const val NOTIFICATION_ID_FLEET = 7102
    const val DEEP_LINK_UPDATES = "faserf-app://updates?tab=device"
    const val DEEP_LINK_CHANGELOG = "faserf-app://updates?tab=device&changelog=1"
    const val DEEP_LINK_FLEET = "faserf-app://updates?tab=fleet"

    fun showAvailable(
        context: Context,
        title: String,
        version: String,
        isFleet: Boolean = false,
        releaseNotesPreview: String? = null,
    ) {
        if (!UpdateNotificationPermissionHelper.isGranted(context)) return
        FaserfNotificationChannelRegistry.registerAll(context)
        val channelId = if (isFleet) FLEET_CHANNEL_ID else CHANNEL_ID
        val notificationId = if (isFleet) NOTIFICATION_ID_FLEET else NOTIFICATION_ID_APP
        val contentUri = if (isFleet) DEEP_LINK_FLEET else DEEP_LINK_UPDATES
        val contentIntent = buildDeepLinkPendingIntent(context, notificationId, contentUri)
        val changelogIntent = buildDeepLinkPendingIntent(context, notificationId + 100, DEEP_LINK_CHANGELOG)
        val summary = "Version $version is available"
        val bigText = releaseNotesPreview?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "$summary\n\n${it.take(280)}" }
            ?: summary

        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .apply {
                if (!isFleet) {
                    addAction(
                        NotificationCompat.Action.Builder(
                            android.R.drawable.ic_menu_info_details,
                            "What's New",
                            changelogIntent,
                        ).build(),
                    )
                }
            }
            .build()
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        mgr.notify(notificationId, notif)
    }

    fun dismiss(context: Context, isFleet: Boolean = false) {
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        mgr.cancel(if (isFleet) NOTIFICATION_ID_FLEET else NOTIFICATION_ID_APP)
    }

    private fun buildDeepLinkPendingIntent(context: Context, requestCode: Int, uri: String): PendingIntent {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/** Periodic background update check worker respecting user schedule, notifications, and ignored versions. */
class UpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val repo = inputData.getString("owner_repo") ?: return Result.failure()
        val prefs = UpdatePreferencesStore(applicationContext)
        if (!prefs.backgroundNotificationsEnabled) return Result.success()

        val channel = UpdateChannel.fromWire(inputData.getString("channel"))
        val policy = AutoUpdatePolicy.fromWire(inputData.getString("policy"))
        val flavor = inputData.getString("flavor")?.takeIf { it.isNotBlank() }
        val abi = inputData.getString("abi")?.takeIf { it.isNotBlank() }
            ?: ApkSafetyChecker.preferredDeviceAbi()
        if (policy == AutoUpdatePolicy.OFF) return Result.success()

        val pm = applicationContext.packageManager
        val isTv = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val installed = pm.getPackageInfo(applicationContext.packageName, 0).versionName.orEmpty()
        val updateRepo = UpdateRepository(UpdateCacheStore(applicationContext), appName = applicationContext.packageName, appVersion = installed)
        return when (val res = updateRepo.check(repo, installed, channel, abi = abi, flavor = flavor, isTv = isTv)) {
            is AppUpdateCheck.Available -> {
                val ver = res.target.tagName.removePrefix("v")
                prefs.rememberLatestSeen(ver, res.target.prerelease)
                if (prefs.isIgnored(ver)) return Result.success()

                UpdateNotifications.showAvailable(
                    context = applicationContext,
                    title = applicationContext.applicationInfo.loadLabel(pm).toString(),
                    version = ver,
                    releaseNotesPreview = res.target.body.lineSequence().firstOrNull { it.isNotBlank() },
                )
                if (policy == AutoUpdatePolicy.DOWNLOAD || policy == AutoUpdatePolicy.AUTO_INSTALL) {
                    val asset = res.asset
                    val sha = res.sha256
                    if (asset != null && sha != null) {
                        val dest = File(applicationContext.cacheDir, "updates/${asset.name}")
                        val dl = runCatching { ApkDownloader().download(asset.browserDownloadUrl, dest, sha, asset.size) }
                        if (dl.isSuccess && policy == AutoUpdatePolicy.AUTO_INSTALL) {
                            val verified = ApkVerifier.verifyApk(applicationContext, dest, sha, asset.size).ok &&
                                ApkSafetyChecker.verifySignatureAgainstInstalled(applicationContext, dest)
                            if (verified) SessionInstaller().install(applicationContext, dest)
                        }
                    }
                }
                Result.success()
            }
            is AppUpdateCheck.UpToDate -> {
                prefs.rememberLatestSeen(installed, channel != UpdateChannel.STABLE)
                Result.success()
            }
            is AppUpdateCheck.Failed -> Result.retry()
        }
    }

    companion object {
        private fun workName(ownerRepo: String) = "faserf_update_$ownerRepo"

        fun schedule(
            context: Context,
            ownerRepo: String,
            channel: UpdateChannel = UpdateChannel.STABLE,
            policy: AutoUpdatePolicy = AutoUpdatePolicy.DOWNLOAD,
            wifiOnly: Boolean = true,
            flavor: String? = null,
            abi: String? = null,
            interval: UpdateScheduleInterval = UpdateScheduleInterval.DAILY,
        ) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            val req = PeriodicWorkRequestBuilder<UpdateWorker>(interval.minutes, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setInitialDelay(interval.minutes, TimeUnit.MINUTES)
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
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                workName(ownerRepo),
                ExistingPeriodicWorkPolicy.UPDATE,
                req,
            )
        }

        fun cancel(context: Context, ownerRepo: String) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(ownerRepo))
        }
    }
}
