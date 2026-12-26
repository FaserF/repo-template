// SPDX-License-Identifier: MIT
package de.faserf.privatedns

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakePrivateDnsBackend(
    var mode: PrivateDnsMode = PrivateDnsMode.OFF,
    var hostname: String = "",
    var tier: PrivateDnsElevationTier = PrivateDnsElevationTier.WRITE_SECURE_SETTINGS,
) : PrivateDnsBackend {
    override val packageName: String = "de.fabiseitz.launcher"
    override fun readMode(): PrivateDnsMode = mode
    override fun readHostname(): String = hostname
    override fun detectElevationTier(): PrivateDnsElevationTier = tier
    override fun writeGlobalSetting(key: String, value: String): Result<Unit> {
        when (key) {
            AndroidPrivateDnsBackend.KEY_MODE -> mode = PrivateDnsMode.fromSetting(value)
            AndroidPrivateDnsBackend.KEY_SPECIFIER -> hostname = value
        }
        return Result.success(Unit)
    }
}

class PrivateDnsControllerTest {
    @Test
    fun hostnameValidationRejectsSchemesAndSpaces() {
        assertTrue(DnsProviderProfile.isValidHostname("dns.adguard-dns.com"))
        assertTrue(DnsProviderProfile.isValidHostname("dot.example.org"))
        assertFalse(DnsProviderProfile.isValidHostname("https://dns.quad9.net"))
        assertFalse(DnsProviderProfile.isValidHostname("bad host"))
        assertFalse(DnsProviderProfile.isValidHostname(""))
    }

    @Test
    fun cycleNextAdvancesThroughOffAutoAndEnabledProviders() {
        val backend = FakePrivateDnsBackend()
        val store = PrivateDnsStore(InMemoryPrivateDnsPrefs())
        val controller = PrivateDnsController(backend, store)

        val r1 = controller.cycleNext() as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.OPPORTUNISTIC, r1.state.mode)

        val r2 = controller.cycleNext() as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.HOSTNAME, r2.state.mode)
        assertEquals("dns.adguard-dns.com", r2.state.hostname)

        val r3 = controller.cycleNext() as PrivateDnsApplyResult.Success
        assertEquals("dns.quad9.net", r3.state.hostname)

        val r4 = controller.cycleNext() as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.OFF, r4.state.mode)
    }

    @Test
    fun returnsElevationRequiredWhenUnprivileged() {
        val backend = FakePrivateDnsBackend(tier = PrivateDnsElevationTier.UNPRIVILEGED)
        val controller = PrivateDnsController(backend, PrivateDnsStore(InMemoryPrivateDnsPrefs()))
        val result = controller.setMode(PrivateDnsMode.OPPORTUNISTIC)
        assertTrue(result is PrivateDnsApplyResult.ElevationRequired)
        val req = result as PrivateDnsApplyResult.ElevationRequired
        assertTrue(req.adbGrantCommand.contains("WRITE_SECURE_SETTINGS"))
    }

    @Test
    fun autoRulesSwitchBySsidAndTailscale() {
        val backend = FakePrivateDnsBackend(mode = PrivateDnsMode.OPPORTUNISTIC)
        val store = PrivateDnsStore(InMemoryPrivateDnsPrefs())
        store.saveRules(
            listOf(
                DnsAutoRule(
                    id = "r1",
                    label = "Home Wi-Fi",
                    condition = DnsRuleCondition.WIFI_SSID,
                    ssidPattern = "Home*, Guest*",
                    targetMode = PrivateDnsMode.OFF,
                ),
                DnsAutoRule(
                    id = "r2",
                    label = "Tailscale Off",
                    condition = DnsRuleCondition.TAILSCALE_DISCONNECTED,
                    targetMode = PrivateDnsMode.HOSTNAME,
                    targetHostname = "dns.quad9.net",
                ),
            ),
        )
        val controller = PrivateDnsController(backend, store)
        val homeRes = controller.applyAutoRules(wifiSsid = "\"HomeNet\"") as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.OFF, homeRes.state.mode)

        val awayRes = controller.applyAutoRules(wifiSsid = "CoffeeShop", isTailscaleConnected = false) as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.HOSTNAME, awayRes.state.mode)
        assertEquals("dns.quad9.net", awayRes.state.hostname)
    }

    @Test
    fun autoRulesYieldToManualOverrideUntilNetworkChangeOrCooldown() {
        var nowMs = 10_000L
        val backend = FakePrivateDnsBackend(mode = PrivateDnsMode.OPPORTUNISTIC)
        val store = PrivateDnsStore(InMemoryPrivateDnsPrefs())
        store.saveRules(
            listOf(
                DnsAutoRule(
                    id = "r1",
                    label = "Home Wi-Fi",
                    condition = DnsRuleCondition.WIFI_SSID,
                    ssidPattern = "HomeNet",
                    targetMode = PrivateDnsMode.OFF,
                ),
            ),
        )
        val controller = PrivateDnsController(backend, store, clockMs = { nowMs })
        val applied = controller.applyAutoRules(wifiSsid = "HomeNet") as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.OFF, applied.state.mode)

        // Simulate external Quick Settings toggle back to HOSTNAME on same Wi-Fi
        backend.mode = PrivateDnsMode.HOSTNAME
        backend.hostname = "dns.quad9.net"
        assertEquals(null, controller.applyAutoRules(wifiSsid = "HomeNet"))
        assertEquals(PrivateDnsMode.HOSTNAME, backend.mode)

        // Still yields before 4h cooldown expires
        nowMs += 3L * 3_600_000L
        assertEquals(null, controller.applyAutoRules(wifiSsid = "HomeNet"))

        // Re-arms after cooldown expires
        nowMs += 2L * 3_600_000L
        val reapplied = controller.applyAutoRules(wifiSsid = "HomeNet") as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.OFF, reapplied.state.mode)

        // Manual setMode also holds until network boundary changes
        controller.setMode(PrivateDnsMode.OPPORTUNISTIC)
        assertEquals(null, controller.applyAutoRules(wifiSsid = "HomeNet"))
        assertEquals(PrivateDnsMode.OPPORTUNISTIC, backend.mode)
        // Switching away and returning to HomeNet resets boundary and applies rule again
        controller.applyAutoRules(wifiSsid = "OtherWifi")
        val returned = controller.applyAutoRules(wifiSsid = "HomeNet") as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.OFF, returned.state.mode)
    }
}
