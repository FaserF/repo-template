// SPDX-License-Identifier: MIT
package de.faserf.cast.handoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveActivityFreshnessPolicyTest {
    @Test
    fun `suppresses self device and stale paused remote sessions`() {
        val now = 1_000_000L
        assertTrue(LiveActivityFreshnessPolicy.isSelfDevice("", "TV", "phone1", "Pixel"))
        assertTrue(LiveActivityFreshnessPolicy.isSelfDevice("phone1", "Other", "phone1", "Pixel"))
        assertTrue(LiveActivityFreshnessPolicy.isSelfDevice("tv2", "Pixel", "phone1", "Pixel"))
        assertFalse(LiveActivityFreshnessPolicy.isSelfDevice("tv2", "Wohnzimmer TV", "phone1", "Pixel"))

        assertTrue(LiveActivityFreshnessPolicy.isFreshRemoteSession(false, "paused", now - 300_000L, now))
        assertFalse(LiveActivityFreshnessPolicy.isFreshRemoteSession(false, "paused", now - 660_000L, now))
        assertTrue(LiveActivityFreshnessPolicy.isFreshRemoteSession(true, "playing", now - 660_000L, now))
        assertFalse(LiveActivityFreshnessPolicy.isFreshRemoteSession(true, "playing", now - 960_000L, now))
        assertFalse(LiveActivityFreshnessPolicy.isFreshRemoteSession(false, "idle", now, now))
        assertFalse(LiveActivityFreshnessPolicy.isFreshRemoteSession(true, "playing", 0L, now))
    }

    @Test
    fun `sanitizes device name and prevents duplicate app label`() {
        assertEquals("Wohnzimmer TV", LiveActivityFreshnessPolicy.sanitizeDeviceName("Device", "Wohnzimmer TV"))
        assertEquals("Wohnzimmer TV", LiveActivityFreshnessPolicy.sanitizeDeviceName("", "Wohnzimmer TV"))
        assertEquals("Living TV", LiveActivityFreshnessPolicy.sanitizeDeviceName("Living TV", "Fallback"))

        assertEquals("", LiveActivityFreshnessPolicy.sanitizeAppLabel("Device", "Wohnzimmer TV"))
        assertEquals("", LiveActivityFreshnessPolicy.sanitizeAppLabel("Wohnzimmer TV", "Wohnzimmer TV"))
        assertEquals("Jellyfin", LiveActivityFreshnessPolicy.sanitizeAppLabel("Jellyfin", "Wohnzimmer TV"))
    }
}
