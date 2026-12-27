// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class FirewallRuleSpec(val name: String, val protocol: String, val port: Int)

data class WindowsPermissionCheck(
    val id: String,
    val label: String,
    val granted: Boolean,
    val detail: String,
    val actionHint: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("label", label)
        .put("granted", granted)
        .put("platform", "windows")
        .put("detail", detail)
        .put("action_hint", actionHint)
}

data class WindowsPermissionsSnapshot(
    val platform: String,
    val checks: List<WindowsPermissionCheck>,
) {
    val readyCount: Int get() = checks.count { it.granted }
    val totalCount: Int get() = checks.size

    fun toJson(): JSONObject = JSONObject()
        .put("ts", System.currentTimeMillis() / 1000L)
        .put("platform", platform)
        .put("checks", JSONArray().apply { checks.forEach { put(it.toJson()) } })
        .put("summary", JSONObject().put("ready", readyCount).put("total", totalCount))
}

/**
 * Reusable Windows desktop permissions inspector & configurator (HKCU Run autostart,
 * Windows Defender Firewall rules, Focus Assist state). Parameterized per app.
 */
class WindowsPermissionsInspector(
    private val appName: String,
    private val exeName: String,
    private val firewallRules: List<FirewallRuleSpec> = emptyList(),
    private val firewallCacheTtlMs: Long = DEFAULT_FIREWALL_CACHE_TTL_MS,
) {
    @Volatile private var cachedFirewallState: CachedFirewallState? = null

    private data class CachedFirewallState(val timestampMs: Long, val installed: Boolean)

    /** Invalidates the cached firewall rule probe result (e.g. after requesting elevation). */
    fun invalidateFirewallCache() {
        cachedFirewallState = null
    }

    /** Async/IO-offloaded wrapper around [inspect] suitable for Compose UI & ViewModel coroutines. */
    suspend fun inspectAsync(
        respectFocusAssist: Boolean = true,
        trayAvailable: Boolean = WindowsFfm.isWindowsOs(),
        extraChecks: List<WindowsPermissionCheck> = emptyList(),
        forceRefreshFirewall: Boolean = false,
    ): WindowsPermissionsSnapshot = withContext(Dispatchers.IO) {
        if (forceRefreshFirewall) invalidateFirewallCache()
        inspect(
            respectFocusAssist = respectFocusAssist,
            trayAvailable = trayAvailable,
            extraChecks = extraChecks,
        )
    }

    fun inspect(
        respectFocusAssist: Boolean = true,
        trayAvailable: Boolean = WindowsFfm.isWindowsOs(),
        extraChecks: List<WindowsPermissionCheck> = emptyList(),
    ): WindowsPermissionsSnapshot {
        val win = WindowsFfm.isWindowsOs()
        val autostart = if (win) isAutostartEnabled() else false
        val autostartDetail = if (win) autostartStatusDetail(autostart) else "Not registered (optional)"
        val firewallOk = if (win && firewallRules.isNotEmpty()) areFirewallRulesInstalled() else firewallRules.isEmpty()
        val focusBusy = if (win) WindowsToastBridge.queryFocusAssistBusy() else false

        val checks = buildList {
            add(WindowsPermissionCheck("win_native_host", "Win32 Native Host", win, if (win) "Windows host ready" else "Non-Windows host"))
            if (firewallRules.isNotEmpty()) {
                val summary = firewallRules.joinToString(", ") { "${it.protocol} ${it.port}" }
                add(
                    WindowsPermissionCheck(
                        "win_firewall_rules",
                        "Windows Defender Firewall Rules",
                        firewallOk,
                        if (firewallOk) "Allowed: $summary" else "Missing rules for $summary",
                        actionHint = if (firewallOk) "" else "firewall",
                    ),
                )
            }
            add(
                WindowsPermissionCheck(
                    "win_autostart",
                    "Start with Windows (System Service / Elevated)",
                    autostart,
                    autostartDetail,
                    actionHint = "autostart",
                ),
            )
            add(
                WindowsPermissionCheck(
                    "win_system_tray",
                    "System Tray Resident Host",
                    trayAvailable,
                    if (trayAvailable) "Background tray available" else "Tray unavailable in headless session",
                ),
            )
            add(
                WindowsPermissionCheck(
                    "win_focus_assist",
                    "Focus Assist / Gaming DND",
                    !focusBusy || !respectFocusAssist,
                    if (focusBusy && respectFocusAssist) "Busy / Fullscreen — toasts muted" else "Notifications allowed",
                ),
            )
            addAll(extraChecks)
        }
        return WindowsPermissionsSnapshot(
            platform = System.getProperty("os.name").orEmpty().ifBlank { "unknown" },
            checks = checks,
        )
    }

    fun isAutostartEnabled(): Boolean {
        if (!WindowsFfm.isWindowsOs()) return false
        if (hasSystemService() || hasLogonTask()) return true
        return hasLegacyRunEntry()
    }

    private fun autostartStatusDetail(enabled: Boolean): String {
        if (!enabled) return "Not registered (optional)"
        val parts = buildList {
            if (hasSystemService()) add("${appName}Service (pre-login)")
            if (hasLogonTask()) add("${appName}Autostart task (elevated)")
            if (isEmpty() && hasLegacyRunEntry()) add("HKCU Run (--minimized)")
        }
        return "Registered: ${parts.joinToString(" + ")}"
    }

    private fun hasSystemService(): Boolean = queryCommandSuccess("sc.exe", "query", "${appName}Service")

    private fun hasLogonTask(): Boolean = queryCommandSuccess("schtasks.exe", "/Query", "/TN", "${appName}Autostart")

    private fun hasLegacyRunEntry(): Boolean = runCatching {
        !WindowsRegistry.string(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, appName).isNullOrBlank()
    }.getOrDefault(false)

    private fun queryCommandSuccess(vararg command: String): Boolean = runCatching {
        val proc = ProcessBuilder(*command).redirectErrorStream(true).start()
        val ok = proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0
        if (!ok) proc.destroyForcibly()
        ok
    }.getOrDefault(false)

    fun setAutostart(enabled: Boolean, exePath: String? = null): Boolean {
        if (!WindowsFfm.isWindowsOs()) return false
        return runCatching {
            if (!enabled) {
                WindowsRegistry.delete(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, appName)
            } else {
                val resolved = exePath?.takeIf { it.isNotBlank() }
                    ?: ProcessHandle.current().info().command().orElse(exeName)
                WindowsRegistry.setString(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, appName, "\"$resolved\" --minimized")
            }
        }.getOrDefault(false)
    }

    /** Async/IO-offloaded cached firewall rule inspection so UI threads never block on `netsh`. */
    suspend fun areFirewallRulesInstalledAsync(forceRefresh: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            areFirewallRulesInstalled(forceRefresh = forceRefresh)
        }

    fun areFirewallRulesInstalled(): Boolean = areFirewallRulesInstalled(forceRefresh = false)

    fun areFirewallRulesInstalled(forceRefresh: Boolean): Boolean {
        if (!WindowsFfm.isWindowsOs()) return false
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val cached = cachedFirewallState
            if (cached != null && (now - cached.timestampMs) in 0L..firewallCacheTtlMs) {
                return cached.installed
            }
        }
        val installed = queryFirewallRulesViaNetsh()
        cachedFirewallState = CachedFirewallState(now, installed)
        return installed
    }

    private fun queryFirewallRulesViaNetsh(): Boolean = firewallRules.all { rule ->
        runCatching {
            val proc = ProcessBuilder("netsh", "advfirewall", "firewall", "show", "rule", "name=${rule.name}")
                .redirectErrorStream(true).start()
            val ok = proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0
            if (!ok) proc.destroyForcibly()
            ok
        }.getOrDefault(false)
    }

    fun buildFirewallScript(): String = firewallRules.joinToString("; ") { rule ->
        "netsh advfirewall firewall delete rule name=\"${rule.name}\" | Out-Null; " +
            "netsh advfirewall firewall add rule name=\"${rule.name}\" dir=in action=allow protocol=${rule.protocol} localport=${rule.port} profile=private,domain"
    }

    fun requestElevatedFirewallRules(): Boolean {
        if (!WindowsFfm.isWindowsOs() || firewallRules.isEmpty()) return false
        invalidateFirewallCache()
        val inner = buildFirewallScript().replace("'", "''")
        val launch = "Start-Process powershell.exe -Verb RunAs -ArgumentList '-NoProfile','-Command','$inner'"
        return runCatching {
            ProcessBuilder("powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-Command", launch).start()
            true
        }.getOrDefault(false)
    }

    companion object {
        const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
        const val DEFAULT_FIREWALL_CACHE_TTL_MS = 30_000L
    }
}
