// SPDX-License-Identifier: MIT
package de.faserf.designsystem.channels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvChannelDisplayRulesTest {
    @Test
    fun resolvesSeventvToJoynAndPrefersOfficialSystemLabel() {
        assertEquals("Joyn", TvChannelDisplayRules.resolveOfficialTvAppLabel("de.prosiebensat1digital.seventv"))
        assertEquals("Joyn", TvChannelDisplayRules.resolveOfficialTvAppLabel("de.prosiebensat1digital.seventv", "Joyn"))
        assertEquals("ARTE", TvChannelDisplayRules.resolveOfficialTvAppLabel("tv.arte.plus7", "ARTE"))
        assertEquals("ZDF", TvChannelDisplayRules.resolveOfficialTvAppLabel("com.zdf.android.mediathek", "ZDFmediathek"))
    }

    @Test
    fun suppressesDuplicateZdfAndSameChannelPackageBadges() {
        assertFalse(
            TvChannelDisplayRules.shouldShowSourceBadge(
                sourceLabel = "ZDF",
                channelTitle = "ZDF Mediathek",
                itemTitle = "Die Anstalt",
                itemPackage = "com.zdf.android.mediathek",
                channelPackage = "",
            ),
        )
        assertFalse(
            TvChannelDisplayRules.shouldShowSourceBadge(
                sourceLabel = "ZDF",
                channelTitle = "Continue Watching",
                itemTitle = "ZDF heute journal",
                itemPackage = "com.zdf.android.mediathek",
                channelPackage = "",
            ),
        )
        assertFalse(
            TvChannelDisplayRules.shouldShowSourceBadge(
                sourceLabel = "Netflix",
                channelTitle = "Continue Watching",
                itemTitle = "Stranger Things",
                itemPackage = "com.netflix.ninja",
                channelPackage = "com.netflix.ninja",
            ),
        )
        assertTrue(
            TvChannelDisplayRules.shouldShowSourceBadge(
                sourceLabel = "ZDF",
                channelTitle = "Continue Watching",
                itemTitle = "Terra X",
                itemPackage = "com.zdf.android.mediathek",
                channelPackage = "",
            ),
        )
        assertFalse(
            TvChannelDisplayRules.shouldShowSourceBadge(
                sourceLabel = "ZDF",
                channelTitle = "Continue Watching",
                itemTitle = "Terra X",
                showSourceBadge = false,
            ),
        )
    }
}
