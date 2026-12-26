// SPDX-License-Identifier: MIT
package de.faserf.tvremote.tweaks

import de.faserf.tvremote.monitor.TvHardwareFacts
import de.faserf.tvremote.transport.ShellResult
import de.faserf.tvremote.transport.TvTransport
import java.io.File

enum class PrivateDnsPreset(val label: String, val mode: String, val host: String = "") {
    OFF("Off", "off"),
    AUTOMATIC("Automatic", "opportunistic"),
    ADGUARD("AdGuard DNS", "hostname", "dns.adguard-dns.com"),
    CLOUDFLARE("Cloudflare Family", "hostname", "family.cloudflare-dns.com"),
    QUAD9("Quad9", "hostname", "dns.quad9.net"),
}

/**
 * TV system tweaks, screenshot PNG capture, guarded interactive shell, and GitHub issue report builder.
 */
class TvTweaksAndShell {
    suspend fun applyPrivateDns(transport: TvTransport, preset: PrivateDnsPreset, customHost: String = ""): Result<Unit> {
        val cmd = if (customHost.isNotBlank()) {
            "settings put global private_dns_mode hostname && settings put global private_dns_specifier ${customHost.trim()}"
        } else {
            buildString {
                append("settings put global private_dns_mode ${preset.mode}")
                if (preset.host.isNotBlank()) {
                    append(" && settings put global private_dns_specifier ${preset.host}")
                }
            }
        }
        return transport.shell(cmd).map { Unit }
    }

    suspend fun setAnimationScale(transport: TvTransport, scale: Float): Result<Unit> {
        val safe = scale.coerceIn(0f, 1.5f)
        val cmd = "settings put global window_animation_scale $safe && " +
            "settings put global transition_animation_scale $safe && " +
            "settings put global animator_duration_scale $safe"
        return transport.shell(cmd).map { Unit }
    }

    suspend fun trimCaches(transport: TvTransport): Result<ShellResult> =
        transport.shell("pm trim-caches 999999999999")

    suspend fun screenOffKeepAudio(
        transport: TvTransport,
        tclController: TclTvController = TclTvController(),
    ): Result<Unit> {
        val isTcl = tclController.detectTclTv(transport)
        if (isTcl) {
            return tclController.setAudioOnly(transport, enabled = true).map { Unit }
        }
        return transport.shell("cmd display set-brightness 0 && settings put system screen_brightness 0").map { Unit }
    }

    suspend fun restartTv(transport: TvTransport, confirmedByUser: Boolean): Result<Unit> {
        if (!confirmedByUser) return Result.failure(IllegalStateException("Confirmation required to restart TV."))
        return transport.shell("reboot").map { Unit }
    }

    suspend fun captureAndSaveScreenshot(transport: TvTransport, outputFile: File): Result<File> =
        transport.captureScreenshotPng().mapCatching { bytes ->
            outputFile.parentFile?.mkdirs()
            outputFile.writeBytes(bytes)
            outputFile
        }

    fun isMutatingCommand(command: String): Boolean {
        val norm = command.trim().lowercase()
        return MUTATING_TOKENS.any { token -> norm.contains(token) }
    }

    suspend fun runInteractiveShell(
        transport: TvTransport,
        command: String,
        mutationConfirmed: Boolean = false,
    ): Result<ShellResult> {
        val cleaned = command.trim()
        if (cleaned.isEmpty()) return Result.success(ShellResult(""))
        if (isMutatingCommand(cleaned) && !mutationConfirmed) {
            return Result.failure(IllegalStateException("Mutating shell command requires confirmation: $cleaned"))
        }
        return transport.shell(cleaned)
    }

    fun buildGitHubIssueReport(
        facts: TvHardwareFacts,
        appVersion: String,
        summary: String,
        recentLogSnippet: String = "",
    ): String = buildString {
        appendLine("## Device Information")
        appendLine("- Manufacturer: `${facts.manufacturer.ifBlank { "unknown" }}`")
        appendLine("- Model: `${facts.model.ifBlank { "unknown" }}` (`${facts.deviceCode.ifBlank { "unknown" }}`)")
        appendLine("- Android: `${facts.androidVersion.ifBlank { "unknown" }}` (SDK `${facts.sdkInt}`)")
        appendLine("- ABI: `${facts.abi.ifBlank { "unknown" }}`")
        appendLine("- App Version: `$appVersion`")
        appendLine()
        appendLine("## Summary")
        appendLine(summary.trim().ifBlank { "_Describe what happened._" })
        if (recentLogSnippet.isNotBlank()) {
            appendLine()
            appendLine("## Redacted Logs")
            appendLine("```text")
            appendLine(recentLogSnippet.take(2_500))
            appendLine("```")
        }
    }

    companion object {
        private val MUTATING_TOKENS = listOf(
            "rm ", "rm -", "pm uninstall", "pm disable", "pm clear", "reboot",
            "dd ", "mkfs", "chmod ", "chown ", "settings put", "setprop ", " > ",
        )
    }
}
