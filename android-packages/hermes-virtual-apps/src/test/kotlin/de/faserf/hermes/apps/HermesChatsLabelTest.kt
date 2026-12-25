// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class HermesChatsLabelTest {
    @Test
    fun `deduplicates overlapping badge and title prefix while keeping emoji`() {
        assertEquals("🛡️ Infra & Ops", formatThreadChipLabel("🛡️ Infra", "Infra & Ops", 0))
        assertEquals("💻 Code & Architecture (3)", formatThreadChipLabel("💻 Code", "Code & Architecture", 3))
        assertEquals("⚡ Alerts", formatThreadChipLabel("⚡", "Alerts", 0))
        assertEquals("General (1)", formatThreadChipLabel("", "General", 1))
    }
}
