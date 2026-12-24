// SPDX-License-Identifier: MIT
package de.faserf.control

import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlCodecTest {
    @Test
    fun requestRoundTripPreservesIdCmdAndArgs() {
        val original = ControlRequest(
            id = "req-42",
            cmd = "navigate",
            args = JSONObject().put("route", "settings").put("sub", "audio"),
        )
        val decoded = ControlRequest.parse(original.toJsonString())
        assertEquals("req-42", decoded.id)
        assertEquals("navigate", decoded.cmd)
        assertEquals("settings", decoded.args.getString("route"))
        assertEquals("audio", decoded.args.getString("sub"))
    }

    @Test
    fun requestDefaultsMissingArgsToEmptyObject() {
        val decoded = ControlRequest.parse("""{"id":"1","cmd":"ping"}""")
        assertEquals("1", decoded.id)
        assertEquals("ping", decoded.cmd)
        assertEquals(0, decoded.args.length())
    }

    @Test(expected = JSONException::class)
    fun requestRejectsMissingCmd() {
        ControlRequest.parse("""{"id":"1"}""")
    }

    @Test(expected = JSONException::class)
    fun requestRejectsNonObjectArgs() {
        ControlRequest.parse("""{"id":"1","cmd":"ping","args":[1,2]}""")
    }

    @Test
    fun okResponseRoundTrip() {
        val response = ControlResponse.ok("req-1", JSONObject().put("pong", true))
        val decoded = ControlResponse.parse(response.toJsonString())
        assertEquals("req-1", decoded.id)
        assertTrue(decoded.ok)
        assertNull(decoded.error)
        val data = decoded.data as JSONObject
        assertTrue(data.getBoolean("pong"))
    }

    @Test
    fun errorResponseRoundTrip() {
        val response = ControlResponse.error("req-2", ControlErrorCodes.TIMEOUT, "timed out")
        val decoded = ControlResponse.parse(response.toJsonString())
        assertEquals("req-2", decoded.id)
        assertFalse(decoded.ok)
        assertNull(decoded.data)
        assertNotNull(decoded.error)
        assertEquals(ControlErrorCodes.TIMEOUT, decoded.error?.code)
        assertEquals("timed out", decoded.error?.message)
    }
}
