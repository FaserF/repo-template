// SPDX-License-Identifier: MIT
package de.faserf.tvremote

import de.faserf.tvremote.tweaks.TclAudioOutput
import de.faserf.tvremote.tweaks.TclSettingsSection
import de.faserf.tvremote.tweaks.TclTvController
import de.faserf.tvremote.tweaks.TclTvState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TclTvControllerTest {
    @Test
    fun mapsVerifiedTclAudioOutputBitmasks() {
        assertEquals(TclAudioOutput.AUTO, TclAudioOutput.fromVendorValue(1))
        assertEquals(TclAudioOutput.SPEAKER, TclAudioOutput.fromVendorValue(2))
        assertEquals(TclAudioOutput.BLUETOOTH, TclAudioOutput.fromVendorValue(4))
        assertEquals(TclAudioOutput.SPEAKER_AND_BLUETOOTH, TclAudioOutput.fromVendorValue(6))
        assertEquals(TclAudioOutput.HEADPHONE, TclAudioOutput.fromVendorValue(8))
        assertEquals(TclAudioOutput.SPEAKER_AND_HEADPHONE, TclAudioOutput.fromVendorValue(10))
        assertEquals(TclAudioOutput.HDMI_ARC, TclAudioOutput.fromVendorValue(16))
        assertEquals(TclAudioOutput.SPDIF, TclAudioOutput.fromVendorValue(32))
        assertNull(TclAudioOutput.fromVendorValue(99))
    }

    @Test
    fun resolvesAliasesAndRejectsUnknownOutput() {
        assertEquals(TclAudioOutput.HDMI_ARC, TclAudioOutput.fromKey("earc"))
        assertEquals(TclAudioOutput.HDMI_ARC, TclAudioOutput.fromKey("arc"))
        assertEquals(TclAudioOutput.SPDIF, TclAudioOutput.fromKey("optical"))
        assertEquals(TclAudioOutput.SPEAKER_AND_HEADPHONE, TclAudioOutput.fromKey("10"))
        assertEquals(TclAudioOutput.BLUETOOTH, TclAudioOutput.fromKey("bt"))
        assertNull(TclAudioOutput.fromKey("speaker; rm -rf /"))
    }

    @Test
    fun buildsSafeCommandsForAudioOutputAudioOnlyAndSettings() {
        assertEquals(
            "settings put global tcl_device_out_type 16",
            TclTvController.buildSetAudioOutputCommand(TclAudioOutput.HDMI_ARC),
        )
        assertEquals(
            "cmd display set-brightness 0 && settings put system screen_brightness 0",
            TclTvController.buildSetAudioOnlyCommand(enabled = true),
        )
        val restoreCmd = TclTvController.buildSetAudioOnlyCommand(enabled = false, restoreBrightness = 0.5f)
        assertTrue(restoreCmd.contains("cmd display set-brightness 0.5"))
        assertTrue(restoreCmd.contains("screen_brightness 127"))

        val openCmd = TclTvController.buildOpenSettingsCommand(TclSettingsSection.PICTURE)
        assertTrue(openCmd.contains("com.tcl.settings/com.tcl.settings.PictureActivity"))
    }

    @Test
    fun parsesTclStateSnapshotCorrectly() {
        val raw = """
            MFR=TCL
            MODEL=Smart TV Pro
            OUT=10
            BRI=87
            PKGS=package:com.tcl.settings
        """.trimIndent()
        val state = TclTvController.parseStateOutput(raw)
        assertTrue(state.supported)
        assertEquals("TCL", state.manufacturer)
        assertEquals("Smart TV Pro", state.model)
        assertEquals("speaker_and_headphone", state.audioOutput)
        assertEquals(10, state.audioOutputValue)
        assertFalse(state.audioOnly)
        assertTrue(state.panelOn)
        assertEquals(TclTvState.MODE_NONE, state.audioOnlyMode)

        val dimRaw = raw.replace("BRI=87", "BRI=0")
        val dimState = TclTvController.parseStateOutput(dimRaw)
        assertTrue(dimState.audioOnly)
        assertFalse(dimState.panelOn)
        assertEquals(TclTvState.MODE_BLACKOUT_OVERLAY, dimState.audioOnlyMode)
    }

    @Test
    fun detectsTclByManufacturerOrPackage() {
        assertTrue(TclTvController.isTclOutput("TCL"))
        assertTrue(TclTvController.isTclOutput("package:com.tcl.settings"))
        assertFalse(TclTvController.isTclOutput("Google\n"))
    }
}
