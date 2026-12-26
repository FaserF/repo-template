// SPDX-License-Identifier: MIT
package de.faserf.switchcraft

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

class SwitchCraftCoreTest {
    @Test
    fun relayCodecHandlesCanonicalAndLegacyPayloads() {
        val detLegacy = SwitchCraftRelayCodec.parseDetection(JSONObject().put("target", "HKCU\\Software\\Demo"))
        assertTrue(detLegacy is RelayDetectionSpec.Registry)
        assertEquals("HKCU", (detLegacy as RelayDetectionSpec.Registry).hive)
        assertEquals("Software\\Demo", detLegacy.keyPath)

        val detPs = SwitchCraftRelayCodec.parseDetection(JSONObject().put("type", "powershell").put("script", "Write-Output ok"))
        assertTrue(detPs is RelayDetectionSpec.PowerShell)

        val signLegacy = SwitchCraftRelayCodec.parseSign(JSONObject().put("file_path", "C:\\app.ps1").put("cert_thumbprint", "AABB"))
        assertEquals("C:\\app.ps1", signLegacy?.scriptPath)

        val wgLegacy = SwitchCraftRelayCodec.parseWingetInstall(JSONObject().put("package_id", "7zip.7zip"))
        assertEquals("7zip.7zip", wgLegacy?.id)

        val valLegacy = SwitchCraftRelayCodec.parseWingetValidate(JSONObject().put("manifest_path", "C:\\manifests"))
        assertEquals("C:\\manifests", valLegacy?.manifestDir)

        val bfLegacy = SwitchCraftRelayCodec.parseBruteForce(JSONObject().put("file_path", "C:\\setup.exe"))
        assertEquals("C:\\setup.exe", bfLegacy?.executablePath)

        val sapCreate = SwitchCraftRelayCodec.parseSap(
            JSONObject()
                .put("command", "create")
                .put("source_server_dir", "C:\\SapServer")
                .put("output_path", "C:\\out.exe")
                .put("packages", JSONArray().put("SAPGUI")),
        )
        assertTrue(sapCreate is RelaySapSpec.CreateSfu)

        assertFalse(SwitchCraftRelayCodec.unwrapRelaySuccess(JSONObject().put("ok", true).put("result", JSONObject().put("ok", false))))
        assertTrue(SwitchCraftRelayCodec.unwrapRelaySuccess(JSONObject().put("ok", true).put("result", JSONObject().put("ok", true))))
    }

    @Test
    fun peHeaderInspectorDetectsArchitectureFrameworkAndVersion() {
        val data = ByteArray(512)
        data[0] = 'M'.code.toByte()
        data[1] = 'Z'.code.toByte()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x3C, 0x80)
        data[0x80] = 'P'.code.toByte()
        data[0x81] = 'E'.code.toByte()
        buf.putShort(0x84, 0x8664.toShort())
        val marker = "Inno Setup".toByteArray(StandardCharsets.ISO_8859_1)
        System.arraycopy(marker, 0, data, 0x120, marker.size)
        val verEntry = "FileVersion\u0000\u0000\u00002.4.1.0\u0000".toByteArray(StandardCharsets.UTF_16LE)
        System.arraycopy(verEntry, 0, data, 0x140, verEntry.size)

        val insp = PeAndMsiBinaryHeaderInspector.inspectBytes("C:\\demo.exe", "demo.exe", data)
        assertEquals("pe", insp.format)
        assertEquals("x64", insp.architecture)
        assertEquals("Inno Setup", insp.installerFramework)
        assertEquals("2.4.1.0", insp.fileVersion)
        assertFalse(insp.isCorrupted)
    }

    @Test
    fun installerLinkClassifierClassifiesFilesUrlsAndWinget() {
        val fileHit = InstallerLinkClassifier.classifyFile("7z2409-x64.exe", "application/octet-stream")
        assertNotNull(fileHit)
        assertEquals(InstallerShareKind.BINARY_FILE, fileHit?.kind)

        val urlHit = InstallerLinkClassifier.classifyText("https://example.org/releases/app-setup.msi")
        assertEquals(InstallerShareKind.INSTALLER_URL, urlHit?.kind)
        assertEquals("app-setup.msi", urlHit?.fileName)

        val wgHit = InstallerLinkClassifier.classifyText("winget install --id 7zip.7zip -e")
        assertEquals(InstallerShareKind.WINGET_PACKAGE, wgHit?.kind)
        assertEquals("7zip.7zip", wgHit?.wingetId)
    }
}
