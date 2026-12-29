// SPDX-License-Identifier: MIT
package de.faserf.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitMapsDeepLinkTest {
    @Test
    fun buildsTransitRouteUrlWithDepartAndArriveTimestamps() {
        val depart = TransitMapsDeepLink.transitRouteUrl(
            origin = "Zorneding",
            destination = "München Hbf",
            epochSeconds = 1798527720L,
            arriveBy = false,
        )
        assertTrue(depart.startsWith("https://www.google.com/maps/dir/Zorneding/"))
        assertTrue(depart.endsWith("/data=!4m6!4m5!2m3!6e0!7e2!8j1798527720!3e3"))

        val arrive = TransitMapsDeepLink.transitRouteUrl(
            origin = "Zorneding",
            destination = "Augsburg Hbf",
            epochSeconds = 1798531920L,
            arriveBy = true,
        )
        assertTrue(arrive.endsWith("/data=!4m6!4m5!2m3!6e1!7e2!8j1798531920!3e3"))
    }

    @Test
    fun fallsBackToApi1UrlWithoutTimestamp() {
        val url = TransitMapsDeepLink.transitRouteUrl("Zorneding", "Tutzing")
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&origin=Zorneding&destination=Tutzing&travelmode=transit",
            url,
        )
    }

    @Test
    fun buildsJourneyUrlFromIsoTimestamps() {
        val journey = TransitJourney(
            legs = listOf(
                TransitJourneyLeg(
                    originName = "Zorneding",
                    destinationName = "München-Pasing",
                    departureIso = "2026-12-29T08:02:00+01:00",
                    arrivalIso = "2026-12-29T08:38:00+01:00",
                    lineName = "S6",
                ),
                TransitJourneyLeg(
                    originName = "München-Pasing",
                    destinationName = "Augsburg Hbf",
                    departureIso = "2026-12-29T08:45:00+01:00",
                    arrivalIso = "2026-12-29T09:12:00+01:00",
                    lineName = "ICE 690",
                ),
            ),
        )
        val url = TransitMapsDeepLink.journeyUrl(journey)
        assertTrue(url.contains("Zorneding/Augsburg%20Hbf"))
        assertTrue(url.contains("!6e0!7e2!8j"))
        assertTrue(url.endsWith("!3e3"))
    }

    @Test
    fun buildsDepartureAndWalkingUrls() {
        val dep = TransitDeparture(
            train = "S6",
            destination = "Tutzing",
            scheduledDeparture = "08:02",
            minutesUntilDeparture = 10,
        )
        val depUrl = TransitMapsDeepLink.departureUrl("Zorneding", dep, nowEpochSeconds = 1798500000L)
        assertTrue(depUrl.contains("Zorneding/Tutzing/data=!4m6!4m5!2m3!6e0!7e2!8j1798500600!3e3"))

        val walkUrl = TransitMapsDeepLink.walkToStationUrl(
            NearbyTransitStation(name = "Zorneding", latitude = 48.0896, longitude = 11.8325),
        )
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=48.0896%2C11.8325&travelmode=walking",
            walkUrl,
        )
    }
}
