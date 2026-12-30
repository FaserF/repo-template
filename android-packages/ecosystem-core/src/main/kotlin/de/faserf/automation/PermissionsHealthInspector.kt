// SPDX-License-Identifier: MIT
package de.faserf.automation

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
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

/**
 * Inspects live Phone & Android TV permission health, builds 1-tap OS Role/Settings Intents,
 * and generates Shizuku / Loopback ADB / Root auto-grant command lists.
 */
object PermissionsHealthInspector {
    private const val TAG = "PermissionsHealth"
    const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

    fun inspect(
        context: Context,
        isFullFleet: Boolean = false,
        accessibilityComponentName: String = "",
        notificationListenerComponentName: String = "",
        deviceAdminComponentName: String = "",
        shizukuAvailable: Boolean = false,
        rootAvailable: Boolean = false,
        isTv: Boolean = false,
        apiLevel: Int = Build.VERSION.SDK_INT,
        autoDetectPrivilege: Boolean = true,
    ): PermissionsHealthSnapshot {
        val pkg = context.packageName
        val priv = if (autoDetectPrivilege) PrivilegeAutoDetector.detect(context) else null
        val effShizuku = shizukuAvailable || priv?.shizukuReady == true
        val effRoot = rootAvailable || priv?.rootAvailable == true
        val effPriv = priv ?: PrivilegeEnvironment(if (effShizuku) ShizukuDetectionStatus.GRANTED else ShizukuDetectionStatus.NOT_INSTALLED, rootSuPath = if (effRoot) "su" else null)
        val items = AutomationPermissionId.entries.mapNotNull { id ->
            if (!id.isApplicable(isTv = isTv, apiLevel = apiLevel, isFullFleet = isFullFleet)) return@mapNotNull null
            val item = inspectSingle(context, pkg, id, apiLevel, accessibilityComponentName, notificationListenerComponentName, deviceAdminComponentName, effShizuku, effRoot)
            if (!PermissionCapabilityDetector.isApplicableOnDevice(context, id, isTv, apiLevel, isFullFleet, effPriv, item.granted)) return@mapNotNull null
            when {
                id == AutomationPermissionId.SHIZUKU_BRIDGE && priv != null -> item.copy(detail = PrivilegeAutoDetector.shizukuDetail(priv.shizukuStatus))
                id == AutomationPermissionId.ROOT_SHELL && priv != null -> item.copy(detail = PrivilegeAutoDetector.rootDetail(priv))
                else -> item
            }
        }
        return PermissionsHealthSnapshot(items = items, isFullFleet = isFullFleet)
    }

