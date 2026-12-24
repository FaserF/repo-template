// SPDX-License-Identifier: MIT
package de.faserf.integration.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitLocationResolverTest {

    @Test
    fun parseStationConfigsHandlesWalkSuffixColonsWhitespaceAndClamping() {
        val entries = TransitLocationResolver.parseStationConfigs(
            " StationA:6 , StationB:0, StationC:99, StationD, , :10, North:Line:8 ",
            defaultWalkMinutes = 7,
        )
        assertEquals(
            listOf(
                TransitStationEntry("StationA", 6),
                TransitStationEntry("StationB", 1),
                TransitStationEntry("StationC", 45),
                TransitStationEntry("StationD", 7),
                TransitStationEntry("North:Line", 8),
            ),
            entries,
        )
        assertTrue(TransitLocationResolver.parseStationConfigs("   ,  ").isEmpty())
    }

    @Test
    fun estimateWalkMinutesAndHaversineMeters() {
        assertEquals(1, TransitLocationResolver.estimateWalkMinutes(0))
        assertEquals(1, TransitLocationResolver.estimateWalkMinutes(-50))
        assertEquals(1, TransitLocationResolver.estimateWalkMinutes(80))
        assertEquals(2, TransitLocationResolver.estimateWalkMinutes(81))
        assertEquals(45, TransitLocationResolver.estimateWalkMinutes(10_000))
        assertEquals(5, TransitLocationResolver.estimateWalkMinutes(500, metersPerMinute = 100.0))

        // Zero distance
        assertEquals(0, TransitLocationResolver.haversineMeters(48.0, 11.0, 48.0, 11.0))
        // ~1.11 km per 0.01 degree latitude
        val distance = TransitLocationResolver.haversineMeters(48.00, 11.00, 48.01, 11.00)
        assertTrue("Expected ~1112m, got $distance", distance in 1100..1125)
    }

    @Test
    fun parseNearbyStationsJsonSupportsMultipleFormatsAndMalformedInput() {
        val wrapped = """
            {
              "stations": [
                {"name": "Far Stop", "eva": "8000002", "lat": 48.02, "lon": 11.00, "distance": 1600},
                {"title": "Close Stop", "ds100": "CLS", "latitude": 48.002, "longitude": 11.00}
              ]
            }
        """.trimIndent()
        val parsed = TransitLocationResolver.parseNearbyStationsJson(
            wrapped,
            userLat = 48.00,
            userLon = 11.00,
            defaultWalkMinutes = 6,
        )
        assertEquals(2, parsed.size)
        assertEquals("Close Stop", parsed[0].name)
        assertEquals("CLS", parsed[0].evaId)
        assertTrue(parsed[0].distanceMeters in 200..250)
        assertEquals(3, parsed[0].walkMinutes)
        assertEquals("Far Stop", parsed[1].name)
        assertEquals(1600, parsed[1].distanceMeters)
        assertEquals(20, parsed[1].walkMinutes)

        val rootArray = """[{"name": "Root Station", "id": "R1"}]"""
        val rootParsed = TransitLocationResolver.parseNearbyStationsJson(rootArray, defaultWalkMinutes = 9)
        assertEquals(1, rootParsed.size)
        assertEquals("Root Station", rootParsed[0].name)
        assertEquals("R1", rootParsed[0].evaId)
        assertEquals(9, rootParsed[0].walkMinutes)

        assertTrue(TransitLocationResolver.parseNearbyStationsJson("{invalid json").isEmpty())
        assertTrue(TransitLocationResolver.parseNearbyStationsJson("   ").isEmpty())
    }

    @Test
    fun computeWalkAdviceCoversAllStatesInEnglishAndGerman() {
        val cancelled = TransitDeparture("S1", "West", minutesUntilDeparture = 15, isCancelled = true)
        val cEn = TransitLocationResolver.computeWalkAdvice(cancelled, 5, german = false)
        assertEquals(TransitReachability.UNREACHABLE, cEn.reachability)
        assertNull(cEn.leaveInMinutes)
        assertEquals("Cancelled", cEn.label)
        assertEquals("Ausfall", TransitLocationResolver.computeWalkAdvice(cancelled, 5, german = true).label)

        val unknown = TransitDeparture("S1", "West", minutesUntilDeparture = null)
        val uEn = TransitLocationResolver.computeWalkAdvice(unknown, 5, german = false)
        assertEquals(TransitReachability.UNKNOWN, uEn.reachability)
        assertNull(uEn.leaveInMinutes)
        assertEquals("", uEn.label)

        val unreachable = TransitDeparture("S1", "West", minutesUntilDeparture = 4)
        val unDe = TransitLocationResolver.computeWalkAdvice(unreachable, 5, german = true)
        assertEquals(TransitReachability.UNREACHABLE, unDe.reachability)
        assertEquals(-1, unDe.leaveInMinutes)
        assertEquals("Nicht erreichbar", unDe.label)
        assertEquals("Unreachable", TransitLocationResolver.computeWalkAdvice(unreachable, 5, german = false).label)

        val leaveNow = TransitDeparture("S1", "West", minutesUntilDeparture = 7)
        val nowEn = TransitLocationResolver.computeWalkAdvice(leaveNow, 5, german = false)
        assertEquals(TransitReachability.LEAVE_NOW, nowEn.reachability)
        assertEquals(2, nowEn.leaveInMinutes)
        assertEquals("Leave now!", nowEn.label)
        assertEquals("Jetzt los!", TransitLocationResolver.computeWalkAdvice(leaveNow, 7, german = true).label)

        val leaveLater = TransitDeparture("S1", "West", minutesUntilDeparture = 12)
        val laterEn = TransitLocationResolver.computeWalkAdvice(leaveLater, 5, german = false)
        assertEquals(TransitReachability.LEAVE_IN_X, laterEn.reachability)
        assertEquals(7, laterEn.leaveInMinutes)
        assertEquals("Leave in 7 min", laterEn.label)
        assertEquals("In 7 Min. los", TransitLocationResolver.computeWalkAdvice(leaveLater, 5, german = true).label)
    }

    @Test
    fun groupByDirectionSortsGroupsAndResolvesPlatformHints() {
        val deps = listOf(
            TransitDeparture("S2", "East Hub", platform = "2", scheduledDeparture = "10:20", minutesUntilDeparture = 15),
            TransitDeparture("S2", "east hub", platform = "3", scheduledDeparture = "10:12", minutesUntilDeparture = 7),
            TransitDeparture("S2", "East Hub", platform = "3", scheduledDeparture = "10:30", minutesUntilDeparture = 25),
            TransitDeparture("S1", "West End", platform = "1", scheduledDeparture = "10:08", minutesUntilDeparture = 3),
            TransitDeparture("S3", "", platform = "5", scheduledDeparture = "10:40", minutesUntilDeparture = null),
            TransitDeparture("S4", "", platform = "", scheduledDeparture = "10:50", minutesUntilDeparture = null),
        )
        val groups = TransitLocationResolver.groupByDirection(deps, german = true)
        assertEquals(4, groups.size)
        assertEquals("West End", groups[0].directionLabel)
        assertEquals("1", groups[0].platformHint)
        assertEquals("East Hub", groups[1].directionLabel)
        assertEquals("3", groups[1].platformHint)
        assertEquals(3, groups[1].departures.size)
        assertEquals(7, groups[1].departures[0].minutesUntilDeparture)
        assertEquals("Gleis 5", groups[2].directionLabel)
        assertEquals("Unbekannt", groups[3].directionLabel)
    }
}
