// SPDX-License-Identifier: MIT
package de.faserf.automation

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import de.faserf.ecosystem.logging.FaserfLogger

enum class PermissionCategory(val label: String) {
    CORE("Core"),
    TASKER_PRO("Tasker Pro"),
    OEM("OEM & Android 17/18"),
    PRIVILEGED("Privileged"),
}

enum class AutoGrantStrategy {
    OS_DIALOG,
    OS_SETTINGS,
    SHIZUKU_OR_ADB,
    ROOT,
}

enum class AutomationPermissionId(
    val title: String,
    val requiredForFullFleetOnly: Boolean = false,
    val category: PermissionCategory = PermissionCategory.CORE,
    val whyNeeded: String = "",
    val strategy: AutoGrantStrategy = AutoGrantStrategy.OS_SETTINGS,
) {
    ACCESSIBILITY(
        "Accessibility Service",
        category = PermissionCategory.CORE,
        whyNeeded = "Tracks foreground apps, AutoInput clicks, swipes, and global gestures.",
        strategy = AutoGrantStrategy.SHIZUKU_OR_ADB,
    ),
    NOTIFICATION_LISTENER(
        "Notification Listener",
        category = PermissionCategory.CORE,
        whyNeeded = "Reads notifications, media metadata, Live Updates, and unread badge counts.",
        strategy = AutoGrantStrategy.SHIZUKU_OR_ADB,
    ),
    UNRESTRICTED_BATTERY(
        "Unrestricted Battery",
        category = PermissionCategory.CORE,
        whyNeeded = "Keeps MQTT bridge and event-driven automations alive in Doze mode.",
        strategy = AutoGrantStrategy.SHIZUKU_OR_ADB,
    ),
    OVERLAY(
        "Display Over Other Apps",
        category = PermissionCategory.CORE,
        whyNeeded = "Shows floating scenes, TV notifications, and quick overlay tools.",
        strategy = AutoGrantStrategy.SHIZUKU_OR_ADB,
    ),
    DND_POLICY(
        "Do Not Disturb Access",
        category = PermissionCategory.CORE,
        whyNeeded = "Toggles silent/priority DND modes from routines.",
        strategy = AutoGrantStrategy.OS_SETTINGS,
    ),
    USAGE_STATS(
        "Usage Stats Access",
        category = PermissionCategory.CORE,
        whyNeeded = "Powers contextual app predictions and foreground app triggers.",
        strategy = AutoGrantStrategy.SHIZUKU_OR_ADB,
    ),
    LOCATION_WIFI_SSID(
        "Location (Wi-Fi SSID)",
        category = PermissionCategory.CORE,
        whyNeeded = "Reads connected Wi-Fi SSID for home/away triggers.",
        strategy = AutoGrantStrategy.OS_DIALOG,
    ),
    BACKGROUND_LOCATION(
        "Background Location & Geofences",
        category = PermissionCategory.TASKER_PRO,
        whyNeeded = "Triggers geofence enter/exit routines while the screen is off.",
        strategy = AutoGrantStrategy.SHIZUKU_OR_ADB,
    ),
    ACTIVITY_RECOGNITION(
        "Activity Recognition",
        category = PermissionCategory.TASKER_PRO,
        whyNeeded = "Detects driving, walking, cycling, or stationary states.",
        strategy = AutoGrantStrategy.OS_DIALOG,
    ),
    BLUETOOTH_CONNECT(
        "Bluetooth Connect",
        category = PermissionCategory.CORE,
        whyNeeded = "Detects connected headsets, car audio, and BT speakers.",
        strategy = AutoGrantStrategy.OS_DIALOG,
    ),
    BLUETOOTH_SCAN(
        "Bluetooth Scan",
        category = PermissionCategory.TASKER_PRO,
        whyNeeded = "Scans nearby BLE beacons and smart home accessories.",
        strategy = AutoGrantStrategy.OS_DIALOG,
    ),
    CAMERA_TORCH(
        "Camera & Flashlight",
        category = PermissionCategory.TASKER_PRO,
        whyNeeded = "Controls device torch and scans QR pairing codes.",
        strategy = AutoGrantStrategy.OS_DIALOG,
    ),
    WRITE_SETTINGS(
        "Modify System Settings",
        category = PermissionCategory.CORE,
        whyNeeded = "Adjusts brightness, screen timeout, and auto-rotate.",
        strategy = AutoGrantStrategy.OS_SETTINGS,
    ),
    EXACT_ALARMS(
        "Exact Alarms",
        category = PermissionCategory.CORE,
        whyNeeded = "Fires scheduled time/cron routines on the exact minute.",
        strategy = AutoGrantStrategy.OS_SETTINGS,
    ),
    BIOMETRIC(
        "Biometric Lock",
        category = PermissionCategory.OEM,
        whyNeeded = "Protects Private Space, sensitive routines, and backups.",
        strategy = AutoGrantStrategy.OS_DIALOG,
    ),
    DEVICE_ADMIN(
        "Device Admin (Lock / Policies)",
        category = PermissionCategory.TASKER_PRO,
        whyNeeded = "Allows instant screen lock and failed-unlock security triggers.",
        strategy = AutoGrantStrategy.OS_SETTINGS,
    ),
    PROMOTED_LIVE_UPDATES(
        "Promoted Live Updates",
        category = PermissionCategory.OEM,
        whyNeeded = "Displays native Android 16–18 status bar pills and lockscreen live cards.",
        strategy = AutoGrantStrategy.OS_SETTINGS,
    ),
    WRITE_SECURE_SETTINGS(
        "Write Secure Settings",
        category = PermissionCategory.PRIVILEGED,
        whyNeeded = "Toggles Private DNS, Night Light, Animation Scales, and Secure keys.",
        strategy = AutoGrantStrategy.SHIZUKU_OR_ADB,
    ),
    SHIZUKU_BRIDGE(
        "Shizuku Bridge",
        category = PermissionCategory.PRIVILEGED,
        whyNeeded = "Runs elevated Tasker actions without root on Android 11–18.",
        strategy = AutoGrantStrategy.SHIZUKU_OR_ADB,
    ),
    ROOT_SHELL(
        "Root Shell (su)",
        category = PermissionCategory.PRIVILEGED,
        whyNeeded = "Optional fallback for system-level commands on rooted devices.",
        strategy = AutoGrantStrategy.ROOT,
    ),
    TELEPHONY_CALL_SMS(
        "Telephony (Calls / Call Log)",
        requiredForFullFleetOnly = true,
        category = PermissionCategory.TASKER_PRO,
        whyNeeded = "Triggers routines on incoming calls and controls call answer/end.",
        strategy = AutoGrantStrategy.OS_DIALOG,
    ),
    SMS_RECEIVE_SEND(
        "SMS (Receive / Send)",
        requiredForFullFleetOnly = true,
        category = PermissionCategory.TASKER_PRO,
        whyNeeded = "Automates SMS-based triggers and sends alert replies.",
        strategy = AutoGrantStrategy.OS_DIALOG,
    ),
    ALL_FILES_STORAGE(
        "All Files Storage",
        requiredForFullFleetOnly = true,
        category = PermissionCategory.TASKER_PRO,
        whyNeeded = "Reads/writes arbitrary paths for Tasker file & backup actions.",
        strategy = AutoGrantStrategy.OS_SETTINGS,
    ),
}

