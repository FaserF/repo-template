// SPDX-License-Identifier: MIT
package de.faserf.tvremote.tweaks

import de.faserf.tvremote.transport.TvTransport

/**
 * Verified TCL `Settings.Global["tcl_device_out_type"]` bitmask entries.
 */
enum class TclAudioOutput(
    val id: String,
    val label: String,
    val vendorValue: Int,
) {
    AUTO("auto", "Auto", 1),
    SPEAKER("speaker", "TV Speaker", 2),
    BLUETOOTH("bluetooth", "Bluetooth", 4),
    SPEAKER_AND_BLUETOOTH("speaker_and_bluetooth", "Speaker + Bluetooth", 6),
    HEADPHONE("headphone", "Headphones", 8),
    SPEAKER_AND_HEADPHONE("speaker_and_headphone", "Speaker + Headphones", 10),
    HDMI_ARC("hdmi_arc", "HDMI ARC / eARC", 16),
    SPDIF("spdif", "Optical / SPDIF", 32),
    ;

    companion object {
        fun fromVendorValue(value: Int?): TclAudioOutput? =
            entries.firstOrNull { it.vendorValue == value }

        fun fromKey(raw: String?): TclAudioOutput? {
            val clean = raw?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_').orEmpty()
            if (clean.isEmpty()) return null
            val asInt = clean.toIntOrNull()
            if (asInt != null) return fromVendorValue(asInt)
            return entries.firstOrNull {
                it.id == clean ||
                    it.label.lowercase().replace(' ', '_') == clean ||
                    (clean == "arc" && it == HDMI_ARC) ||
                    (clean == "earc" && it == HDMI_ARC) ||
                    (clean == "optical" && it == SPDIF) ||
                    (clean == "wired" && it == HEADPHONE) ||
                    (clean == "speakers" && it == SPEAKER) ||
                    (clean == "bt" && it == BLUETOOTH)
            }
        }

        val allLabels: List<String> = entries.map { it.label }
        val allIds: List<String> = entries.map { it.id }
    }
}

enum class TclSettingsSection(
    val id: String,
    val intentAction: String,
    val componentPkg: String,
    val componentCls: String,
) {
    MAIN("main", "com.tcl.settings.action.QUICKSETTINGS", "com.tcl.settings", "com.tcl.settings.MainActivity"),
    QUICK("quick", "com.tcl.settings.action.QUICKSETTINGS", "com.tcl.settings", "com.tcl.settings.MainActivity"),
    PICTURE("picture", "android.settings.DISPLAY_SETTINGS", "com.tcl.settings", "com.tcl.settings.PictureActivity"),
    SOUND("sound", "com.tcl.settings.action.QUICKSETTINGS", "com.tcl.settings", "com.tcl.settings.MainActivity"),
    AUDIO_OUTPUT("audio_output", "com.tcl.settings.action.QUICKSETTINGS", "com.tcl.settings", "com.tcl.settings.MainActivity"),
    LIVE_TV("live_tv", "tcl.sys.intent.action.TV", "com.tcl.tv", "com.tcl.tv.TVActivity"),
    ;

    companion object {
        fun fromKey(raw: String?): TclSettingsSection {
            val clean = raw?.trim()?.lowercase()?.replace('-', '_').orEmpty()
            return entries.firstOrNull { it.id == clean } ?: MAIN
        }
    }
}

data class TclTvState(
    val supported: Boolean,
    val manufacturer: String = "",
    val model: String = "",
    val audioOnly: Boolean = false,
    val audioOnlyMode: String = MODE_NONE,
    val audioOutput: String? = null,
    val audioOutputValue: Int? = null,
    val supportedAudioOutputs: List<String> = TclAudioOutput.allIds,
    val panelOn: Boolean = true,
) {
    companion object {
        const val MODE_NONE = "none"
        const val MODE_TCL_HARDWARE = "tcl_hardware"
        const val MODE_TCL_QUICK_MENU = "tcl_quick_menu"
        const val MODE_BLACKOUT_OVERLAY = "blackout_overlay"
    }
}

data class TclAudioOnlyResult(
    val ok: Boolean,
    val audioOnly: Boolean,
    val mode: String,
    val message: String = "",
)

/**
 * Pure-JVM TCL TV control helper for remote ADB/Companion transports.
 *
 * Uses verified TCL `Settings.Global["tcl_device_out_type"]` bitmasks, native
 * `com.tcl.settings` / `com.tcl.tv` entrypoints, and safe brightness fallback
 * for Audio Only when hardware backlight APIs require system UID.
 */
class TclTvController {
    suspend fun detectTclTv(transport: TvTransport): Boolean {
        val out = transport.shell(DETECT_COMMAND).getOrNull()?.stdout.orEmpty()
        return isTclOutput(out)
    }

    suspend fun getState(transport: TvTransport): Result<TclTvState> = runCatching {
        val infoOut = transport.shell(STATE_COMMAND).getOrThrow().stdout
        parseStateOutput(infoOut)
    }

