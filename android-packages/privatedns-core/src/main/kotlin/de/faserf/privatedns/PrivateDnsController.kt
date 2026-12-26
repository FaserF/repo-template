// SPDX-License-Identifier: MIT
package de.faserf.privatedns

import android.content.Context

/**
 * First-grade controller providing full `karasevm/PrivateDNSAndroid` parity:
 * - Read/write `private_dns_mode` and `private_dns_specifier` via tiered elevation
 * - Deterministic cycle order (`Off` -> `Auto` -> enabled custom DoT providers)
 * - SSID / Mobile Data / Tailscale VPN auto-switch rule evaluation
 * - ADB grant helper command generation
 */
class PrivateDnsController(
    private val backend: PrivateDnsBackend,
    val store: PrivateDnsStore,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private var lastAutoApplied: Pair<PrivateDnsMode, String>? = null
    private var lastSeenBoundary: String? = null
    private var manualOverrideBoundary: String? = null
    private var manualOverrideUntilMs: Long = 0L

    fun adbGrantCommand(): String =
        "adb shell pm grant ${backend.packageName} android.permission.WRITE_SECURE_SETTINGS"

    fun currentState(): PrivateDnsState = PrivateDnsState(
        mode = backend.readMode(),
        hostname = backend.readHostname(),
        elevationTier = backend.detectElevationTier(),
    )

    fun setMode(mode: PrivateDnsMode, hostname: String = ""): PrivateDnsApplyResult =
        setModeInternal(mode, hostname, isAutoRule = false)

    fun clearManualOverride() {
        manualOverrideBoundary = null
        manualOverrideUntilMs = 0L
        lastAutoApplied = null
    }

    private fun setModeInternal(mode: PrivateDnsMode, hostname: String, isAutoRule: Boolean): PrivateDnsApplyResult {
        val cleanHost = hostname.trim().lowercase()
        if (mode == PrivateDnsMode.HOSTNAME && !DnsProviderProfile.isValidHostname(cleanHost)) {
            return PrivateDnsApplyResult.Failure("Invalid DNS-over-TLS hostname: $hostname")
        }
        val tier = backend.detectElevationTier()
        if (tier == PrivateDnsElevationTier.UNPRIVILEGED) {
            return PrivateDnsApplyResult.ElevationRequired(
                adbGrantCommand = adbGrantCommand(),
                reason = "Grant WRITE_SECURE_SETTINGS via ADB, Shizuku, or Root to change Private DNS.",
            )
        }
        if (mode == PrivateDnsMode.HOSTNAME) {
            val hostRes = backend.writeGlobalSetting(AndroidPrivateDnsBackend.KEY_SPECIFIER, cleanHost)
            if (hostRes.isFailure) {
                return PrivateDnsApplyResult.Failure(hostRes.exceptionOrNull()?.message ?: "Failed setting hostname")
            }
        }
        val modeRes = backend.writeGlobalSetting(AndroidPrivateDnsBackend.KEY_MODE, mode.settingValue)
        if (modeRes.isFailure) {
            return PrivateDnsApplyResult.Failure(modeRes.exceptionOrNull()?.message ?: "Failed setting DNS mode")
        }
        val appliedHost = if (mode == PrivateDnsMode.HOSTNAME) cleanHost else backend.readHostname()
        if (!isAutoRule) {
            manualOverrideBoundary = lastSeenBoundary ?: ""
            manualOverrideUntilMs = clockMs() + MANUAL_OVERRIDE_COOLDOWN_MS
            lastAutoApplied = null
        }
        return PrivateDnsApplyResult.Success(
            PrivateDnsState(
                mode = mode,
                hostname = appliedHost,
                elevationTier = tier,
            ),
        )
    }

    /** Returns ordered cycle targets: optional Off, optional Auto, and providers marked `includeInCycle`. */
    fun cycleTargets(): List<Pair<PrivateDnsMode, String>> = buildList {
        if (store.isIncludeOffInCycle()) add(PrivateDnsMode.OFF to "")
        if (store.isIncludeAutoInCycle()) add(PrivateDnsMode.OPPORTUNISTIC to "")
        store.loadProviders()
            .filter { it.includeInCycle && DnsProviderProfile.isValidHostname(it.hostname) }
            .forEach { add(PrivateDnsMode.HOSTNAME to it.hostname.lowercase()) }
    }

    fun cycleNext(): PrivateDnsApplyResult {
        val targets = cycleTargets()
        if (targets.isEmpty()) return PrivateDnsApplyResult.Failure("No Private DNS cycle targets configured")
        val current = currentState()
        val curIdx = targets.indexOfFirst { (mode, host) ->
            mode == current.mode && (mode != PrivateDnsMode.HOSTNAME || host.equals(current.hostname, ignoreCase = true))
        }
        val next = targets[(curIdx + 1).mod(targets.size)]
        return setMode(next.first, next.second)
    }

    /**
     * Evaluates enabled [DnsAutoRule]s in priority order and returns the first matching rule.
     */
    fun findMatchingRule(
        wifiSsid: String = "",
        isMobileData: Boolean = false,
        isTailscaleConnected: Boolean = false,
    ): DnsAutoRule? = store.loadRules().firstOrNull { rule ->
        if (!rule.enabled) return@firstOrNull false
        when (rule.condition) {
            DnsRuleCondition.WIFI_SSID -> matchesSsid(wifiSsid, rule.ssidPattern)
            DnsRuleCondition.MOBILE_DATA -> isMobileData
            DnsRuleCondition.TAILSCALE_CONNECTED -> isTailscaleConnected
            DnsRuleCondition.TAILSCALE_DISCONNECTED -> !isTailscaleConnected
        }
    }

    fun applyAutoRules(
        wifiSsid: String = "",
        isMobileData: Boolean = false,
        isTailscaleConnected: Boolean = false,
    ): PrivateDnsApplyResult? {
        val boundary = "$wifiSsid|$isMobileData|$isTailscaleConnected"
        val nowMs = clockMs()
        val current = currentState()
        val curPair = current.mode to (if (current.mode == PrivateDnsMode.HOSTNAME) current.hostname.lowercase() else "")

        // Detect external OS/QS toggle on the same network boundary -> hold manual override.
        if (lastAutoApplied != null && lastSeenBoundary == boundary && curPair != lastAutoApplied) {
            manualOverrideBoundary = boundary
            manualOverrideUntilMs = nowMs + MANUAL_OVERRIDE_COOLDOWN_MS
            lastAutoApplied = null
            return null
        }

        if (manualOverrideBoundary != null) {
            if (manualOverrideBoundary == boundary && nowMs < manualOverrideUntilMs) {
                return null
            }
            manualOverrideBoundary = null
            manualOverrideUntilMs = 0L
        }

        lastSeenBoundary = boundary
        val matched = findMatchingRule(wifiSsid, isMobileData, isTailscaleConnected) ?: return null
        val targetHost = if (matched.targetMode == PrivateDnsMode.HOSTNAME) matched.targetHostname.lowercase() else ""
        if (current.mode == matched.targetMode &&
            (matched.targetMode != PrivateDnsMode.HOSTNAME || current.hostname.equals(targetHost, ignoreCase = true))
        ) {
            lastAutoApplied = matched.targetMode to targetHost
            return PrivateDnsApplyResult.Success(current)
        }
        val res = setModeInternal(matched.targetMode, matched.targetHostname, isAutoRule = true)
        if (res is PrivateDnsApplyResult.Success) {
            lastAutoApplied = matched.targetMode to targetHost
        }
        return res
    }

    companion object {
        const val MANUAL_OVERRIDE_COOLDOWN_MS: Long = 4L * 3_600_000L

        fun create(context: Context): PrivateDnsController =
            PrivateDnsController(
                backend = AndroidPrivateDnsBackend(context),
                store = PrivateDnsStore(AndroidPrivateDnsPrefs.create(context)),
            )

        fun matchesSsid(actualSsid: String, patternSpec: String): Boolean {
            val cleanActual = actualSsid.trim().removeSurrounding("\"")
            if (cleanActual.isEmpty() || patternSpec.isBlank()) return false
            return patternSpec.split(",").map { it.trim() }.filter { it.isNotEmpty() }.any { pat ->
                val regex = pat.replace(".", "\\.").replace("*", ".*")
                Regex("^$regex$", RegexOption.IGNORE_CASE).matches(cleanActual)
            }
        }
    }
}
