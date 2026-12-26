// SPDX-License-Identifier: MIT
package de.faserf.tvremote.tweaks

import de.faserf.tvremote.transport.TvTransport

/**
 * Single universal TCL TV audit/optimization entry.
 */
data class TclAuditItem(
    val id: String,
    val title: String,
    val category: String,
    val currentValue: String,
    val recommendedValue: String,
    val isOptimal: Boolean,
    val impact: String,
    val canAutoApply: Boolean = true,
)

/**
 * Pure-JVM universal TCL TV settings audit & one-click optimizer for remote ADB/Companion transports.
 */
class TclTvOptimizer {
    suspend fun runAudit(transport: TvTransport): Result<List<TclAuditItem>> = runCatching {
        val raw = transport.shell(AUDIT_COMMAND).getOrThrow().stdout
        parseAuditOutput(raw)
    }

    suspend fun applyOptimization(transport: TvTransport, itemId: String): Result<String> {
        val cmd = optimizationCommand(itemId)
            ?: return Result.failure(IllegalArgumentException("Optimization '$itemId' cannot be auto-applied"))
        return transport.shell(cmd).map { it.stdout.trim() }
    }

    suspend fun applyAllRecommended(transport: TvTransport): Result<Map<String, Boolean>> = runCatching {
        val items = runAudit(transport).getOrThrow()
        val results = linkedMapOf<String, Boolean>()
        for (item in items) {
            if (!item.isOptimal && item.canAutoApply) {
                results[item.id] = applyOptimization(transport, item.id).isSuccess
            }
        }
        results
    }

