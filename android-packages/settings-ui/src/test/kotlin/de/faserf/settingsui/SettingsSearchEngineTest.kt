// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchEngineTest {
    private val sampleSchema = SettingsSchema(
        sections = listOf(
            SettingsSection(
                id = SettingsSchema.SECTION_UPDATES_ABOUT,
                title = "Updates & About",
                order = 5,
                groups = listOf(
                    SettingsCardGroup(
                        id = "updates",
                        entries = listOf(
                            SettingsEntry.Action(
                                id = "check_updates",
                                title = "Check for updates",
                                summary = "Inspect latest GitHub release",
                                keywords = listOf("ota", "version", "changelog"),
                            ),
                        ),
                    ),
                ),
            ),
            SettingsSection(
                id = SettingsSchema.SECTION_ANDROID_OS,
                title = "Android OS Settings",
                order = 0,
                osQuickChips = listOf(
                    SettingsEntry.OsSystemEntry(
                        id = "os_wifi",
                        title = "Wi-Fi",
                        osAction = SettingsOsAction.WIFI,
                        keywords = listOf("network", "internet"),
                    ),
                    SettingsEntry.OsSystemEntry(
                        id = "os_screensaver",
                        title = "Screensaver",
                        osAction = SettingsOsAction.SCREENSAVER,
                        visibleOn = setOf(SettingsFormFactor.TV),
                    ),
                ),
                groups = listOf(
                    SettingsCardGroup(
                        id = "system",
                        entries = listOf(
                            SettingsEntry.OsSystemEntry(
                                id = "os_main",
                                title = "Open Android Settings",
                                summary = "Display, Bluetooth & system controls",
                            ),
                        ),
                    ),
                ),
            ),
            SettingsSection(
                id = SettingsSchema.SECTION_LAUNCHER,
                title = "Launcher",
                order = 1,
                groups = listOf(
                    SettingsCardGroup(
                        id = "appearance",
                        entries = listOf(
                            SettingsEntry.SubPage(
                                id = "glass_page",
                                title = "Glass & Motion",
                                groups = listOf(
                                    SettingsCardGroup(
                                        id = "glass",
                                        entries = listOf(
                                            SettingsEntry.Toggle(
                                                id = "reduce_motion",
                                                title = "Reduce motion",
                                                checked = false,
                                                keywords = listOf("oled", "accessibility"),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        ),
    )

    @Test
    fun `finds nested sub-page entries with breadcrumb context`() {
        val hits = SettingsSearchEngine.search(sampleSchema, "reduce", SettingsFormFactor.PHONE)
        assertEquals(1, hits.size)
        assertEquals("reduce_motion", hits.first().entry.id)
        assertEquals(listOf("Launcher", "Glass & Motion"), hits.first().breadcrumb)
    }

    @Test
    fun `respects form factor visibility and tv quick chips`() {
        val tvHits = SettingsSearchEngine.search(sampleSchema, "screensaver", SettingsFormFactor.TV)
        val phoneHits = SettingsSearchEngine.search(sampleSchema, "screensaver", SettingsFormFactor.PHONE)
        assertEquals(listOf("os_screensaver"), tvHits.map { it.entry.id })
        assertTrue(phoneHits.isEmpty())
    }

    @Test
    fun `matches keywords and fuzzy subsequences`() {
        val kwHits = SettingsSearchEngine.search(sampleSchema, "ota", SettingsFormFactor.PHONE)
        assertEquals("check_updates", kwHits.first().entry.id)

        val fuzzyHits = SettingsSearchEngine.search(sampleSchema, "rdcmtn", SettingsFormFactor.PHONE)
        assertEquals("reduce_motion", fuzzyHits.first().entry.id)
    }

    @Test
    fun `empty query returns empty list`() {
        assertTrue(SettingsSearchEngine.search(sampleSchema, "   ", SettingsFormFactor.TV).isEmpty())
    }

    @Test
    fun `resolves nested sub-page id directly as initial navigation stack`() {
        val stack = SettingsSearchEngine.resolveInitialNavigationStack(sampleSchema, initialSectionId = "glass_page")
        assertEquals("glass_page", stack.resolveCurrent(sampleSchema)?.id)
        assertEquals(listOf("Launcher", "Glass & Motion"), stack.resolveBreadcrumbs(sampleSchema))

        val entryStack = SettingsSearchEngine.resolveInitialNavigationStack(
            sampleSchema,
            initialSectionId = SettingsSchema.SECTION_LAUNCHER,
            initialEntryId = "reduce_motion",
        )
        assertEquals("glass_page", entryStack.resolveCurrent(sampleSchema)?.id)
    }
}
