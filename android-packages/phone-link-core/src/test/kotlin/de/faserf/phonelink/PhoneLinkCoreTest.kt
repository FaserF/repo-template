// SPDX-License-Identifier: MIT
package de.faserf.phonelink

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneLinkCoreTest {
    @Test
    fun tokenHashingAndVerification() {
        val token = PhoneLinkProtocol.generateAuthToken()
        assertEquals(48, token.length)
        val hash = PhoneLinkProtocol.sha256Hex(token)
        assertTrue(PhoneLinkProtocol.verifyToken(token, setOf(hash)))
        assertFalse(PhoneLinkProtocol.verifyToken("wrong-token", setOf(hash)))
        assertFalse(PhoneLinkProtocol.verifyToken("", setOf(hash)))
    }

    @Test
    fun pairingPinAndRpcCodecs() {
        val pin = PhoneLinkProtocol.generatePairingPin()
        assertTrue(pin.matches(Regex("[0-9]{6}")))
        assertTrue(PhoneLinkProtocol.isMethodAllowed("clipboard.set"))
        assertFalse(PhoneLinkProtocol.isMethodAllowed("shell.exec"))

        val req = PhoneLinkRpcRequest("r1", "device.ring", JSONObject().put("seconds", 10))
        val parsedReq = PhoneLinkRpcRequest.fromJson(req.toJson())
        assertEquals("r1", parsedReq.id)
        assertEquals("device.ring", parsedReq.method)
        assertEquals(10, parsedReq.params.getInt("seconds"))

        val resp = PhoneLinkRpcResponse("r1", ok = true, result = JSONObject().put("ringing", true))
        val parsedResp = PhoneLinkRpcResponse.fromJson(resp.toJson())
        assertTrue(parsedResp.ok)
        assertTrue(parsedResp.result.getBoolean("ringing"))
    }
}
