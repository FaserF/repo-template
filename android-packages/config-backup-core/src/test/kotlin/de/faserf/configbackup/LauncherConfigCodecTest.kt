// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherConfigCodecTest {
    private fun sampleSections(): JSONObject = JSONObject()
        .put(
            "common",
            JSONObject()
                .put("ecosystem", JSONObject().put("haUrl", "https://ha.example.com").put("haToken", "secret-tok-123"))
                .put("locale", "de")
                .put("wallpaper", JSONObject().put("sourceMode", "seerr")),
        )
        .put(
            "phone",
            JSONObject()
                .put(
                    "workspace",
                    JSONObject()
                        .put("version", 5)
                        .put("pageCount", 3)
                        .put(
                            "items",
                            JSONArray()
                                .put(
                                    JSONObject()
                                        .put("id", "w1")
                                        .put("type", "smart_widget")
                                        .put("swid", "AT_A_GLANCE")
                                        .put("page", 0)
                                        .put("x", 0)
                                        .put("y", 0)
                                        .put("sx", 5)
                                        .put("sy", 1),
                                )
                                .put(
                                    JSONObject()
                                        .put("id", "w2")
                                        .put("type", "widget")
                                        .put("provider", "com.example/ClockWidget")
                                        .put("page", 2)
                                        .put("x", 0)
                                        .put("y", 0)
                                        .put("sx", 4)
                                        .put("sy", 1),
                                ),
                        )
                        .put("dock", JSONArray()),
                )
                .put("phonePrefs", JSONObject().put("gridColumns", 5).put("themedIcons", true)),
        )
        .put("plugins", JSONObject().put("enabledIds", JSONArray(listOf("ha-mail-hub-notify"))))

    @Test
    fun createsRedactedCanonicalDocWithDeterministicSha() {
        val docA = LauncherConfigCodec.create(
            platform = ConfigPlatform.ANDROID_PHONE,
            deviceId = "pixel-test",
            deviceName = "Pixel Test",
            appVersion = "1.0.0",
            sections = sampleSections(),
            exportedAtEpochMs = 1_000L,
        )
        val docB = LauncherConfigCodec.create(
            platform = ConfigPlatform.ANDROID_PHONE,
            deviceId = "pixel-test",
            deviceName = "Pixel Test",
            appVersion = "1.0.0",
            sections = sampleSections(),
            exportedAtEpochMs = 9_999L,
        )
        assertTrue(docA.meta.redactedSecrets)
        assertNull(docA.secrets)
        assertFalse(docA.sections.getJSONObject("common").getJSONObject("ecosystem").has("haToken"))
        assertEquals(docA.meta.contentSha256, docB.meta.contentSha256)

        val encoded = LauncherConfigCodec.encode(docA, pretty = true)
        val decoded = LauncherConfigCodec.decode(encoded)
        assertEquals(ConfigPlatform.ANDROID_PHONE, decoded.meta.platform)
        assertEquals(docA.meta.contentSha256, decoded.meta.contentSha256)
    }

    @Test
    fun encryptsAndDecryptsSecretsEnvelope() {
        val doc = LauncherConfigCodec.create(
            platform = ConfigPlatform.ANDROID_PHONE,
            deviceId = "pixel-test",
            deviceName = "Pixel Test",
            appVersion = "1.0.0",
            sections = sampleSections(),
            secretsPassphrase = "strong-test-passphrase",
        )
        assertNotNull(doc.secretsEnc)
        assertFalse(LauncherConfigCodec.encode(doc).contains("secret-tok-123"))
        val decrypted = SecretCrypto.decryptSecrets(doc.secretsEnc!!, "strong-test-passphrase")
        assertEquals("secret-tok-123", decrypted.getString("common.ecosystem.haToken"))
    }

    @Test
    fun preservesEnvPlaceholdersDuringSecretCheck() {
        val obj = JSONObject().put("haToken", "\${HASS_TOKEN}").put("haUrl", "https://ha.example.com")
        assertFalse(SecretCrypto.hasRawSecrets(obj))
    }

    @Test
    fun filtersSectionsAndComputesDiffSummary() {
        val doc = LauncherConfigCodec.create(
            platform = ConfigPlatform.ANDROID_PHONE,
            deviceId = "pixel-test",
            deviceName = "Pixel Test",
            appVersion = "1.0.0",
            sections = sampleSections(),
        )
        val layoutOnly = LauncherConfigCodec.filterSections(doc, setOf(ConfigSection.LAYOUT))
        assertTrue(layoutOnly.getJSONObject("phone").has("workspace"))
        assertFalse(layoutOnly.getJSONObject("phone").has("phonePrefs"))
        assertFalse(layoutOnly.has("plugins"))

        val diff = LauncherConfigDiff.summarize(doc)
        assertEquals(3, diff.phonePages)
        assertEquals(2, diff.phoneItems)
        assertEquals(1, diff.smartWidgets)
        assertEquals(1, diff.osWidgets)
        assertEquals(1, diff.pluginCount)
    }

    @Test
    fun migratesLegacyFlickV1Manifest() {
        val legacy = JSONObject()
            .put("format", "flick.backup")
            .put("version", 1)
            .put("settings", JSONObject().put("clock24", true))
            .put("wallpaper", JSONObject().put("dimAmount", 0.2))
            .put("assets", JSONArray())
            .put("notices", JSONArray())
        val migrated = LauncherConfigCodec.decode(legacy.toString())
        assertEquals(LauncherConfigMeta.FORMAT_V2, migrated.meta.format)
        assertEquals("flick.backup.v1", migrated.meta.legacyMigratedFrom)
        assertTrue(migrated.sections.getJSONObject("tv").getJSONObject("launcherSettings").getBoolean("clock24"))
    }
}
