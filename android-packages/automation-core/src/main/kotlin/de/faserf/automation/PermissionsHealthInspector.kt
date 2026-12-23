// SPDX-License-Identifier: MIT
package de.faserf.automation

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import de.faserf.ecosystem.logging.FaserfLogger

enum class AutomationPermissionId(val title: String, val requiredForFullFleetOnly: Boolean = false) {
    ACCESSIBILITY("Accessibility Service"),
    NOTIFICATION_LISTENER("Notification Listener"),
    UNRESTRICTED_BATTERY("Unrestricted Battery"),
    OVERLAY("Display Over Other Apps"),
    DND_POLICY("Do Not Disturb Access"),
    USAGE_STATS("Usage Stats Access"),
    LOCATION_WIFI_SSID("Location (Wi-Fi SSID)"),
    BLUETOOTH_CONNECT("Bluetooth Connect"),
    WRITE_SETTINGS("Modify System Settings"),
    EXACT_ALARMS("Exact Alarms"),
    TELEPHONY_CALL_SMS("Telephony (Calls / SMS)", requiredForFullFleetOnly = true),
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
 * and auto-grants TV-capable permissions via Loopback ADB (`127.0.0.1:5555`).
 */
object PermissionsHealthInspector {
    private const val TAG = "PermissionsHealth"

    fun inspect(
        context: Context,
        isFullFleet: Boolean = false,
        accessibilityComponentName: String = "",
        notificationListenerComponentName: String = "",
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
            add(checkBluetoothConnect(context))
            add(PermissionHealthItem(AutomationPermissionId.WRITE_SETTINGS, Settings.System.canWrite(context)))
            add(checkExactAlarms(context))
            if (isFullFleet) add(checkTelephony(context))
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
            AutomationPermissionId.LOCATION_WIFI_SSID,
            AutomationPermissionId.BLUETOOTH_CONNECT,
            AutomationPermissionId.TELEPHONY_CALL_SMS,
            -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Generates loopback ADB shell commands used to auto-grant TV permissions without manual menus. */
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

    private fun checkBluetoothConnect(context: Context): PermissionHealthItem {
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
        return PermissionHealthItem(AutomationPermissionId.BLUETOOTH_CONNECT, ok)
    }

    private fun checkExactAlarms(context: Context): PermissionHealthItem {
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.canScheduleExactAlarms() == true
        } else true
        return PermissionHealthItem(AutomationPermissionId.EXACT_ALARMS, ok)
    }

    private fun checkTelephony(context: Context): PermissionHealthItem {
        val callOk = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        return PermissionHealthItem(AutomationPermissionId.TELEPHONY_CALL_SMS, callOk)
    }
}
