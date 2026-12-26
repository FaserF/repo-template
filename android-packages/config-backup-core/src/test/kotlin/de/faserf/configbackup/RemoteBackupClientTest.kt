// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RemoteBackupClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: RemoteBackupClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = RemoteBackupClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun uploadsAndChecksLatestMetaAndUnchanged() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"unchanged":false,"backup":{"backup_id":"latest","device_id":"pixel10","platform":"android_phone","created_at":100,"last_checked_at":100,"size_bytes":42,"sha256":"abc","content_sha256":"def","format":"json","app_version":"1.0","note":"auto","auto":true}}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"unchanged":true,"backup":{"backup_id":"latest","device_id":"pixel10","platform":"android_phone","created_at":100,"last_checked_at":200,"size_bytes":42,"sha256":"abc","content_sha256":"def","format":"json","app_version":"1.0","note":"auto","auto":true}}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"backup":{"backup_id":"latest","device_id":"pixel10","platform":"android_phone","created_at":100,"last_checked_at":200,"size_bytes":42,"sha256":"abc","content_sha256":"def","format":"json","app_version":"1.0","note":"auto","auto":true}}""",
            ),
        )

        val base = server.url("").toString().trimEnd('/')
        val first = client.uploadLatest(base, "tok", "pixel10", ConfigPlatform.ANDROID_PHONE, "1.0", "{}".toByteArray(), false, "def").getOrThrow()
        assertFalse(first.unchanged)
        assertEquals("android_phone", first.backup.platform)

        val second = client.uploadLatest(base, "tok", "pixel10", ConfigPlatform.ANDROID_PHONE, "1.0", "{}".toByteArray(), false, "def").getOrThrow()
        assertTrue(second.unchanged)

        val meta = client.fetchLatestMeta(base, "tok", "pixel10").getOrThrow()
        assertNotNull(meta)
        assertEquals("def", meta!!.contentSha256)
    }
}
