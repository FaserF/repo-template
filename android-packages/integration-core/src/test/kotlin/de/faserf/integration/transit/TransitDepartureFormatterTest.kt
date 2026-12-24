// SPDX-License-Identifier: MIT
package de.faserf.integration.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitDepartureFormatterTest {

    @Test
    fun severityThresholdsAndPlatformChange() {
        assertEquals(TransitSeverity.ON_TIME, TransitDeparture("S 4", "Geltendorf", delayDepartureMinutes = 0).severity)
        assertEquals(TransitSeverity.ON_TIME, TransitDeparture("S 4", "Geltendorf", delayDepartureMinutes = 2).severity)
        assertEquals(TransitSeverity.MINOR_DELAY, TransitDeparture("S 4", "Geltendorf", delayDepartureMinutes = 3).severity)
        assertEquals(TransitSeverity.MINOR_DELAY, TransitDeparture("S 4", "Geltendorf", delayArrivalMinutes = 9).severity)
        assertEquals(TransitSeverity.MAJOR_DELAY, TransitDeparture("S 4", "Geltendorf", delayDepartureMinutes = 10).severity)
        assertEquals(
            TransitSeverity.CANCELLED,
            TransitDeparture("S 4", "Geltendorf", delayDepartureMinutes = 2, isCancelled = true).severity,
        )

        val changed = TransitDeparture("S 4", "Geltendorf", platform = "3", scheduledPlatform = "2")
        val same = TransitDeparture("S 4", "Geltendorf", platform = "2", scheduledPlatform = "2")
        val partial = TransitDeparture("S 4", "Geltendorf", platform = "2")
        assertTrue(changed.platformChanged)
        assertFalse(same.platformChanged)
        assertFalse(partial.platformChanged)
    }

    @Test
    fun parseDbfJsonExtractsAllRichFieldsAndFallbacks() {
        val json = """
            {
              "departures": [
                {
                  "train": "S 4",
                  "destination": "Geltendorf",
                  "platform": "3",
                  "scheduledPlatform": "2",
                  "scheduledDeparture": "14:22",
                  "scheduledArrival": "14:21",
                  "delayDeparture": 7,
                  "delayArrival": 5,
                  "minutesUntilDeparture": 4,
                  "isCancelled": false,
                  "via": ["Pasing", "Fürstenfeldbruck", "Grafrath", "Türkenfeld", "Ignored"],
                  "messages": ["Signal disturbance", {"text": "Single-track operation"}],
                  "occupancy": "high"
                },
                {
                  "line": "RE 72",
                  "destination": "Memmingen",
                  "platform": "11",
                  "originalPlatform": "10",
                  "scheduledDeparture": "14:30",
                  "delayDeparture": "12",
                  "countdown": "9",
                  "isCancelled": true,
                  "route": "Buchloe, Mindelheim",
                  "messages": [{"text": "Staff shortage"}]
                },
                {
                  "train": "S 8",
                  "destination": "Herrsching"
                }
              ]
            }
        """.trimIndent()

        val board = TransitDepartureFormatter.parseDbfJson("München Hbf", json, limit = 2)
        assertEquals("München Hbf", board.station)
        assertEquals(2, board.departures.size)

        val first = board.departures[0]
        assertEquals("S 4", first.train)
        assertEquals("Geltendorf", first.destination)
        assertEquals("3", first.platform)
        assertEquals("2", first.scheduledPlatform)
        assertEquals("14:22", first.scheduledDeparture)
        assertEquals("14:21", first.scheduledArrival)
        assertEquals(7, first.delayDepartureMinutes)
        assertEquals(5, first.delayArrivalMinutes)
        assertEquals(4, first.minutesUntilDeparture)
        assertFalse(first.isCancelled)
        assertEquals(5, first.via.size)
        assertEquals(listOf("Signal disturbance", "Single-track operation"), first.messages)
        assertEquals("high", first.occupancy)

        val second = board.departures[1]
        assertEquals("RE 72", second.train)
        assertEquals("10", second.scheduledPlatform)
        assertEquals(12, second.delayDepartureMinutes)
        assertEquals(9, second.minutesUntilDeparture)
        assertTrue(second.isCancelled)
        assertEquals(listOf("Buchloe", "Mindelheim"), second.via)
        assertEquals(listOf("Staff shortage"), second.messages)

        assertTrue(TransitDepartureFormatter.parseDbfJson("X", "{bad json").departures.isEmpty())
    }

    @Test
    fun formatDepartureCoversAllDensitiesInGermanAndEnglish() {
        val dep = TransitDeparture(
            train = "S 4",
            destination = "Geltendorf",
            platform = "3",
            scheduledPlatform = "2",
            scheduledDeparture = "14:22",
            delayDepartureMinutes = 7,
            minutesUntilDeparture = 4,
            via = listOf("Pasing", "Fürstenfeldbruck", "Grafrath", "Türkenfeld", "ExtraStop"),
            messages = listOf("Signalstörung", "Eingleisiger Betrieb"),
            occupancy = "hoch",
        )

        val pillDe = TransitDepartureFormatter.formatDeparture(dep, TransitDensity.COMPACT_PILL, german = true)
        assertEquals("S 4 → Geltendorf · +7 min (14:22, Gl. 2 → 3)", pillDe.headline)
        assertEquals("+7m", pillDe.badge)
        assertEquals(TransitSeverity.MINOR_DELAY, pillDe.severity)

        val widgetEn = TransitDepartureFormatter.formatDeparture(dep, TransitDensity.WIDGET_ROW, german = false)
        assertEquals("S 4 → Geltendorf", widgetEn.headline)
        assertTrue(widgetEn.subtitle.contains("14:22"))
        assertTrue(widgetEn.subtitle.contains("in 4 min"))
        assertTrue(widgetEn.subtitle.contains("Pl. 2 → 3"))
        assertTrue(widgetEn.subtitle.contains("Signalstörung"))
        assertEquals("+7m", widgetEn.badge)

        val saverDe = TransitDepartureFormatter.formatDeparture(dep, TransitDensity.SCREENSAVER_CARD, german = true)
        assertTrue(saverDe.headline.contains("S 4 → Geltendorf"))
        assertTrue(saverDe.headline.contains("+7 min"))
        assertTrue(saverDe.platformLabel.contains("Gleiswechsel"))
        assertNotNull(saverDe.disruptionNote)

        val fullEn = TransitDepartureFormatter.formatDeparture(dep, TransitDensity.FULL_BOARD, german = false)
        assertTrue(fullEn.subtitle.contains("via Pasing, Fürstenfeldbruck, Grafrath, Türkenfeld"))
        assertFalse(fullEn.subtitle.contains("ExtraStop"))
        assertTrue(fullEn.subtitle.contains("Occupancy: hoch"))
        assertTrue(fullEn.subtitle.contains("Platform change: Pl. 2 → 3"))
        assertTrue(fullEn.subtitle.contains("Eingleisiger Betrieb"))

        val onTime = TransitDeparture("S 8", "Flughafen", platform = "1", scheduledDeparture = "14:25")
        val onTimeSummary = TransitDepartureFormatter.formatDeparture(onTime, TransitDensity.WIDGET_ROW, german = true)
        assertEquals("OK", onTimeSummary.badge)
        assertNull(onTimeSummary.disruptionNote)
        assertTrue(onTimeSummary.subtitle.contains("Gl. 1"))

        val cancelled = TransitDeparture("S 4", "Geltendorf", platform = "2", scheduledDeparture = "14:22", isCancelled = true)
        assertTrue(TransitDepartureFormatter.formatDeparture(cancelled, TransitDensity.COMPACT_PILL, german = true).headline.contains("Ausfall!"))
        assertEquals("Cancelled", TransitDepartureFormatter.formatDeparture(cancelled, TransitDensity.WIDGET_ROW, german = false).badge)
    }

    @Test
    fun formatBoardTickerIncludesAlternativeWhenFirstDisrupted() {
        val cancelledBoard = TransitStationBoard(
            station = "München Hbf",
            departures = listOf(
                TransitDeparture("S 4", "Geltendorf", platform = "2", scheduledDeparture = "14:22", isCancelled = true),
                TransitDeparture("S 4", "Geltendorf", platform = "2", scheduledDeparture = "14:42", delayDepartureMinutes = 0),
            ),
        )
        val ticker = TransitDepartureFormatter.formatBoardTicker(cancelledBoard, maxItems = 2, german = true)
        assertTrue(ticker.contains("Ausfall!"))
        assertTrue(ticker.contains("Alt: S 4 → Geltendorf"))
        assertTrue(ticker.contains("Pünktlich"))

        val majorDelayBoard = TransitStationBoard(
            station = "München Hbf",
            departures = listOf(
                TransitDeparture("RE 72", "Memmingen", platform = "11", scheduledDeparture = "14:20", delayDepartureMinutes = 15),
                TransitDeparture("RE 72", "Memmingen", platform = "11", scheduledDeparture = "14:35", delayDepartureMinutes = 18),
                TransitDeparture("RE 96", "Lindau", platform = "12", scheduledDeparture = "14:30", delayDepartureMinutes = 2),
            ),
        )
        val delayTicker = TransitDepartureFormatter.formatBoardTicker(majorDelayBoard, maxItems = 2, german = false)
        assertTrue(delayTicker.contains("+15 min"))
        assertTrue(delayTicker.contains("Alt: RE 96 → Lindau"))
        assertFalse(delayTicker.contains("+18 min"))
    }
}
