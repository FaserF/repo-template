// SPDX-License-Identifier: MIT
package de.faserf.notify.android.eyecare

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.media.AudioManager
import android.os.Process

data class UsageContextSnapshot(
    val foregroundPackage: String,
    val appSwitched: Boolean,
    val naturalBreakSignal: Boolean,
    val suppressedByContext: Boolean,
    val dwellSecondsOnPrevious: Int,
    val previousPackage: String,
)

/**
 * Low-overhead foreground & media context detector backed by `UsageStatsManager` + `AudioManager`.
 * Only polled while the screen is interactive (`0%` CPU during standby).
 */
class AndroidUsageBreakMonitor(
    context: Context,
    private val isTvDevice: Boolean,
) {
    private val appContext = context.applicationContext
    private val usageStats = appContext.getSystemService(UsageStatsManager::class.java)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val appOps = appContext.getSystemService(AppOpsManager::class.java)
    private var lastQueriedMs: Long = 0L
    private var currentPackage: String = ""
    private var currentPackageSinceMs: Long = 0L
    private var wasAudioActive: Boolean = false

    fun hasUsageStatsPermission(): Boolean {
        val ops = appOps ?: return false
        val mode = runCatching {
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), appContext.packageName)
        }.getOrDefault(AppOpsManager.MODE_ERRORED)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun sample(nowMs: Long, launcherPackage: String = appContext.packageName): UsageContextSnapshot {
        val prevPkg = currentPackage
        val detected = queryLatestForegroundPackage(nowMs)
        var switched = false
        var prevDwellSec = 0

        if (detected.isNotBlank() && detected != currentPackage) {
            if (currentPackageSinceMs > 0L && currentPackage.isNotBlank()) {
                prevDwellSec = ((nowMs - currentPackageSinceMs) / 1000L).toInt().coerceAtLeast(0)
            }
            switched = currentPackage.isNotBlank()
            currentPackage = detected
            currentPackageSinceMs = nowMs
        } else if (currentPackageSinceMs == 0L && currentPackage.isNotBlank()) {
            currentPackageSinceMs = nowMs
        }

        val audioActive = runCatching { audioManager?.isMusicActive == true }.getOrDefault(false)
        val mediaJustPaused = wasAudioActive && !audioActive
        wasAudioActive = audioActive

        val inCall = runCatching {
            val mode = audioManager?.mode ?: AudioManager.MODE_NORMAL
            mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
        }.getOrDefault(false)

        val pkgLower = currentPackage.lowercase()
        val suppressed = if (isTvDevice) {
            false
        } else {
            inCall || SUPPRESSED_PHONE_HINTS.any { pkgLower.contains(it) }
        }

        val returnedHome = switched && currentPackage == launcherPackage
        val naturalBreak = switched || mediaJustPaused || returnedHome

        return UsageContextSnapshot(
            foregroundPackage = currentPackage,
            appSwitched = switched,
            naturalBreakSignal = naturalBreak,
            suppressedByContext = suppressed,
            dwellSecondsOnPrevious = prevDwellSec,
            previousPackage = prevPkg,
        )
    }

    private fun queryLatestForegroundPackage(nowMs: Long): String {
        if (!hasUsageStatsPermission() || usageStats == null) return ""
        val beginMs = if (lastQueriedMs > 0L) (lastQueriedMs - 5_000L) else (nowMs - 120_000L)
        lastQueriedMs = nowMs
        var latestPkg = ""
        runCatching {
            val events = usageStats.queryEvents(beginMs, nowMs)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                @Suppress("DEPRECATION")
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                    event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
                ) {
                    val pkg = event.packageName.orEmpty()
                    if (pkg.isNotBlank()) latestPkg = pkg
                }
            }
        }
        return latestPkg
    }

    companion object {
        private val SUPPRESSED_PHONE_HINTS = setOf(
            "camera",
            "maps",
            "waze",
            "navigation",
            "dialer",
            "telecom",
            "incallui",
        )
    }
}
