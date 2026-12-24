package de.faserf.cast.dlna

import com.sun.net.httpserver.HttpServer
import de.faserf.cast.handoff.HandoffProtocol
import java.net.InetSocketAddress
import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaSsdpAndSoapLoopbackTest {
    @Test
    fun ssdpPacketAndDeviceXmlParserExtractControlUrls() {
        val msearch = SsdpDiscovery.buildMSearchPacket()
        assertTrue(msearch.contains("M-SEARCH * HTTP/1.1"))
        assertTrue(msearch.contains("239.255.255.250:1900"))
        assertTrue(msearch.contains(SsdpDiscovery.ST_MEDIA_RENDERER))

        val headers = SsdpDiscovery.parseSsdpResponse(
            "HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.77:1400/desc.xml\r\nST: ${SsdpDiscovery.ST_MEDIA_RENDERER}\r\n\r\n",
        )
        assertEquals("http://192.168.1.77:1400/desc.xml", headers["location"])

        val xml = """
            <?xml version="1.0"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <friendlyName>Bedroom TV</friendlyName>
                <manufacturer>ExampleCorp</manufacturer>
                <modelName>SmartTV 4K</modelName>
                <UDN>uuid:12345678-abcd</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>/upnp/control/AVTransport1</controlURL>
                  </service>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                    <controlURL>/upnp/control/RenderingControl1</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()

        val device = SsdpDiscovery.parseDeviceDescription(xml, "http://192.168.1.77:1400/desc.xml")
        assertNotNull(device)
        assertEquals("Bedroom TV", device?.friendlyName)
        assertEquals("http://192.168.1.77:1400/upnp/control/AVTransport1", device?.avTransportControlUrl)
        assertEquals("http://192.168.1.77:1400/upnp/control/RenderingControl1", device?.renderingControlUrl)
        val target = device!!.toHandoffTarget()
        assertEquals(HandoffProtocol.DLNA_UPNP, target.protocol)
        assertTrue(target.supportsVideo)

        val xxe = """<!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><root><device><friendlyName>&xxe;</friendlyName></device></root>"""
        assertNull(SsdpDiscovery.parseDeviceDescription(xxe, "http://192.168.1.77/desc.xml"))
    }

    @Test
    fun dlnaSoapClientExecutesAllTransportAndVolumeControlsOverLoopback() {
        val actions = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/av") { ex ->
            val soapAction = ex.requestHeaders.getFirst("SOAPACTION").orEmpty()
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            actions.add(soapAction to body)
            val response = if (soapAction.contains("GetPositionInfo")) {
                """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:GetPositionInfoResponse><TrackDuration>01:02:03</TrackDuration><RelTime>00:05:10</RelTime><TrackURI>http://192.168.1.10/movie.mp4</TrackURI></u:GetPositionInfoResponse></s:Body></s:Envelope>"""
            } else {
                "<ok/>"
            }.toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, response.size.toLong())
            ex.responseBody.use { it.write(response) }
        }
        server.createContext("/rc") { ex ->
            val soapAction = ex.requestHeaders.getFirst("SOAPACTION").orEmpty()
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            actions.add(soapAction to body)
            val response = "<ok/>".toByteArray()
            ex.sendResponseHeaders(200, response.size.toLong())
            ex.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val client = DlnaAvTransportClient()
            assertTrue(client.setAvTransportUri("$base/av", "$base/media.mp4", "Film & Co", "video/mp4").ok)
            assertTrue(client.play("$base/av").ok)
            assertTrue(client.pause("$base/av").ok)
            assertTrue(client.seek("$base/av", 310_000L).ok)
            val pos = client.getPositionInfo("$base/av")
            assertNotNull(pos)
            assertEquals(310_000L, pos?.relTimeMs)
            assertEquals(3_723_000L, pos?.durationMs)
            assertEquals("http://192.168.1.10/movie.mp4", pos?.trackUri)
            assertTrue(client.stop("$base/av").ok)
            assertTrue(client.setVolume("$base/rc", 150).ok)

            val setUriBody = actions.first().second
            assertTrue(setUriBody.contains("DIDL-Lite"))
            assertTrue(setUriBody.contains("video/mp4"))
            assertTrue(setUriBody.contains("Film &amp;amp; Co"))
            assertTrue(actions.any { it.second.contains("<Target>00:05:10</Target>") })
            assertTrue(actions.any { it.second.contains("<DesiredVolume>100</DesiredVolume>") })
        } finally {
            server.stop(0)
        }
    }
}
