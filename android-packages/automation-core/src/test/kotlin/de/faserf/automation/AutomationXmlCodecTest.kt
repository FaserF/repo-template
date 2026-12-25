// SPDX-License-Identifier: MIT
package de.faserf.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationXmlCodecTest {
    @Test
    fun importsInvertedWifiStateAppListAndSendIntentBroadcastReceiver() {
        val sample = """
            <AutomationData sr="" dvi="1" tv="6.3.13">
              <Profile sr="prof102" ve="2">
                <id>102</id><mid0>203</mid0><mid1>204</mid1>
                <nme>OnDemand_Test</nme>
                <App sr="con0" ve="2">
                  <pkg0>org.jellyfin.mobile</pkg0>
                  <pkg1>io.homeassistant.companion.android</pkg1>
                </App>
                <State sr="con1" ve="2">
                  <code>160</code><pin>true</pin>
                  <Str sr="arg0" ve="3">HomeNet*</Str>
                </State>
              </Profile>
              <Task sr="task203" ve="2">
                <id>203</id><nme>Connect</nme>
                <Action sr="act0" ve="7">
                  <code>877</code>
                  <Str sr="arg0" ve="3">com.tailscale.ipn.CONNECT_VPN</Str>
                  <Str sr="arg7" ve="3">com.tailscale.ipn</Str>
                  <Str sr="arg8" ve="3">com.tailscale.ipn.IPNReceiver</Str>
                  <Int sr="arg9" val="0"/>
                </Action>
              </Task>
              <Task sr="task204" ve="2">
                <id>204</id><nme>Disconnect</nme>
                <Action sr="act0" ve="7">
                  <code>30</code><Int sr="arg0" val="0"/><Int sr="arg1" val="120"/><Int sr="arg2" val="0"/>
                </Action>
                <Action sr="act1" ve="7">
                  <code>877</code>
                  <Str sr="arg0" ve="3">com.tailscale.ipn.DISCONNECT_VPN</Str>
                  <Str sr="arg7" ve="3">com.tailscale.ipn</Str>
                  <Str sr="arg8" ve="3">com.tailscale.ipn.IPNReceiver</Str>
                  <Int sr="arg9" val="0"/>
                </Action>
              </Task>
            </AutomationData>
        """.trimIndent()

        val rules = AutomationXmlCodec.importXml(sample).getOrThrow()
        assertEquals(1, rules.size)
        val rule = rules.single()
        assertEquals("OnDemand_Test", rule.name)
        assertEquals(120, rule.cooldownSeconds)
        assertEquals(2, rule.triggers.size)

        val appTrigger = rule.triggers.filterIsInstance<TriggerSpec.ForegroundApp>().single()
        assertEquals(listOf("org.jellyfin.mobile", "io.homeassistant.companion.android"), appTrigger.packages)

        val wifiTrigger = rule.triggers.filterIsInstance<TriggerSpec.WifiSsidState>().single()
        assertTrue(wifiTrigger.inverted)
        assertEquals("HomeNet*", wifiTrigger.ssidPattern)

        val enterIntent = rule.actions.filterIsInstance<ActionSpec.ExplicitBroadcastIntent>().single()
        assertEquals(IntentTargetKind.BROADCAST_RECEIVER, enterIntent.target)
        assertEquals("com.tailscale.ipn.CONNECT_VPN", enterIntent.action)
    }

    @Test
    fun exportsAndReimportsPresetCleanly() {
        val preset = SmartAutomationPresets.all("MyHome*").first()
        val xml = AutomationXmlCodec.exportXml(listOf(preset))
        assertTrue(xml.contains("<AutomationData"))
        assertTrue(xml.contains("com.tailscale.ipn.IPNReceiver"))

        val reimported = AutomationXmlCodec.importXml(xml).getOrThrow().single()
        assertEquals(preset.name, reimported.name)
        assertEquals(preset.cooldownSeconds, reimported.cooldownSeconds)
        assertEquals(IntentTargetKind.BROADCAST_RECEIVER, reimported.actions.filterIsInstance<ActionSpec.ExplicitBroadcastIntent>().single().target)
    }

    @Test
    fun roundTripsExtendedTaskerActionCodes() {
        val rule = AutomationRule(
            id = "tasker_full",
            name = "TaskerFull",
            triggers = listOf(TriggerSpec.WifiSsidState("Home*")),
            actions = listOf(
                ActionSpec.SetVariable("TMP", "1+2", isMath = true),
                ActionSpec.ClearVariable("OLD"),
                ActionSpec.HttpWebhookAction("https://example.com/hook", "POST", """{"a":1}"""),
                ActionSpec.TextToSpeechSpeak("Hallo %TMP", "de-DE"),
                ActionSpec.TorchToggle(true),
                ActionSpec.ClipboardWrite("copied"),
                ActionSpec.AppLaunchOrStop("com.example.app"),
                ActionSpec.NotificationAction(NotificationOpKind.CREATE, title = "Alert", text = "Body"),
                ActionSpec.ShellOrShizukuCommand("echo ok", ShellPrivilegeLevel.ROOT, "OUT"),
                ActionSpec.PerformSubTask("sub_1"),
                ActionSpec.DeviceControlAction(DeviceControlKind.BRIGHTNESS, "180"),
                ActionSpec.StopTask("end"),
            ),
        )
        val xml = AutomationXmlCodec.exportXml(listOf(rule))
        val parsed = AutomationXmlCodec.importXml(xml).getOrThrow().single()
        assertEquals(rule.actions.size, parsed.actions.size)
        assertTrue(parsed.actions[0] is ActionSpec.SetVariable)
        assertTrue(parsed.actions[2] is ActionSpec.HttpWebhookAction)
        assertTrue(parsed.actions[8] is ActionSpec.ShellOrShizukuCommand)
        assertEquals(ShellPrivilegeLevel.ROOT, (parsed.actions[8] as ActionSpec.ShellOrShizukuCommand).privilege)
        assertTrue(parsed.actions[11] is ActionSpec.StopTask)
    }
}
