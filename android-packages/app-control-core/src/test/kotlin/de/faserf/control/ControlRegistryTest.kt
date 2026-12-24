// SPDX-License-Identifier: MIT
package de.faserf.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlRegistryTest {
    @Test
    fun manifestJsonIncludesAllRegisteredMetadata() {
        val registry = ControlRegistry(
            appName = "SmartHomeLauncher",
            appVersion = "2.0.0",
            platform = "desktop",
        )
        registry.registerRoutes(
            listOf(
                RouteSpec(id = "cinema", label = "Cinema", subRoutes = listOf("movies", "series")),
                RouteSpec(id = "settings", label = "Settings", subRoutes = listOf("general", "theme")),
            ),
        )
        registry.registerSetting(
            SettingSpec(
                key = "theme.mode",
                type = "enum",
                defaultValue = "dark",
                options = listOf("light", "dark", "oled"),
            ),
        )
        registry.registerAction(
            ActionSpec(
                id = "music.play",
                description = "Starts playback",
                argsSchema = mapOf("trackId" to "string"),
            ),
        )

        assertTrue(registry.hasRoute("cinema"))
        assertFalse(registry.hasRoute("missing"))
        assertTrue(registry.hasSetting("theme.mode"))
        assertTrue(registry.hasAction("music.play"))

        val manifest = registry.manifestJson()
        assertEquals("1.0", manifest.getString("protocolVersion"))
        assertEquals("SmartHomeLauncher", manifest.getString("appName"))
        assertEquals("2.0.0", manifest.getString("appVersion"))
        assertEquals("desktop", manifest.getString("platform"))
        assertEquals(2, manifest.getJSONArray("routes").length())
        assertEquals(1, manifest.getJSONArray("settings").length())
        assertEquals(1, manifest.getJSONArray("actions").length())

        val firstRoute = manifest.getJSONArray("routes").getJSONObject(0)
        assertEquals("cinema", firstRoute.getString("id"))
        assertEquals(2, firstRoute.getJSONArray("subRoutes").length())

        val firstSetting = manifest.getJSONArray("settings").getJSONObject(0)
        assertEquals("theme.mode", firstSetting.getString("key"))
        assertEquals("dark", firstSetting.getString("defaultValue"))
        assertEquals(3, firstSetting.getJSONArray("options").length())
    }
}
