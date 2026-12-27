// SPDX-License-Identifier: MIT
package de.faserf.agy

import de.faserf.agy.client.HaAgyJsonParsers
import de.faserf.agy.model.AgySessionSource
import de.faserf.agy.model.AgyTriageState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgyFleetParsersTest {
    @Test
    fun parseFleetSessions_readsCountsQuestionStepsAndSwarmTree() {
        val payload = JSONObject()
            .put(
                "counts",
                JSONObject()
                    .put("needs_input", 1)
                    .put("running", 1)
                    .put("total", 2),
            )
            .put("projects", JSONArray().put("ha-agy-headless"))
            .put("nodes", JSONArray().put("node-a"))
            .put(
                "sessions",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("session_id", "parent-1")
                            .put("source", "swarm")
                            .put("node_entry_id", "entry-1")
                            .put("node_name", "node-a")
                            .put("project", "ha-agy-headless")
                            .put("title", "Optimize Hub")
                            .put("triage_state", "needs_input")
                            .put("summary_1l", "Waiting for wave confirmation")
                            .put("summary_source", "omniroute_cached")
                            .put("summary_hash", "0123456789abcdef")
                            .put("swarm_role", "coordinator")
                            .put("child_session_ids", JSONArray().put("child-1"))
                            .put("context_pct", 42.5)
                            .put(
                                "pending_question",
                                JSONObject()
                                    .put("question_id", "q_1")
                                    .put("kind", "ask_question")
                                    .put("prompt", "Proceed with Wave B?")
                                    .put("multi_select", false)
                                    .put(
                                        "options",
                                        JSONArray()
                                            .put(JSONObject().put("index", 0).put("label", "Yes").put("recommended", true))
                                            .put(JSONObject().put("index", 1).put("label", "Adjust").put("recommended", false)),
                                    ),
                            )
                            .put(
                                "steps",
                                JSONArray()
                                    .put(JSONObject().put("title", "Inspect").put("status", "done"))
                                    .put(JSONObject().put("title", "Build").put("status", "in_progress")),
                            ),
                    )
                    .put(
                        JSONObject()
                            .put("session_id", "child-1")
                            .put("source", "paseo")
                            .put("parent_session_id", "parent-1")
                            .put("triage_state", "running")
                            .put("title", "Worker 1"),
                    ),
            )

        val snap = HaAgyJsonParsers.parseFleetSessions(payload)
        assertEquals(2, snap.sessions.size)
        assertEquals(1, snap.counts.needsInput)
        assertEquals(1, snap.counts.attentionTotal)
        assertEquals(listOf("ha-agy-headless"), snap.projects)
        assertEquals(listOf("node-a"), snap.nodes)

        val parent = snap.sessions[0]
        assertEquals(AgySessionSource.SWARM, parent.source)
        assertEquals(AgyTriageState.NEEDS_INPUT, parent.triageState)
        assertTrue(parent.triageState.needsAttention)
        assertEquals("omniroute_cached", parent.summarySource)
        assertEquals(listOf("child-1"), parent.childSessionIds)
        assertEquals(2, parent.steps.size)
        val q = requireNotNull(parent.pendingQuestion)
        assertEquals("ask_question", q.kind)
        assertEquals(2, q.options.size)
        assertTrue(q.options[0].recommended)

        val child = snap.sessions[1]
        assertEquals(AgySessionSource.PASEO, child.source)
        assertEquals("parent-1", child.parentSessionId)
        assertNull(child.pendingQuestion)
    }

    @Test
    fun parsePendingQuestion_handlesLegacyStringAndDeltaEvent() {
        val q = requireNotNull(HaAgyJsonParsers.parsePendingQuestion("Should I continue?"))
        assertEquals("free_text", q.kind)
        assertEquals("Should I continue?", q.prompt)

        val delta = requireNotNull(
            HaAgyJsonParsers.parseFleetDeltaEvent(
                JSONObject()
                    .put("prev_state", "running")
                    .put(
                        "session",
                        JSONObject()
                            .put("session_id", "s-99")
                            .put("title", "Test")
                            .put("triage_state", "waiting_approval"),
                    ),
            ),
        )
        assertEquals("s-99", delta.first.id)
        assertEquals(AgyTriageState.WAITING_APPROVAL, delta.first.triageState)
        assertEquals("running", delta.second)
    }

    @Test
    fun triageState_fromWireMapsAliases() {
        assertEquals(AgyTriageState.BLOCKED_QUOTA, AgyTriageState.fromWire("blocked_quota"))
        assertEquals(AgyTriageState.WAITING_APPROVAL, AgyTriageState.fromWire("permission_required"))
        assertEquals(AgyTriageState.ERROR, AgyTriageState.fromWire("failed"))
        assertEquals(AgyTriageState.RUNNING, AgyTriageState.fromWire("busy"))
        assertEquals(AgyTriageState.DONE, AgyTriageState.fromWire("completed"))
        assertEquals(AgyTriageState.ARCHIVED, AgyTriageState.fromWire("archived"))
        assertEquals(AgyTriageState.IDLE, AgyTriageState.fromWire("unknown_xyz"))
    }
}
