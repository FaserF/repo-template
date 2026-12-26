// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.security.MessageDigest

class LauncherConfigBundleTest {
    @Test
    fun writesAndReadsJsonAndZipBundles() {
        val tmpDir = Files.createTempDirectory("cfg-bundle-test").toFile()
        try {
            val payload = "fake-png-content".toByteArray(Charsets.UTF_8)
            val sha = MessageDigest.getInstance("SHA-256").digest(payload)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val imgFile = tmpDir.resolve(sha).apply { writeBytes(payload) }

            val doc = LauncherConfigCodec.create(
                platform = ConfigPlatform.ANDROID_TV,
                deviceId = "living-room-tv",
                deviceName = "Living Room TV",
                appVersion = "1.2.3",
                sections = JSONObject().put("common", JSONObject().put("locale", "de")),
                assets = listOf(sha),
            )

            val jsonOut = ByteArrayOutputStream()
            LauncherConfigBundle.writeJson(jsonOut, doc)
            val jsonRead = LauncherConfigBundle.read(jsonOut.toByteArray())
            assertEquals("json", jsonRead.sourceFormat)
            assertEquals(doc.meta.contentSha256, jsonRead.document.meta.contentSha256)

            val zipOut = ByteArrayOutputStream()
            LauncherConfigBundle.writeZip(zipOut, doc, mapOf(sha to imgFile))
            val staging = tmpDir.resolve("staging")
            val zipRead = LauncherConfigBundle.read(zipOut.toByteArray(), staging)
            assertEquals("zip", zipRead.sourceFormat)
            assertEquals(1, zipRead.mediaFiles.size)
            assertTrue(zipRead.mediaFiles[sha]!!.readBytes().contentEquals(payload))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