data class PermissionHealthItem(
    val id: AutomationPermissionId,
    val granted: Boolean,
    val detail: String = "",
    val supportsTvAutoGrant: Boolean = false,
)

data class PermissionsHealthSnapshot(
    val items: List<PermissionHealthItem>,
    val isFullFleet: Boolean = false,
) {
    val grantedCount: Int get() = items.count { it.granted }
    val totalCount: Int get() = items.size
    val allHealthy: Boolean get() = items.all { it.granted }
}

/**
 * Inspects live Phone & Android TV permission health, builds 1-tap OS Settings Intents,
 * and generates Shizuku / Loopback ADB / Root auto-grant command lists.
 */
object PermissionsHealthInspector {
    private const val TAG = "PermissionsHealth"

    fun inspect(
        context: Context,
        isFullFleet: Boolean = false,
        accessibilityComponentName: String = "",
        notificationListenerComponentName: String = "",
        deviceAdminComponentName: String = "",
        shizukuAvailable: Boolean = false,
        rootAvailable: Boolean = false,
    ): PermissionsHealthSnapshot {
        val pkg = context.packageName
        val items = buildList {
            add(checkAccessibility(context, pkg, accessibilityComponentName))
            add(checkNotificationListener(context, pkg, notificationListenerComponentName))
            add(checkBatteryUnrestricted(context, pkg))
            add(PermissionHealthItem(AutomationPermissionId.OVERLAY, Settings.canDrawOverlays(context), supportsTvAutoGrant = true))
            add(checkDndAccess(context))
            add(checkUsageStats(context, pkg))
            add(checkLocationForSsid(context))
            add(checkBackgroundLocation(context))
            add(checkActivityRecognition(context))
            add(checkBluetoothConnect(context))
            add(checkBluetoothScan(context))
            add(checkRuntimePerm(context, AutomationPermissionId.CAMERA_TORCH, Manifest.permission.CAMERA))
            add(PermissionHealthItem(AutomationPermissionId.WRITE_SETTINGS, Settings.System.canWrite(context)))
            add(checkExactAlarms(context))
            add(PermissionHealthItem(AutomationPermissionId.BIOMETRIC, checkBiometricHardware(context)))
            add(checkDeviceAdmin(context, deviceAdminComponentName))
            add(checkPromotedLiveUpdates(context))
            add(checkWriteSecureSettings(context))
            add(PermissionHealthItem(AutomationPermissionId.SHIZUKU_BRIDGE, shizukuAvailable, if (shizukuAvailable) "Ready" else "Install or start Shizuku"))
            add(PermissionHealthItem(AutomationPermissionId.ROOT_SHELL, rootAvailable, if (rootAvailable) "su available" else "Optional"))
            if (isFullFleet) {
                add(checkTelephony(context))
                add(checkSms(context))
                add(checkAllFilesStorage(context))
            }
        }
        return PermissionsHealthSnapshot(items = items, isFullFleet = isFullFleet)
    }

