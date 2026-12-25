// SPDX-License-Identifier: MIT
package de.faserf.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.faserf.desktop.shell.FaserfDesktopTheme
import de.faserf.desktop.shell.FaserfHeroBanner
import de.faserf.desktop.shell.FaserfNavItem
import de.faserf.desktop.shell.FaserfNavSection
import de.faserf.desktop.shell.FaserfNavigationScaffold
import de.faserf.desktop.shell.Win32DesktopChrome
import dev.composedcomp.DirectCompositionConfig
import dev.composedcomp.DirectCompositionWindowState
import dev.composedcomp.UnsafeNativeHandleApi
import dev.composedcomp.runDirectCompositionWindow

@OptIn(UnsafeNativeHandleApi::class)
fun main() {
    val state = DirectCompositionWindowState(initialTitle = "FaserF Desktop Starter")
    runDirectCompositionWindow(
        state = state,
        config = DirectCompositionConfig(widthDp = 1200, heightDp = 760, appId = "FaserF.DesktopStarter"),
        onCloseRequest = { state.close() },
        onReady = { scope ->
            Win32DesktopChrome.applyWindows11Chrome(scope.nativeSurfaceHandle, darkMode = true)
        },
    ) {
        var selected by remember { mutableStateOf("home") }
        var expanded by remember { mutableStateOf(true) }
        val sections = remember {
            listOf(
                FaserfNavSection(
                    id = "main",
                    title = "Workspace",
                    items = listOf(
                        FaserfNavItem("home", "Home", Icons.Rounded.Home, testTag = "route/home"),
                        FaserfNavItem("settings", "Settings", Icons.Rounded.Settings, testTag = "route/settings"),
                    ),
                ),
            )
        }
        FaserfDesktopTheme {
            FaserfNavigationScaffold(
                sections = sections,
                selectedId = selected,
                onSelect = { selected = it.id },
                expanded = expanded,
                onToggleExpanded = { expanded = !expanded },
            ) {
                Column(Modifier.fillMaxSize().padding(24.dp)) {
                    FaserfHeroBanner(
                        title = "Welcome to FaserF Desktop",
                        subtitle = "Native Windows 11 DirectComposition + JDK 25 FFM + Compose 1.13",
                        badge = selected.uppercase(),
                        leadingIcon = Icons.Rounded.Home,
                    )
                }
            }
        }
    }
}
