package de.faserf.common

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration

/**
 * Shared device form-factor detection & configurable AI assistant launcher
 * (Hermes Agent vs. Google Gemini) across Android TV (11+) and Pixel/Phone (up to 17).
 */
object DeviceModeHelper {
    const val MODE_AUTO = "auto"
    const val MODE_TV = "tv"
    const val MODE_PHONE = "phone"

    const val AI_HERMES = "hermes"
    const val AI_GEMINI = "gemini"

    fun isTvHardware(context: Context): Boolean {
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTvMode = uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val hasLeanback = context.packageManager.hasSystemFeature("android.software.leanback")
        val hasTouch = context.packageManager.hasSystemFeature("android.hardware.touchscreen")
        return isTvMode || (hasLeanback && !hasTouch)
    }

    /**
     * Resolves phone vs 10-ft TV mode through centralized [de.faserf.tvshell.UiModePolicy].
     * Never flips touch smartphones or unfolded foldables into TV mode due to custom DPI.
     */
    fun isPhoneMode(context: Context, override: String, lockedTvOnly: Boolean = false): Boolean {
        val requested = de.faserf.tvshell.AdaptiveUiMode.fromWire(override)
        val caps = de.faserf.tvshell.DeviceCapabilities(
            isLockedTvOnly = lockedTvOnly,
            isTvHardware = isTvHardware(context),
            hasTouch = context.packageManager.hasSystemFeature("android.hardware.touchscreen"),
            viewportWidthDp = context.resources.configuration.smallestScreenWidthDp.coerceAtLeast(320),
        )
        return de.faserf.tvshell.UiModePolicy.resolve(requested, caps) != de.faserf.tvshell.ResolvedSurfaceMode.TV
    }

    fun launchAiAssistant(
        context: Context,
        config: FaserfRuntimeConfig,
        onOpenHermes: () -> Unit,
    ) {
        if (config.aiAssistantProvider == AI_GEMINI) {
            val pm = context.packageManager
            val gemini = pm.getLaunchIntentForPackage("com.google.android.apps.bard")
                ?: pm.getLeanbackLaunchIntentForPackage("com.google.android.apps.bard")
                ?: Intent(Intent.ACTION_VOICE_COMMAND)
            gemini.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching { context.startActivity(gemini); true }.getOrDefault(false)
            if (launched) return
        }
        onOpenHermes()
    }
}
