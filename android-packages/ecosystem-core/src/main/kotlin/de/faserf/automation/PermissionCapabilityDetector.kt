// SPDX-License-Identifier: MIT
package de.faserf.automation

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/**
 * Snapshot describing whether the 1-tap Auto-Grant button should be enabled on the current device
 * and explaining clearly why it is disabled when unavailable.
 */
data class AutoGrantAvailability(
    val enabled: Boolean,
    val autoGrantableMissingCount: Int,
    val disabledReasonEn: String = "",
    val disabledReasonDe: String = "",
)

/**
 * Auto-detects per-device permission applicability (e.g., skipping Root on unrooted devices,
 * Shizuku when not installed, and phone/unsupported TV system screens) and builds targeted
 * shell auto-grant commands strictly for *currently missing* permissions.
 */
object PermissionCapabilityDetector {
    private val AUTO_GRANTABLE_IDS: Set<AutomationPermissionId> = setOf(
        AutomationPermissionId.DEFAULT_HOME,
        AutomationPermissionId.DEFAULT_ASSISTANT,
        AutomationPermissionId.POST_NOTIFICATIONS,
        AutomationPermissionId.INSTALL_UNKNOWN_APPS,
        AutomationPermissionId.ACCESSIBILITY,
        AutomationPermissionId.NOTIFICATION_LISTENER,
        AutomationPermissionId.UNRESTRICTED_BATTERY,
        AutomationPermissionId.OVERLAY,
        AutomationPermissionId.DND_POLICY,
        AutomationPermissionId.USAGE_STATS,
        AutomationPermissionId.LOCATION_WIFI_SSID,
        AutomationPermissionId.BACKGROUND_LOCATION,
        AutomationPermissionId.ACTIVITY_RECOGNITION,
        AutomationPermissionId.BLUETOOTH_CONNECT,
        AutomationPermissionId.BLUETOOTH_SCAN,
        AutomationPermissionId.CAMERA_TORCH,
        AutomationPermissionId.WRITE_SETTINGS,
        AutomationPermissionId.EXACT_ALARMS,
        AutomationPermissionId.CALENDAR,
        AutomationPermissionId.CONTACTS,
        AutomationPermissionId.PROMOTED_LIVE_UPDATES,
        AutomationPermissionId.LOCAL_NETWORK,
        AutomationPermissionId.WRITE_SECURE_SETTINGS,
        AutomationPermissionId.TELEPHONY_CALL_SMS,
        AutomationPermissionId.SMS_RECEIVE_SEND,
    )

