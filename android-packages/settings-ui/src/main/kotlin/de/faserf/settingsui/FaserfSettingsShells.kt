// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import de.faserf.designsystem.tokens.FaserfEco
import de.faserf.settingsui.sound.LauncherSoundscapeEngine

/** Brand-clean v12.3 TV settings shell wrapper preserving binary compatibility. */
@Composable
fun FaserfTvSettingsShell(
    schema: SettingsSchema,
    modifier: Modifier = Modifier,
    title: String = "Settings",
    eco: FaserfEco = FaserfEco.APP,
    oled: Boolean = false,
    aboutInfo: SettingsAboutInfo? = null,
    soundscapeEngine: LauncherSoundscapeEngine? = null,
    overrideColorScheme: ColorScheme? = null,
    onDismissOverlay: (() -> Unit)? = null,
) = GoogleTvStreamerSettingsShell(
    schema = schema,
    modifier = modifier,
    title = title,
    eco = eco,
    oled = oled,
    aboutInfo = aboutInfo,
    soundscapeEngine = soundscapeEngine,
    overrideColorScheme = overrideColorScheme,
    onDismissOverlay = onDismissOverlay,
)

/** Brand-clean v12.3 phone settings shell wrapper preserving binary compatibility. */
@Composable
fun FaserfPhoneSettingsShell(
    schema: SettingsSchema,
    modifier: Modifier = Modifier,
    rootTitle: String = "Settings",
    isDark: Boolean = true,
    oled: Boolean = false,
    useDynamicColor: Boolean = true,
    initialSectionId: String? = null,
    initialEntryId: String? = null,
    overrideColorScheme: ColorScheme? = null,
    onExitRoot: (() -> Unit)? = null,
) = Pixel11ProSettingsShell(
    schema = schema,
    modifier = modifier,
    rootTitle = rootTitle,
    isDark = isDark,
    oled = oled,
    useDynamicColor = useDynamicColor,
    initialSectionId = initialSectionId,
    initialEntryId = initialEntryId,
    overrideColorScheme = overrideColorScheme,
    onExitRoot = onExitRoot,
)