    fun buildSettingsIntent(id: AutomationPermissionId, packageName: String): Intent {
        val pkgUri = Uri.parse("package:$packageName")
        return when (id) {
            AutomationPermissionId.ACCESSIBILITY -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            AutomationPermissionId.NOTIFICATION_LISTENER -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            AutomationPermissionId.UNRESTRICTED_BATTERY -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)
            AutomationPermissionId.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)
            AutomationPermissionId.DND_POLICY -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            AutomationPermissionId.USAGE_STATS -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            AutomationPermissionId.WRITE_SETTINGS -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkgUri)
            AutomationPermissionId.EXACT_ALARMS ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri)
                else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
            AutomationPermissionId.ALL_FILES_STORAGE ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri)
                else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
            AutomationPermissionId.PROMOTED_LIVE_UPDATES ->
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Generates loopback ADB shell commands used to auto-grant core TV permissions. */
    fun buildTvAutoGrantCommands(
        packageName: String,
        accessibilityServiceComponent: String = "",
        notificationListenerComponent: String = "",
    ): List<String> = buildList {
        add("cmd deviceidle whitelist +$packageName")
        add("appops set $packageName SYSTEM_ALERT_WINDOW allow")
        add("appops set $packageName GET_USAGE_STATS allow")
        if (notificationListenerComponent.isNotBlank()) {
            add("cmd notification allow_listener $notificationListenerComponent")
        }
        if (accessibilityServiceComponent.isNotBlank()) {
            add("settings put secure enabled_accessibility_services $accessibilityServiceComponent")
            add("settings put secure accessibility_enabled 1")
        }
    }

    /** Generates full Shizuku / ADB / Root auto-grant command list for full automation capabilities. */
    fun buildAutoGrantCommands(
        packageName: String,
        accessibilityServiceComponent: String = "",
        notificationListenerComponent: String = "",
        isFullFleet: Boolean = false,
    ): List<String> = buildList {
        addAll(buildTvAutoGrantCommands(packageName, accessibilityServiceComponent, notificationListenerComponent))
        add("pm grant $packageName android.permission.WRITE_SECURE_SETTINGS")
        add("pm grant $packageName android.permission.DUMP")
        add("pm grant $packageName android.permission.READ_LOGS")
        add("pm grant $packageName android.permission.POST_NOTIFICATIONS")
        add("pm grant $packageName android.permission.ACCESS_FINE_LOCATION")
        add("pm grant $packageName android.permission.ACCESS_BACKGROUND_LOCATION")
        add("pm grant $packageName android.permission.ACTIVITY_RECOGNITION")
        add("pm grant $packageName android.permission.BLUETOOTH_CONNECT")
        add("pm grant $packageName android.permission.BLUETOOTH_SCAN")
        add("pm grant $packageName android.permission.CAMERA")
        if (isFullFleet) {
            add("pm grant $packageName android.permission.READ_PHONE_STATE")
            add("pm grant $packageName android.permission.ANSWER_PHONE_CALLS")
            add("pm grant $packageName android.permission.READ_CALL_LOG")
            add("pm grant $packageName android.permission.RECEIVE_SMS")
            add("pm grant $packageName android.permission.SEND_SMS")
            add("pm grant $packageName android.permission.READ_SMS")
            add("appops set $packageName MANAGE_EXTERNAL_STORAGE allow")
        }
    }

    suspend fun autoGrantOnTvViaLoopbackAdb(
        packageName: String,
        accessibilityServiceComponent: String = "",
        notificationListenerComponent: String = "",
        shellExecutor: suspend (String) -> Result<String>,
    ): Map<String, Boolean> {
        val results = linkedMapOf<String, Boolean>()
        for (cmd in buildTvAutoGrantCommands(packageName, accessibilityServiceComponent, notificationListenerComponent)) {
            val ok = runCatching { shellExecutor(cmd).isSuccess }.getOrElse { err ->
                FaserfLogger.w(TAG, "TV auto-grant command failed ($cmd): ${err.message}", err)
                false
            }
            results[cmd] = ok
        }
        return results
    }

    private fun checkAccessibility(context: Context, pkg: String, component: String): PermissionHealthItem {
        val enabled = runCatching {
            val raw = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            if (component.isNotBlank()) raw.contains(component) else raw.contains(pkg)
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "Accessibility check failed: ${err.message}")
            false
        }
        return PermissionHealthItem(AutomationPermissionId.ACCESSIBILITY, enabled, supportsTvAutoGrant = true)
    }

    private fun checkNotificationListener(context: Context, pkg: String, component: String): PermissionHealthItem {
        val enabled = runCatching {
            val raw = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            if (component.isNotBlank()) raw.contains(component) else raw.contains(pkg)
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "NotificationListener check failed: ${err.message}")
            false
        }
        return PermissionHealthItem(AutomationPermissionId.NOTIFICATION_LISTENER, enabled, supportsTvAutoGrant = true)
    }

    private fun checkBatteryUnrestricted(context: Context, pkg: String): PermissionHealthItem {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return PermissionHealthItem(
            AutomationPermissionId.UNRESTRICTED_BATTERY,
            pm?.isIgnoringBatteryOptimizations(pkg) == true,
            supportsTvAutoGrant = true,
        )
    }

    private fun checkDndAccess(context: Context): PermissionHealthItem {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        return PermissionHealthItem(AutomationPermissionId.DND_POLICY, nm?.isNotificationPolicyAccessGranted == true)
    }

    private fun checkUsageStats(context: Context, pkg: String): PermissionHealthItem {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
        val granted = runCatching {
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps?.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), pkg)
            } else {
                appOps?.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), pkg)
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "UsageStats check failed: ${err.message}")
            false
        }
        return PermissionHealthItem(AutomationPermissionId.USAGE_STATS, granted, supportsTvAutoGrant = true)
    }

    private fun checkLocationForSsid(context: Context): PermissionHealthItem {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return PermissionHealthItem(AutomationPermissionId.LOCATION_WIFI_SSID, fine || coarse)
    }

    private fun checkBackgroundLocation(context: Context): PermissionHealthItem {
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else true
        return PermissionHealthItem(AutomationPermissionId.BACKGROUND_LOCATION, ok, supportsTvAutoGrant = true)
    }

    private fun checkActivityRecognition(context: Context): PermissionHealthItem {
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED
        } else true
        return PermissionHealthItem(AutomationPermissionId.ACTIVITY_RECOGNITION, ok, supportsTvAutoGrant = true)
    }

    private fun checkBluetoothConnect(context: Context): PermissionHealthItem {
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
        return PermissionHealthItem(AutomationPermissionId.BLUETOOTH_CONNECT, ok)
    }

    private fun checkBluetoothScan(context: Context): PermissionHealthItem {
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else true
        return PermissionHealthItem(AutomationPermissionId.BLUETOOTH_SCAN, ok)
    }

    private fun checkRuntimePerm(context: Context, id: AutomationPermissionId, perm: String): PermissionHealthItem =
        PermissionHealthItem(id, ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED)

    private fun checkExactAlarms(context: Context): PermissionHealthItem {
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.canScheduleExactAlarms() == true
        } else true
        return PermissionHealthItem(AutomationPermissionId.EXACT_ALARMS, ok)
    }

    private fun checkBiometricHardware(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                (context.packageManager.hasSystemFeature(PackageManager.FEATURE_FACE) ||
                    context.packageManager.hasSystemFeature(PackageManager.FEATURE_IRIS)))

    private fun checkDeviceAdmin(context: Context, component: String): PermissionHealthItem {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val active = runCatching {
            if (component.isNotBlank()) {
                val cn = ComponentName.unflattenFromString(component)
                cn != null && dpm?.isAdminActive(cn) == true
            } else {
                dpm?.activeAdmins?.any { it.packageName == context.packageName } == true
            }
        }.getOrDefault(false)
        return PermissionHealthItem(AutomationPermissionId.DEVICE_ADMIN, active)
    }

    private fun checkPromotedLiveUpdates(context: Context): PermissionHealthItem {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val enabled = nm?.areNotificationsEnabled() == true
        val promoted = if (Build.VERSION.SDK_INT >= 36 && nm != null) {
            runCatching {
                nm.javaClass.getMethod("canPostPromotedNotifications").invoke(nm) as? Boolean ?: enabled
            }.getOrDefault(enabled)
        } else enabled
        return PermissionHealthItem(AutomationPermissionId.PROMOTED_LIVE_UPDATES, promoted)
    }

    private fun checkWriteSecureSettings(context: Context): PermissionHealthItem =
        PermissionHealthItem(
            AutomationPermissionId.WRITE_SECURE_SETTINGS,
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED,
            supportsTvAutoGrant = true,
        )

    private fun checkTelephony(context: Context): PermissionHealthItem {
        val callOk = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        return PermissionHealthItem(AutomationPermissionId.TELEPHONY_CALL_SMS, callOk, supportsTvAutoGrant = true)
    }

    private fun checkSms(context: Context): PermissionHealthItem {
        val rx = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        val tx = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        return PermissionHealthItem(AutomationPermissionId.SMS_RECEIVE_SEND, rx && tx, supportsTvAutoGrant = true)
    }

    private fun checkAllFilesStorage(context: Context): PermissionHealthItem {
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        return PermissionHealthItem(AutomationPermissionId.ALL_FILES_STORAGE, ok, supportsTvAutoGrant = true)
    }
}
