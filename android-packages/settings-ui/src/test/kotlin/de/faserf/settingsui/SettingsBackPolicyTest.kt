// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackPolicyTest {
    private val subPage = SettingsEntry.SubPage(id = "sub_a", title = "Sub A", groups = emptyList())
    private val section = SettingsSection(
        id = "sec_1",
        title = "Section 1",
        groups = listOf(SettingsCardGroup(id = "g1", entries = listOf(subPage))),
    )
    private val schema = SettingsSchema(sections = listOf(section))

    @Test
    fun `search takes priority over stack pop and exit`() {
        assertEquals(SettingsBackAction.CLEAR_SEARCH, SettingsBackPolicy.resolveAction("wifi", 2))
        assertEquals(SettingsBackAction.CLEAR_SEARCH, SettingsBackPolicy.resolveAction("wifi", 0))
    }

    @Test
    fun `stack pop runs before root exit`() {
        assertEquals(SettingsBackAction.POP_FRAME, SettingsBackPolicy.resolveAction("", 1))
        assertEquals(SettingsBackAction.DELEGATE_EXIT, SettingsBackPolicy.resolveAction("", 0))
    }

    @Test
    fun `parent frame resolves cleanly for nested subpage`() {
        val rootStack = SettingsNavigationStack()
        assertNull(SettingsBackPolicy.parentFrameFor(schema, rootStack))

        val secStack = rootStack.pushSection(section)
        assertNull(SettingsBackPolicy.parentFrameFor(schema, secStack))

        val subStack = secStack.pushSubPage(subPage)
        val parent = SettingsBackPolicy.parentFrameFor(schema, subStack)
        assertNotNull(parent)
        assertEquals("sec_1", parent?.id)
    }

    @Test
    fun `transition direction tracks stack depth`() {
        assertTrue(SettingsBackPolicy.isForwardTransition(0, 1))
        assertTrue(SettingsBackPolicy.isForwardTransition(1, 1))
        assertFalse(SettingsBackPolicy.isForwardTransition(2, 1))
    }
}
