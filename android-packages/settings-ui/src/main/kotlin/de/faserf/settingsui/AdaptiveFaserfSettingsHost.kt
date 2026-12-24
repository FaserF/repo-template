// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext

/**
 * Single universal entrypoint selecting [Pixel11ProSettingsShell] on Phone
 * and [GoogleTvStreamerSettingsShell] on Android TV from the exact same [SettingsSchema].
 */
@Composable
fun AdaptiveFaserfSettingsHost(
    schema: SettingsSchema,
    modifier: Modifier = Modifier,
    title: String = "Settings",
    isDark: Boolean = true,
    followSystemTheme: Boolean = false,
    isTv: Boolean = detectIsTelevision(LocalContext.current),
    onExit: (() -> Unit)? = null,
) {
    if (isTv) {
        GoogleTvStreamerSettingsShell(
            schema = schema,
            modifier = modifier,
            title = title,
            onDismissOverlay = onExit,
        )
    } else {
        val resolvedDark = if (followSystemTheme) isSystemInDarkTheme() else isDark
        Pixel11ProSettingsShell(
            schema = schema,
            modifier = modifier,
            rootTitle = title,
            isDark = resolvedDark,
            useDynamicColor = followSystemTheme,
            onExitRoot = onExit,
        )
    }
}

fun detectIsTelevision(context: Context): Boolean {
    val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
}
