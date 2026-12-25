// SPDX-License-Identifier: MIT
package de.faserf.videobridge.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeLoungeClientTest {

    @Test
    fun parsesAndFormats12DigitPairingCodes() {
        val code = LoungePairingCode.parse("123-456 789-012")
        assertEquals("123456789012", code.digits)
        assertEquals("123-456-789-012", code.formatted())
        assertNull(LoungePairingCode.parseOrNull("12345"))
    }

    @Test
    fun pairsBindsAndDispatchesQueueHandoffCommands() {
        val requests = mutableListOf<LoungeHttpRequest>()
        val client = YouTubeLoungeClient(
            transport = LoungeHttpTransport { req ->
                requests += req
                when {
                    req.url.contains("/pairing/get_screen") -> LoungeHttpResponse(
                        200,
                        """{"screen":{"screenId":"scr_living_room","loungeToken":"tok_abc123","name":"Living Room TV","clientName":"TVHTML5","expiration":1893456000000}}""",
                    )
                    req.url.contains("/bc/bind") && req.formBody.contains("count=0") -> LoungeHttpResponse(
                        200,
                        "92\n[[0,[\"c\",\"SID_998877\",\"\",8]],[1,[\"S\",\"GSESS_4455\"]]]",
                    )
                    req.url.contains("/bc/bind") -> LoungeHttpResponse(200, "10\n[[2,[\"noop\"]]]")
                    else -> LoungeHttpResponse(404, "Not found")
                }
            },
        )

        val screen = client.pairWithCode("123-456-789-012")
        assertEquals("scr_living_room", screen.screenId)
        assertEquals("tok_abc123", screen.loungeToken)
        assertEquals("Living Room TV", screen.name)
        assertEquals("pairing_code=123456789012", requests[0].formBody)

        val session = client.bindSession(
            screen = screen,
            remoteClientName = "Launcher Phone",
            remoteClientId = "remote-001",
        )
        assertEquals("SID_998877", session.sessionId)
        assertEquals("GSESS_4455", session.gsessionId)
        assertEquals(LoungeSessionState.CONNECTED, session.state)
        assertEquals(2, session.rid)
        assertEquals(0, session.ofs)

        val afterSet = client.sendCommand(
            session = session,
            command = LoungeQueueCommand.SetPlaylist(
                videoId = "dQw4w9WgXcQ",
                currentTimeSec = 42.5,
                videoIds = listOf("dQw4w9WgXcQ", "abcDEF12345"),
            ),
        )
        assertEquals(3, afterSet.rid)
        assertEquals(1, afterSet.ofs)
        assertTrue(requests[2].url.contains("SID=SID_998877"))
        assertTrue(requests[2].url.contains("gsessionid=GSESS_4455"))
        assertTrue(requests[2].formBody.contains("req0__sc=setPlaylist"))
        assertTrue(requests[2].formBody.contains("req0_videoId=dQw4w9WgXcQ"))
        assertTrue(requests[2].formBody.contains("req0_currentTime=42.5"))

        val afterVol = client.sendCommand(afterSet, LoungeQueueCommand.SetVolume(150))
        assertEquals(4, afterVol.rid)
        assertEquals(2, afterVol.ofs)
        assertTrue(requests[3].formBody.contains("req0__sc=setVolume"))
        assertTrue(requests[3].formBody.contains("req0_volume=100"))
    }

    @Test
    fun parsesLoungeBindEventStream() {
        val stream = """
            180
            [[0,["c","SID_1","",8]],[1,["S","GS_1"]],[2,["nowPlaying",{"videoId":"dQw4w9WgXcQ","currentTime":"12.5","state":"1"}]],[3,["onVolumeChanged",{"volume":"75"}]],[4,["loungeScreenDisconnected",{}]]]
        """.trimIndent()

        val events = YouTubeLoungeClient.parseBindEvents(stream)
        assertEquals(4, events.size)
        assertEquals(LoungeEvent.SessionEstablished("SID_1", "GS_1"), events[0])
        assertEquals(LoungeEvent.NowPlaying("dQw4w9WgXcQ", 12.5, 1), events[1])
        assertEquals(LoungeEvent.VolumeChanged(75), events[2])
        assertEquals(LoungeEvent.ScreenDisconnected, events[3])
    }
}