    private fun inspectSingle(
        context: Context,
        pkg: String,
        id: AutomationPermissionId,
        apiLevel: Int,
        accessibilityComponentName: String,
        notificationListenerComponentName: String,
        deviceAdminComponentName: String,
        shizukuAvailable: Boolean,
        rootAvailable: Boolean,
    ): PermissionHealthItem = when (id) {
        AutomationPermissionId.DEFAULT_HOME -> PermissionHealthItem(id, isDefaultLauncher(context, pkg))
        AutomationPermissionId.DEFAULT_ASSISTANT -> PermissionHealthItem(id, isRoleHeld(context, RoleManager.ROLE_ASSISTANT))
        AutomationPermissionId.POST_NOTIFICATIONS -> {
            val ok = apiLevel < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            PermissionHealthItem(id, ok)
        }
        AutomationPermissionId.INSTALL_UNKNOWN_APPS -> {
            val ok = apiLevel < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()
            PermissionHealthItem(id, ok)
        }
        AutomationPermissionId.ACCESSIBILITY -> checkAccessibility(context, pkg, accessibilityComponentName)
        AutomationPermissionId.NOTIFICATION_LISTENER -> checkNotificationListener(context, pkg, notificationListenerComponentName)
        AutomationPermissionId.UNRESTRICTED_BATTERY -> checkBatteryUnrestricted(context, pkg)
        AutomationPermissionId.OVERLAY -> PermissionHealthItem(id, Settings.canDrawOverlays(context), supportsTvAutoGrant = true)
        AutomationPermissionId.DND_POLICY -> checkDndAccess(context)
        AutomationPermissionId.USAGE_STATS -> checkUsageStats(context, pkg)
        AutomationPermissionId.LOCATION_WIFI_SSID -> checkLocationForSsid(context)
        AutomationPermissionId.BACKGROUND_LOCATION -> checkBackgroundLocation(context, apiLevel)
        AutomationPermissionId.ACTIVITY_RECOGNITION -> checkActivityRecognition(context, apiLevel)
        AutomationPermissionId.BLUETOOTH_CONNECT -> checkBluetoothConnect(context, apiLevel)
        AutomationPermissionId.BLUETOOTH_SCAN -> checkBluetoothScan(context, apiLevel)
        AutomationPermissionId.CAMERA_TORCH -> checkRuntimePerm(context, id, Manifest.permission.CAMERA)
        AutomationPermissionId.WRITE_SETTINGS -> PermissionHealthItem(id, Settings.System.canWrite(context))
        AutomationPermissionId.EXACT_ALARMS -> checkExactAlarms(context, apiLevel)
        AutomationPermissionId.CALENDAR -> checkRuntimePerm(context, id, Manifest.permission.READ_CALENDAR)
        AutomationPermissionId.CONTACTS -> checkRuntimePerm(context, id, Manifest.permission.READ_CONTACTS)
        AutomationPermissionId.BIOMETRIC -> PermissionHealthItem(id, checkBiometricHardware(context))
        AutomationPermissionId.DEVICE_ADMIN -> checkDeviceAdmin(context, deviceAdminComponentName)
        AutomationPermissionId.PROMOTED_LIVE_UPDATES -> checkPromotedLiveUpdates(context, apiLevel)
        AutomationPermissionId.LOCAL_NETWORK -> checkLocalNetwork(context, apiLevel)
        AutomationPermissionId.WRITE_SECURE_SETTINGS -> checkWriteSecureSettings(context)
        AutomationPermissionId.SHIZUKU_BRIDGE -> PermissionHealthItem(id, shizukuAvailable, if (shizukuAvailable) "Ready" else "Install or start Shizuku")
        AutomationPermissionId.ROOT_SHELL -> PermissionHealthItem(id, rootAvailable, if (rootAvailable) "su available" else "Optional")
        AutomationPermissionId.TELEPHONY_CALL_SMS -> checkTelephony(context)
        AutomationPermissionId.SMS_RECEIVE_SEND -> checkSms(context)
        AutomationPermissionId.ALL_FILES_STORAGE -> checkAllFilesStorage(context, apiLevel)
    }