    companion object {
        const val DEFAULT_DNS_HOST = "dns.adguard-dns.com"

        internal const val AUDIT_COMMAND =
            "printf 'ANIM=%s\\n' \"$(settings get global animator_duration_scale)\"; " +
                "printf 'LOC=%s\\n' \"$(settings get secure location_mode)\"; " +
                "printf 'DNS=%s\\n' \"$(settings get global private_dns_mode)\"; " +
                "printf 'A11Y=%s\\n' \"$(settings get secure enabled_accessibility_services)\"; " +
                "printf 'DREAM_CUR=%s\\n' \"$(settings get secure screensaver_components)\"; " +
                "printf 'DREAM_DEF=%s\\n' \"$(settings get secure screensaver_default_component)\"; " +
                "printf 'APPSTATS=%s\\n' \"$(getprop persist.tcl.feature.appStartStats.enable)\"; " +
                "printf 'BOOTREC=%s\\n' \"$(getprop persist.tcl.feature.bootRecord.enable)\"; " +
                "printf 'SLEEP=%s\\n' \"$(settings get secure sleep_timeout)\"; " +
                "printf 'EARC=%s\\n' \"$(settings get global earc_control_enabled)\"; " +
                "printf 'CEC=%s\\n' \"$(settings get global hdmi_control_enabled)\"; " +
                "printf 'OUT=%s\\n' \"$(settings get global tcl_device_out_type)\""

        fun optimizationCommand(itemId: String): String? = when (itemId.trim().lowercase()) {
            "animation_scale" ->
                "settings put global window_animation_scale 0.5 && " +
                    "settings put global transition_animation_scale 0.5 && " +
                    "settings put global animator_duration_scale 0.5"
            "location_mode" -> "settings put secure location_mode 0"
            "private_dns" ->
                "settings put global private_dns_mode hostname && " +
                    "settings put global private_dns_specifier $DEFAULT_DNS_HOST"
            "sleep_timeout" -> "settings put secure sleep_timeout 7200000"
            "hdmi_cec_earc" ->
                "settings put global hdmi_control_enabled 1 && settings put global earc_control_enabled 1"
            else -> null
        }

        fun parseAuditOutput(raw: String): List<TclAuditItem> {
            val m = raw.lineSequence()
                .map { it.trim() }
                .filter { it.contains('=') }
                .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

            val anim = m["ANIM"].orEmpty().ifBlank { "1.0" }
            val animF = anim.toFloatOrNull() ?: 1.0f
            val loc = m["LOC"].orEmpty().ifBlank { "3" }
            val dns = m["DNS"].orEmpty().ifBlank { "off" }
            val a11y = m["A11Y"].orEmpty()
            val dreamCur = m["DREAM_CUR"].orEmpty()
            val dreamDef = m["DREAM_DEF"].orEmpty()
            val appStats = m["APPSTATS"].orEmpty()
            val bootRec = m["BOOTREC"].orEmpty()
            val sleepMs = m["SLEEP"]?.toLongOrNull() ?: 14_400_000L
            val earc = m["EARC"].orEmpty().ifBlank { "0" }
            val cec = m["CEC"].orEmpty().ifBlank { "0" }
            val outVal = m["OUT"]?.toIntOrNull()
            val outLabel = TclAudioOutput.fromVendorValue(outVal)?.label ?: "Unknown ($outVal)"

            return listOf(
                TclAuditItem(
                    id = "animation_scale",
                    title = "Animation Scale",
                    category = "Performance",
                    currentValue = "${anim}x",
                    recommendedValue = "0.5x",
                    isOptimal = animF <= 0.5f,
                    impact = "Snappier TV UI & transitions",
                    canAutoApply = true,
                ),
                TclAuditItem(
                    id = "location_mode",
                    title = "Background Location",
                    category = "Privacy",
                    currentValue = if (loc == "0") "Off" else "On ($loc)",
                    recommendedValue = "Off",
                    isOptimal = loc == "0",
                    impact = "Stops unnecessary TV location polling",
                    canAutoApply = true,
                ),
                TclAuditItem(
                    id = "private_dns",
                    title = "Private DNS (Ad-Block)",
                    category = "Privacy",
                    currentValue = dns,
                    recommendedValue = "hostname ($DEFAULT_DNS_HOST)",
                    isOptimal = dns.equals("hostname", ignoreCase = true),
                    impact = "Blocks trackers/ads system-wide",
                    canAutoApply = true,
                ),
                TclAuditItem(
                    id = "accessibility_service",
                    title = "Launcher Accessibility",
                    category = "Integration",
                    currentValue = if (a11y.isBlank() || a11y == "null") "Disabled" else "Enabled",
                    recommendedValue = "Enabled",
                    isOptimal = a11y.isNotBlank() && a11y != "null",
                    impact = "Enables zero-ADB remote keys & TCL Quick Menu fallback",
                    canAutoApply = false,
                ),
                TclAuditItem(
                    id = "screensaver_default",
                    title = "Default Screensaver",
                    category = "Consistency",
                    currentValue = dreamDef.ifBlank { "unset" },
                    recommendedValue = dreamCur.ifBlank { "active launcher dream" },
                    isOptimal = dreamCur.isNotBlank() && dreamCur == dreamDef,
                    impact = "Avoids stale legacy dream fallback",
                    canAutoApply = false,
                ),
                TclAuditItem(
                    id = "tcl_telemetry_app_stats",
                    title = "TCL App Start Telemetry",
                    category = "Privacy",
                    currentValue = appStats.ifBlank { "unknown" },
                    recommendedValue = "false",
                    isOptimal = appStats.equals("false", ignoreCase = true),
                    impact = "SELinux-locked on non-root firmware; disable in TCL privacy menu",
                    canAutoApply = false,
                ),
                TclAuditItem(
                    id = "tcl_telemetry_boot_record",
                    title = "TCL Boot Record Telemetry",
                    category = "Privacy",
                    currentValue = bootRec.ifBlank { "unknown" },
                    recommendedValue = "false",
                    isOptimal = bootRec.equals("false", ignoreCase = true),
                    impact = "SELinux-locked on non-root firmware; disable in TCL privacy menu",
                    canAutoApply = false,
                ),
                TclAuditItem(
                    id = "sleep_timeout",
                    title = "Idle Sleep Timeout",
                    category = "Energy",
                    currentValue = "${sleepMs / 60_000L} min",
                    recommendedValue = "120 min",
                    isOptimal = sleepMs in 1..7_200_000L,
                    impact = "Saves standby energy when idle (Audio Only handles music)",
                    canAutoApply = true,
                ),
                TclAuditItem(
                    id = "hdmi_cec_earc",
                    title = "HDMI-CEC & eARC",
                    category = "Audio",
                    currentValue = "CEC=$cec · eARC=$earc",
                    recommendedValue = "CEC=1 · eARC=1",
                    isOptimal = cec == "1" && earc == "1",
                    impact = "Enables full ARC/eARC receiver audio & power sync",
                    canAutoApply = true,
                ),
                TclAuditItem(
                    id = "tcl_audio_output",
                    title = "Active Audio Output",
                    category = "Audio",
                    currentValue = outLabel,
                    recommendedValue = "Speaker or HDMI ARC / eARC",
                    isOptimal = outVal == TclAudioOutput.SPEAKER.vendorValue || outVal == TclAudioOutput.HDMI_ARC.vendorValue,
                    impact = "Avoids mirroring to unused headphone jack",
                    canAutoApply = false,
                ),
            )
        }
    }
}