    suspend fun getAudioOutput(transport: TvTransport): Result<TclAudioOutput?> = runCatching {
        val raw = transport.shell("settings get global $GLOBAL_AUDIO_OUT_KEY").getOrThrow().stdout.trim()
        TclAudioOutput.fromVendorValue(raw.toIntOrNull())
    }

    suspend fun setAudioOutput(transport: TvTransport, outputKey: String): Result<TclAudioOutput> {
        val target = TclAudioOutput.fromKey(outputKey)
            ?: return Result.failure(IllegalArgumentException("Unsupported TCL audio output: '$outputKey'"))
        return transport.shell(buildSetAudioOutputCommand(target)).map { target }
    }

    suspend fun setAudioOnly(
        transport: TvTransport,
        enabled: Boolean,
        restoreBrightness: Float = DEFAULT_RESTORE_BRIGHTNESS,
    ): Result<TclAudioOnlyResult> = runCatching {
        val cmd = buildSetAudioOnlyCommand(enabled, restoreBrightness)
        transport.shell(cmd).getOrThrow()
        TclAudioOnlyResult(
            ok = true,
            audioOnly = enabled,
            mode = TclTvState.MODE_BLACKOUT_OVERLAY,
            message = if (enabled) "Display brightness set to 0 (audio preserved)" else "Display brightness restored",
        )
    }

    suspend fun toggleAudioOnly(
        transport: TvTransport,
        currentlyEnabled: Boolean,
        restoreBrightness: Float = DEFAULT_RESTORE_BRIGHTNESS,
    ): Result<TclAudioOnlyResult> = setAudioOnly(transport, !currentlyEnabled, restoreBrightness)

    suspend fun openTclSettings(
        transport: TvTransport,
        section: TclSettingsSection = TclSettingsSection.MAIN,
    ): Result<Unit> = transport.shell(buildOpenSettingsCommand(section)).map { Unit }

    companion object {
        const val GLOBAL_AUDIO_OUT_KEY = "tcl_device_out_type"
        const val DEFAULT_RESTORE_BRIGHTNESS = 0.34f
        const val TCL_SETTINGS_PKG = "com.tcl.settings"
        const val TCL_TV_PKG = "com.tcl.tv"

        internal const val DETECT_COMMAND =
            "getprop ro.product.manufacturer; pm list packages com.tcl.settings; pm list packages com.tcl.tv"

        internal const val STATE_COMMAND =
            "printf 'MFR=%s\\n' \"$(getprop ro.product.manufacturer)\"; " +
                "printf 'MODEL=%s\\n' \"$(getprop ro.product.model)\"; " +
                "printf 'OUT=%s\\n' \"$(settings get global tcl_device_out_type)\"; " +
                "printf 'BRI=%s\\n' \"$(settings get system screen_brightness)\"; " +
                "printf 'PKGS=%s\\n' \"$(pm list packages com.tcl.settings | tr '\\n' ' ')\""

        fun isTclOutput(raw: String): Boolean {
            val lower = raw.lowercase()
            return lower.contains("tcl") || lower.contains("package:$TCL_SETTINGS_PKG") || lower.contains("package:$TCL_TV_PKG")
        }

        fun buildSetAudioOutputCommand(output: TclAudioOutput): String =
            "settings put global $GLOBAL_AUDIO_OUT_KEY ${output.vendorValue}"

        fun buildSetAudioOnlyCommand(
            enabled: Boolean,
            restoreBrightness: Float = DEFAULT_RESTORE_BRIGHTNESS,
        ): String {
            return if (enabled) {
                "cmd display set-brightness 0 && settings put system screen_brightness 0"
            } else {
                val safeFloat = restoreBrightness.coerceIn(0.05f, 1.0f)
                val safeInt = (safeFloat * 255f).toInt().coerceIn(10, 255)
                "cmd display set-brightness $safeFloat && settings put system screen_brightness $safeInt"
            }
        }

        fun buildOpenSettingsCommand(section: TclSettingsSection): String {
            val safeComponent = "${section.componentPkg}/${section.componentCls}"
            val safeAction = section.intentAction
            return "am start -n $safeComponent || am start -a $safeAction"
        }

        fun parseStateOutput(raw: String): TclTvState {
            val map = raw.lineSequence()
                .map { it.trim() }
                .filter { it.contains('=') }
                .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
            val mfr = map["MFR"].orEmpty()
            val model = map["MODEL"].orEmpty()
            val pkgs = map["PKGS"].orEmpty()
            val supported = mfr.equals("TCL", ignoreCase = true) || pkgs.contains(TCL_SETTINGS_PKG)
            val outVal = map["OUT"]?.toIntOrNull()
            val outEnum = TclAudioOutput.fromVendorValue(outVal)
            val bri = map["BRI"]?.toIntOrNull() ?: 100
            val panelOn = bri > 0
            return TclTvState(
                supported = supported,
                manufacturer = mfr,
                model = model,
                audioOnly = !panelOn,
                audioOnlyMode = if (!panelOn) TclTvState.MODE_BLACKOUT_OVERLAY else TclTvState.MODE_NONE,
                audioOutput = outEnum?.id,
                audioOutputValue = outVal,
                supportedAudioOutputs = TclAudioOutput.allIds,
                panelOn = panelOn,
            )
        }
    }
}
