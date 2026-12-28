// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HaAssistAndRegistryParityTest {
    @Test
    fun parseConversationResponseExtractsSpeechAndEntities() {
        val raw = """
            {
              "conversation_id": "conv-42",
              "response": {
                "response_type": "action_done",
                "speech": { "plain": { "speech": "Wohnzimmerlicht eingeschaltet." } },
                "data": { "success": [ { "name": "Wohnzimmer Decke", "id": "light.living" } ] }
              }
            }
        """.trimIndent()
        val reply = HaAssistClient.parseConversationResponse(raw)
        assertTrue(reply.success)
        assertEquals("conv-42", reply.conversationId)
        assertEquals("Wohnzimmerlicht eingeschaltet.", reply.speech)
        assertEquals(listOf("Wohnzimmer Decke"), reply.affectedEntities)
    }

    @Test
    fun registrySyncExcludesConfigAndDiagnosticCategories() {
        val configEnt = HaLiveEntity("switch.cfg", "switch", "Config", "on", "ON", entityCategory = "config")
        val diagEnt = HaLiveEntity("switch.diag", "switch", "Diag", "on", "ON", entityCategory = "diagnostic")
        val realLight = HaLiveEntity("light.sofa", "light", "Sofa", "on", "ON")
        assertTrue(HaLiveRegistrySync.shouldExclude(configEnt, emptySet(), includeHidden = true))
        assertTrue(HaLiveRegistrySync.shouldExclude(diagEnt, emptySet(), includeHidden = false))
        assertFalse(HaLiveRegistrySync.shouldExclude(realLight, emptySet(), includeHidden = false))
    }
}
