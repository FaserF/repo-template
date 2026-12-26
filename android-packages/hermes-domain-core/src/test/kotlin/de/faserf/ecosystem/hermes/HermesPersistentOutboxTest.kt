// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HermesPersistentOutboxTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun outboxPersistsAcrossInstancesAndDeduplicates() {
        val file = tempFolder.newFile("outbox.json").apply { delete() }
        val first = HermesPersistentOutbox(backingFile = file, clockMs = { 1000L })
        val item = first.enqueue(HermesMiniAppId.MEMORY, JSONObject().put("action", "add_note").put("title", "WiFi"))
        first.enqueue(item) // duplicate
        assertEquals(1, first.size())

        val reloaded = HermesPersistentOutbox(backingFile = file)
        assertEquals(1, reloaded.size())
        assertEquals(item.id, reloaded.peekAll().first().id)

        reloaded.removeByIds(setOf(item.id))
        assertTrue(HermesPersistentOutbox(backingFile = file).peekAll().isEmpty())
    }
}