    /** Returns a RoleManager request Intent for `DEFAULT_HOME` / `DEFAULT_ASSISTANT` if supported and unheld. */
    fun buildRoleRequestIntent(context: Context, id: AutomationPermissionId): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val roleName = when (id) {
            AutomationPermissionId.DEFAULT_HOME -> RoleManager.ROLE_HOME
            AutomationPermissionId.DEFAULT_ASSISTANT -> RoleManager.ROLE_ASSISTANT
            else -> return null
        }
        val roleManager = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager ?: return null
        if (!roleManager.isRoleAvailable(roleName) || roleManager.isRoleHeld(roleName)) return null
        return runCatching { roleManager.createRequestRoleIntent(roleName) }.getOrNull()
    }

    /** Builds the official Android Device Admin activation prompt Intent (launch via ActivityResultLauncher without NEW_TASK). */
    fun buildDeviceAdminIntent(
        packageName: String,
        deviceAdminComponentName: String = "$packageName/de.faserf.hamqtt.AutomationDeviceAdminReceiver",
        explanation: String = "Enables instant screen lock and security automation rules.",
    ): Intent {
        val cn = ComponentName.unflattenFromString(deviceAdminComponentName)
            ?: ComponentName(packageName, "de.faserf.hamqtt.AutomationDeviceAdminReceiver")
        return Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, cn)
            if (explanation.isNotBlank()) {
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, explanation)
            }
        }
    }

    /** Launches installed Shizuku manager app or falls back to the official Shizuku download page. */
    fun buildShizukuActionIntent(context: Context): Intent {
        val pm = context.packageManager
        val shizukuLaunch = listOf(
            "moe.shizuku.privileged.api",
            "moe.shizuku.manager",
        ).firstNotNullOfOrNull { pkg -> runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() }
        if (shizukuLaunch != null) return shizukuLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Returns launch Intent for an installed root manager (Magisk, KernelSU, APatch), or `null` if none found. */
    fun findRootManagerIntent(context: Context): Intent? {
        val pm = context.packageManager
        return listOf(
            "com.topjohnwu.magisk",
            "me.weishu.kernelsu",
            "com.rifsxd.ksunext",
            "me.bmax.apatch",
        ).firstNotNullOfOrNull { pkg -> runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() }
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    internal fun resolveSettingsAction(id: AutomationPermissionId, apiLevel: Int = Build.VERSION.SDK_INT): String = when (id) {
        AutomationPermissionId.DEFAULT_HOME -> Settings.ACTION_HOME_SETTINGS
        AutomationPermissionId.DEFAULT_ASSISTANT -> Settings.ACTION_VOICE_INPUT_SETTINGS
        AutomationPermissionId.POST_NOTIFICATIONS,
        AutomationPermissionId.PROMOTED_LIVE_UPDATES,
        -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
        AutomationPermissionId.INSTALL_UNKNOWN_APPS ->
            if (apiLevel >= Build.VERSION_CODES.O) Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
            else Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        AutomationPermissionId.ACCESSIBILITY -> Settings.ACTION_ACCESSIBILITY_SETTINGS
        AutomationPermissionId.NOTIFICATION_LISTENER -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
        AutomationPermissionId.UNRESTRICTED_BATTERY -> Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
        AutomationPermissionId.OVERLAY -> Settings.ACTION_MANAGE_OVERLAY_PERMISSION
        AutomationPermissionId.DND_POLICY -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
        AutomationPermissionId.USAGE_STATS -> Settings.ACTION_USAGE_ACCESS_SETTINGS
        AutomationPermissionId.WRITE_SETTINGS -> Settings.ACTION_MANAGE_WRITE_SETTINGS
        AutomationPermissionId.EXACT_ALARMS ->
            if (apiLevel >= Build.VERSION_CODES.S) Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM
            else Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        AutomationPermissionId.ALL_FILES_STORAGE ->
            if (apiLevel >= Build.VERSION_CODES.R) Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION
            else Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        AutomationPermissionId.DEVICE_ADMIN -> Settings.ACTION_SECURITY_SETTINGS
        AutomationPermissionId.BIOMETRIC ->
            if (apiLevel >= Build.VERSION_CODES.R) Settings.ACTION_BIOMETRIC_ENROLL
            else Settings.ACTION_SECURITY_SETTINGS
        AutomationPermissionId.SHIZUKU_BRIDGE -> Intent.ACTION_VIEW
        AutomationPermissionId.WRITE_SECURE_SETTINGS -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
        AutomationPermissionId.ROOT_SHELL -> Intent.ACTION_VIEW
        else -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
    }

    fun buildSettingsIntent(id: AutomationPermissionId, packageName: String): Intent {
        val pkgUri = Uri.parse("package:$packageName")
        val action = resolveSettingsAction(id)
        return when (id) {
            AutomationPermissionId.POST_NOTIFICATIONS,
            AutomationPermissionId.PROMOTED_LIVE_UPDATES,
            -> Intent(action).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            AutomationPermissionId.INSTALL_UNKNOWN_APPS,
            AutomationPermissionId.UNRESTRICTED_BATTERY,
            AutomationPermissionId.OVERLAY,
            AutomationPermissionId.WRITE_SETTINGS,
            AutomationPermissionId.EXACT_ALARMS,
            AutomationPermissionId.ALL_FILES_STORAGE,
            -> Intent(action, pkgUri)
            AutomationPermissionId.SHIZUKU_BRIDGE -> Intent(action, Uri.parse("https://shizuku.rikka.app/download/"))
            AutomationPermissionId.ROOT_SHELL -> Intent(action, Uri.parse("https://github.com/topjohnwu/Magisk/releases"))
            AutomationPermissionId.DEFAULT_HOME,
            AutomationPermissionId.DEFAULT_ASSISTANT,
            AutomationPermissionId.ACCESSIBILITY,
            AutomationPermissionId.NOTIFICATION_LISTENER,
            AutomationPermissionId.DND_POLICY,
            AutomationPermissionId.USAGE_STATS,
            AutomationPermissionId.DEVICE_ADMIN,
            AutomationPermissionId.BIOMETRIC,
            AutomationPermissionId.WRITE_SECURE_SETTINGS,
            -> Intent(action)
            else -> Intent(action, pkgUri)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Formats a copyable single-permission `adb shell` command for guides, if supported. */
    fun buildSingleAdbCommand(
        id: AutomationPermissionId,
        packageName: String,
        accessibilityServiceComponent: String = "",
        notificationListenerComponent: String = "",
    ): String? {
        val tmpl = id.adbCommandTemplate ?: return null
        val a11y = accessibilityServiceComponent.ifBlank { "$packageName/de.faserf.hamqtt.LauncherAccessibilityService" }
        val notif = notificationListenerComponent.ifBlank { "$packageName/de.faserf.hamqtt.LauncherNotificationListenerService" }
        return "adb shell " + tmpl
            .replace("{pkg}", packageName)
            .replace("{a11y}", a11y)
            .replace("{notif}", notif)
    }

    /** Generates loopback ADB shell commands used to auto-grant core TV permissions (exactly 6 commands). */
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
        deviceAdminComponent: String = "",
        includeAssistantRole: Boolean = true,
        apiLevel: Int = Build.VERSION.SDK_INT,
    ): List<String> = buildList {
        addAll(buildTvAutoGrantCommands(packageName, accessibilityServiceComponent, notificationListenerComponent))
        add("cmd notification allow_dnd $packageName")
        add("appops set $packageName REQUEST_INSTALL_PACKAGES allow")
        add("appops set $packageName WRITE_SETTINGS allow")
        add("appops set $packageName SCHEDULE_EXACT_ALARM allow")
        add("appops set $packageName PROJECT_MEDIA allow")
        add("appops set $packageName AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore")
        if (apiLevel >= 36) add("appops set $packageName POST_PROMOTED_NOTIFICATIONS allow")
        if (includeAssistantRole && apiLevel >= Build.VERSION_CODES.Q) add("cmd role add-role-holder android.app.role.ASSISTANT $packageName")
        if (deviceAdminComponent.isNotBlank()) add("dpm set-active-admin $deviceAdminComponent")
        add("pm grant $packageName android.permission.WRITE_SECURE_SETTINGS")
        if (apiLevel >= Build.VERSION_CODES.TIRAMISU) add("pm grant $packageName android.permission.POST_NOTIFICATIONS")
        if (apiLevel >= 36) add("pm grant $packageName $PERMISSION_ACCESS_LOCAL_NETWORK")
        add("pm grant $packageName android.permission.ACCESS_FINE_LOCATION")
        add("pm grant $packageName android.permission.ACCESS_COARSE_LOCATION")
        if (apiLevel >= Build.VERSION_CODES.Q) {
            add("pm grant $packageName android.permission.ACCESS_BACKGROUND_LOCATION")
            add("pm grant $packageName android.permission.ACTIVITY_RECOGNITION")
        }
        if (apiLevel >= Build.VERSION_CODES.S) {
            add("pm grant $packageName android.permission.BLUETOOTH_CONNECT")
            add("pm grant $packageName android.permission.BLUETOOTH_SCAN")
            add("pm grant $packageName android.permission.BLUETOOTH_ADVERTISE")
        }
        add("pm grant $packageName android.permission.CAMERA")
        add("pm grant $packageName android.permission.RECORD_AUDIO")
        add("pm grant $packageName android.permission.READ_CALENDAR")
        add("pm grant $packageName android.permission.READ_CONTACTS")
        if (apiLevel >= Build.VERSION_CODES.TIRAMISU) {
            add("pm grant $packageName android.permission.READ_MEDIA_IMAGES")
        } else {
            add("pm grant $packageName android.permission.READ_EXTERNAL_STORAGE")
        }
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

    private fun isDefaultLauncher(context: Context, pkg: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                return roleManager.isRoleHeld(RoleManager.ROLE_HOME)
            }
        }
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        return resolved?.activityInfo?.packageName == pkg
    }

    private fun isRoleHeld(context: Context, roleName: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val roleManager = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager ?: return false
        return runCatching { roleManager.isRoleAvailable(roleName) && roleManager.isRoleHeld(roleName) }.getOrDefault(false)
    }

    private fun checkAccessibility(context: Context, pkg: String, component: String): PermissionHealthItem {
        val enabled = runCatching {
            val raw = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            if (component.isNotBlank()) raw.contains(component) else raw.contains(pkg)
        }.onFailure { FaserfLogger.w(TAG, "Accessibility check failed: ${it.message}") }.getOrDefault(false)
        return PermissionHealthItem(AutomationPermissionId.ACCESSIBILITY, enabled, supportsTvAutoGrant = true)
    }

    private fun checkNotificationListener(context: Context, pkg: String, component: String): PermissionHealthItem {
        val enabled = runCatching {
            val raw = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            if (component.isNotBlank()) raw.contains(component) else raw.contains(pkg)
        }.onFailure { FaserfLogger.w(TAG, "NotificationListener check failed: ${it.message}") }.getOrDefault(false)
        return PermissionHealthItem(AutomationPermissionId.NOTIFICATION_LISTENER, enabled, supportsTvAutoGrant = true)
    }

    private fun checkBatteryUnrestricted(context: Context, pkg: String): PermissionHealthItem =
        PermissionHealthItem(
            AutomationPermissionId.UNRESTRICTED_BATTERY,
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isIgnoringBatteryOptimizations(pkg) == true,
            supportsTvAutoGrant = true,
        )

    private fun checkDndAccess(context: Context): PermissionHealthItem =
        PermissionHealthItem(
            AutomationPermissionId.DND_POLICY,
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.isNotificationPolicyAccessGranted == true,
        )

    private fun checkUsageStats(context: Context, pkg: String): PermissionHealthItem {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
        val granted = runCatching {
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps?.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), pkg)
            } else appOps?.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), pkg)
            mode == AppOpsManager.MODE_ALLOWED
        }.onFailure { FaserfLogger.w(TAG, "UsageStats check failed: ${it.message}") }.getOrDefault(false)
        return PermissionHealthItem(AutomationPermissionId.USAGE_STATS, granted, supportsTvAutoGrant = true)
    }

    private fun checkLocationForSsid(context: Context): PermissionHealthItem = PermissionHealthItem(
        AutomationPermissionId.LOCATION_WIFI_SSID,
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED,
    )

    private fun checkBackgroundLocation(context: Context, apiLevel: Int): PermissionHealthItem = PermissionHealthItem(
        AutomationPermissionId.BACKGROUND_LOCATION,
        apiLevel < Build.VERSION_CODES.Q || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED,
        supportsTvAutoGrant = true,
    )

    private fun checkActivityRecognition(context: Context, apiLevel: Int): PermissionHealthItem = PermissionHealthItem(
        AutomationPermissionId.ACTIVITY_RECOGNITION,
        apiLevel < Build.VERSION_CODES.Q || ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED,
        supportsTvAutoGrant = true,
    )

    private fun checkBluetoothConnect(context: Context, apiLevel: Int): PermissionHealthItem {
        val ok = apiLevel < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        return PermissionHealthItem(AutomationPermissionId.BLUETOOTH_CONNECT, ok)
    }

    private fun checkBluetoothScan(context: Context, apiLevel: Int): PermissionHealthItem {
        val ok = apiLevel < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        return PermissionHealthItem(AutomationPermissionId.BLUETOOTH_SCAN, ok)
    }

    private fun checkRuntimePerm(context: Context, id: AutomationPermissionId, perm: String): PermissionHealthItem =
        PermissionHealthItem(id, ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED)

    private fun checkExactAlarms(context: Context, apiLevel: Int): PermissionHealthItem {
        val ok = if (apiLevel >= Build.VERSION_CODES.S) {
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

    private fun checkPromotedLiveUpdates(context: Context, apiLevel: Int): PermissionHealthItem {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val enabled = nm?.areNotificationsEnabled() == true
        val promoted = if (apiLevel >= 36 && nm != null) {
            runCatching {
                nm.javaClass.getMethod("canPostPromotedNotifications").invoke(nm) as? Boolean ?: enabled
            }.getOrDefault(enabled)
        } else enabled
        return PermissionHealthItem(AutomationPermissionId.PROMOTED_LIVE_UPDATES, promoted)
    }

    private fun checkLocalNetwork(context: Context, apiLevel: Int): PermissionHealthItem {
        val ok = if (apiLevel >= 36) {
            ContextCompat.checkSelfPermission(context, PERMISSION_ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
        } else true
        return PermissionHealthItem(AutomationPermissionId.LOCAL_NETWORK, ok, supportsTvAutoGrant = true)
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

    private fun checkAllFilesStorage(context: Context, apiLevel: Int): PermissionHealthItem {
        val ok = if (apiLevel >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
        return PermissionHealthItem(AutomationPermissionId.ALL_FILES_STORAGE, ok, supportsTvAutoGrant = true)
    }
}