    fun isApplicableOnDevice(
        context: Context,
        id: AutomationPermissionId,
        isTv: Boolean,
        apiLevel: Int,
        isFullFleet: Boolean,
        priv: PrivilegeEnvironment,
        alreadyGranted: Boolean = false,
    ): Boolean {
        if (!id.isApplicable(isTv = isTv, apiLevel = apiLevel, isFullFleet = isFullFleet)) {
            return false
        }
        val pm = context.packageManager
        val hasPrivBackend = priv.shizukuStatus != ShizukuDetectionStatus.NOT_INSTALLED ||
            priv.rootSuPath != null ||
            priv.rootManagerPackage != null
        return when (id) {
            AutomationPermissionId.ROOT_SHELL -> priv.rootSuPath != null || priv.rootManagerPackage != null
            AutomationPermissionId.SHIZUKU_BRIDGE -> priv.shizukuStatus != ShizukuDetectionStatus.NOT_INSTALLED
            AutomationPermissionId.WRITE_SECURE_SETTINGS -> alreadyGranted || hasPrivBackend
            AutomationPermissionId.DEVICE_ADMIN -> if (isTv) {
                pm.hasSystemFeature(PackageManager.FEATURE_DEVICE_ADMIN) &&
                    canResolveIntent(pm, Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN))
            } else {
                true
            }
            AutomationPermissionId.DND_POLICY -> if (isTv) {
                canResolveIntent(pm, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            } else {
                true
            }
            AutomationPermissionId.ALL_FILES_STORAGE -> if (isTv) {
                apiLevel >= Build.VERSION_CODES.R &&
                    canResolveIntent(pm, Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION))
            } else {
                true
            }
            else -> true
        }
    }

    /** Pure JVM-testable variant for applicability filtering without Android Context. */
    fun isApplicableWithCapabilities(
        id: AutomationPermissionId,
        isTv: Boolean,
        apiLevel: Int,
        isFullFleet: Boolean,
        priv: PrivilegeEnvironment,
        alreadyGranted: Boolean = false,
        hasDeviceAdminUi: Boolean = !isTv,
        hasDndUi: Boolean = !isTv,
        hasAllFilesUi: Boolean = !isTv,
    ): Boolean {
        if (!id.isApplicable(isTv = isTv, apiLevel = apiLevel, isFullFleet = isFullFleet)) {
            return false
        }
        val hasPrivBackend = priv.shizukuStatus != ShizukuDetectionStatus.NOT_INSTALLED ||
            priv.rootSuPath != null ||
            priv.rootManagerPackage != null
        return when (id) {
            AutomationPermissionId.ROOT_SHELL -> priv.rootSuPath != null || priv.rootManagerPackage != null
            AutomationPermissionId.SHIZUKU_BRIDGE -> priv.shizukuStatus != ShizukuDetectionStatus.NOT_INSTALLED
            AutomationPermissionId.WRITE_SECURE_SETTINGS -> alreadyGranted || hasPrivBackend
            AutomationPermissionId.DEVICE_ADMIN -> !isTv || hasDeviceAdminUi
            AutomationPermissionId.DND_POLICY -> !isTv || hasDndUi
            AutomationPermissionId.ALL_FILES_STORAGE -> !isTv || (apiLevel >= Build.VERSION_CODES.R && hasAllFilesUi)
            else -> true
        }
    }

    fun canAutoGrant(id: AutomationPermissionId): Boolean =
        id in AUTO_GRANTABLE_IDS || id.adbCommandTemplate != null

    fun computeAutoGrantAvailability(
        snapshot: PermissionsHealthSnapshot,
        priv: PrivilegeEnvironment,
        loopbackAdbAvailable: Boolean,
    ): AutoGrantAvailability {
        val missing = snapshot.items.filterNot { it.granted }
        if (missing.isEmpty()) {
            return AutoGrantAvailability(enabled = false, autoGrantableMissingCount = 0)
        }
        val autoGrantable = missing.filter { canAutoGrant(it.id) }
        if (autoGrantable.isEmpty()) {
            return AutoGrantAvailability(
                enabled = false,
                autoGrantableMissingCount = 0,
                disabledReasonEn = "Remaining missing permissions require manual approval in Settings.",
                disabledReasonDe = "Verbleibende fehlende Berechtigungen müssen manuell in den Einstellungen erteilt werden.",
            )
        }
        val hasBackend = priv.shizukuReady ||
            priv.shizukuStatus == ShizukuDetectionStatus.NEEDS_PERMISSION ||
            priv.rootSuPath != null ||
            loopbackAdbAvailable
        if (!hasBackend) {
            return AutoGrantAvailability(
                enabled = false,
                autoGrantableMissingCount = autoGrantable.size,
                disabledReasonEn = "Auto-Grant unavailable: no Shizuku, Loopback ADB, or Root detected. Grant manually below.",
                disabledReasonDe = "Auto-Fix nicht verfügbar: kein Shizuku, Loopback-ADB oder Root erkannt. Bitte unten manuell erteilen.",
            )
        }
        return AutoGrantAvailability(
            enabled = true,
            autoGrantableMissingCount = autoGrantable.size,
        )
    }

    /**
     * Builds shell commands strictly for [missingIds].
     * - Never touches `ROLE_HOME` / `set-home-activity` unless `DEFAULT_HOME` is explicitly missing.
     * - Never sets `MANAGE_EXTERNAL_STORAGE` in bulk modal auto-grant (Android kills the process).
     * - Appends the accessibility component instead of clobbering existing enabled services.
     */
    fun buildTargetedAutoGrantCommands(
        missingIds: Set<AutomationPermissionId>,
        packageName: String,
        accessibilityServiceComponent: String = "",
        notificationListenerComponent: String = "",
        apiLevel: Int = Build.VERSION.SDK_INT,
        homeRoleCommands: List<String> = emptyList(),
    ): List<String> = buildList {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || missingIds.isEmpty()) return@buildList
        if (AutomationPermissionId.DEFAULT_HOME in missingIds && homeRoleCommands.isNotEmpty()) {
            addAll(homeRoleCommands)
        }
        if (AutomationPermissionId.UNRESTRICTED_BATTERY in missingIds) add("cmd deviceidle whitelist +$pkg")
        if (AutomationPermissionId.OVERLAY in missingIds) add("appops set $pkg SYSTEM_ALERT_WINDOW allow")
        if (AutomationPermissionId.USAGE_STATS in missingIds) add("appops set $pkg GET_USAGE_STATS allow")
        if (AutomationPermissionId.NOTIFICATION_LISTENER in missingIds && notificationListenerComponent.isNotBlank()) {
            add("cmd notification allow_listener $notificationListenerComponent")
        }
        if (AutomationPermissionId.ACCESSIBILITY in missingIds && accessibilityServiceComponent.isNotBlank()) {
            add(buildAppendAccessibilityCommand(accessibilityServiceComponent))
            add("settings put secure accessibility_enabled 1")
        }
        if (AutomationPermissionId.DND_POLICY in missingIds) add("cmd notification allow_dnd $pkg")
        if (AutomationPermissionId.INSTALL_UNKNOWN_APPS in missingIds) add("appops set $pkg REQUEST_INSTALL_PACKAGES allow")
        if (AutomationPermissionId.WRITE_SETTINGS in missingIds) add("appops set $pkg WRITE_SETTINGS allow")
        if (AutomationPermissionId.EXACT_ALARMS in missingIds) add("appops set $pkg SCHEDULE_EXACT_ALARM allow")
        if (AutomationPermissionId.PROMOTED_LIVE_UPDATES in missingIds && apiLevel >= 36) {
            add("appops set $pkg POST_PROMOTED_NOTIFICATIONS allow")
        }
        if (AutomationPermissionId.DEFAULT_ASSISTANT in missingIds && apiLevel >= Build.VERSION_CODES.Q) {
            add("cmd role add-role-holder android.app.role.ASSISTANT $pkg")
        }
        if (AutomationPermissionId.WRITE_SECURE_SETTINGS in missingIds) {
            add("pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")
        }
        if (AutomationPermissionId.POST_NOTIFICATIONS in missingIds && apiLevel >= Build.VERSION_CODES.TIRAMISU) {
            add("pm grant $pkg android.permission.POST_NOTIFICATIONS")
        }
        if (AutomationPermissionId.LOCAL_NETWORK in missingIds && apiLevel >= 36) {
            add("pm grant $pkg ${PermissionsHealthInspector.PERMISSION_ACCESS_LOCAL_NETWORK}")
        }
        if (AutomationPermissionId.LOCATION_WIFI_SSID in missingIds) {
            add("pm grant $pkg android.permission.ACCESS_FINE_LOCATION")
            add("pm grant $pkg android.permission.ACCESS_COARSE_LOCATION")
        }
        if (AutomationPermissionId.BACKGROUND_LOCATION in missingIds && apiLevel >= Build.VERSION_CODES.Q) {
            add("pm grant $pkg android.permission.ACCESS_BACKGROUND_LOCATION")
        }
        if (AutomationPermissionId.ACTIVITY_RECOGNITION in missingIds && apiLevel >= Build.VERSION_CODES.Q) {
            add("pm grant $pkg android.permission.ACTIVITY_RECOGNITION")
        }
        if (AutomationPermissionId.BLUETOOTH_CONNECT in missingIds && apiLevel >= Build.VERSION_CODES.S) {
            add("pm grant $pkg android.permission.BLUETOOTH_CONNECT")
        }
        if (AutomationPermissionId.BLUETOOTH_SCAN in missingIds && apiLevel >= Build.VERSION_CODES.S) {
            add("pm grant $pkg android.permission.BLUETOOTH_SCAN")
        }
        if (AutomationPermissionId.CAMERA_TORCH in missingIds) add("pm grant $pkg android.permission.CAMERA")
        if (AutomationPermissionId.CALENDAR in missingIds) add("pm grant $pkg android.permission.READ_CALENDAR")
        if (AutomationPermissionId.CONTACTS in missingIds) add("pm grant $pkg android.permission.READ_CONTACTS")
        if (AutomationPermissionId.TELEPHONY_CALL_SMS in missingIds) {
            add("pm grant $pkg android.permission.READ_PHONE_STATE")
            add("pm grant $pkg android.permission.ANSWER_PHONE_CALLS")
            add("pm grant $pkg android.permission.READ_CALL_LOG")
        }
        if (AutomationPermissionId.SMS_RECEIVE_SEND in missingIds) {
            add("pm grant $pkg android.permission.RECEIVE_SMS")
            add("pm grant $pkg android.permission.SEND_SMS")
            add("pm grant $pkg android.permission.READ_SMS")
        }
    }

    internal fun buildAppendAccessibilityCommand(component: String): String {
        val safe = component.trim()
        return "sh -c 'cur=$(settings get secure enabled_accessibility_services); " +
            "case \":\$cur:\" in *\":$safe:\"*) exit 0;; esac; " +
            "if [ -z \"\$cur\" ] || [ \"\$cur\" = \"null\" ]; then " +
            "settings put secure enabled_accessibility_services \"$safe\"; " +
            "else settings put secure enabled_accessibility_services \"\$cur:$safe\"; fi'"
    }

    private fun canResolveIntent(pm: PackageManager, intent: Intent): Boolean =
        runCatching { intent.resolveActivity(pm) != null }.getOrDefault(false)
}
