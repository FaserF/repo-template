// SPDX-License-Identifier: MIT
package de.faserf.plugin.sync

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class PluginFleetSyncEngineTest {
    private val engine = PluginFleetSyncEngine()

    @Test
    fun `semver comparison handles stable, pre-release, and leading v`() {
        assertTrue(SemVer.compare("v1.2.0", "1.1.9") > 0)
        assertTrue(SemVer.compare("2.0.0", "2.0.0-rc.1") > 0)
        assertTrue(SemVer.compare("2.0.0-beta.2", "2.0.0-beta.10") < 0)
        assertEquals(0, SemVer.compare("1.0.0", "v1.0.0"))
    }

    @Test
    fun `highest semver wins and auto-upgrades when no new domains requested`() {
        val local = PluginSyncLedger(
            records = mapOf(
                "news" to PluginSyncRecord(
                    slug = "news",
                    kind = PluginSyncKind.GITHUB,
                    version = "1.0.0",
                    approvedDomains = setOf("api.news.example"),
                    updatedAtEpochMs = 200L,
                ),
            ),
        )
        val remote = PluginSyncLedger(
            records = mapOf(
                "news" to PluginSyncRecord(
                    slug = "news",
                    kind = PluginSyncKind.GITHUB,
                    version = "1.1.0",
                    approvedDomains = setOf("api.news.example"),
                    requestedDomains = setOf("api.news.example"),
                    updatedAtEpochMs = 100L, // Older timestamp, but HIGHER SemVer must still win
                ),
            ),
        )
        val decision = engine.reconcile(local, remote).single()
        assertEquals(SyncActionType.UPGRADE_FROM_REMOTE, decision.action)
        assertEquals("1.1.0", decision.targetRecord?.version)
    }

    @Test
    fun `escalates once on new domains and auto-applies when fleet approval token granted`() {
        val local = PluginSyncLedger(
            records = mapOf(
                "weather" to PluginSyncRecord(
                    slug = "weather",
                    kind = PluginSyncKind.AI_BUNDLE,
                    version = "1.0.0",
                    approvedDomains = setOf("api.weather.example"),
                    updatedAtEpochMs = 100L,
                ),
            ),
        )
        val remoteUnapproved = PluginSyncLedger(
            records = mapOf(
                "weather" to PluginSyncRecord(
                    slug = "weather",
                    kind = PluginSyncKind.AI_BUNDLE,
                    version = "2.0.0",
                    approvedDomains = setOf("api.weather.example"),
                    requestedDomains = setOf("api.weather.example", "cdn.radar.example"),
                    updatedAtEpochMs = 200L,
                ),
            ),
        )
        val escalate = engine.reconcile(local, remoteUnapproved).single()
        assertEquals(SyncActionType.AWAIT_PERMISSION_APPROVAL, escalate.action)
        assertEquals(setOf("cdn.radar.example"), escalate.addedDomains)

        val remoteApproved = PluginSyncLedger(
            records = mapOf(
                "weather" to remoteUnapproved.records.getValue("weather").copy(
                    approvedDomains = setOf("api.weather.example", "cdn.radar.example"),
                    permissionApprovalToken = "appr-tok-99",
                    updatedAtEpochMs = 300L,
                ),
            ),
        )
        val autoApprove = engine.reconcile(local, remoteApproved).single()
        assertEquals(SyncActionType.UPGRADE_FROM_REMOTE, autoApprove.action)
        assertEquals("appr-tok-99", autoApprove.targetRecord?.permissionApprovalToken)
        assertTrue(autoApprove.targetRecord!!.approvedDomains.contains("cdn.radar.example"))

        // Same version approval propagation from local to remote
        val remoteSameVer = PluginSyncLedger(
            records = mapOf(
                "weather" to local.records.getValue("weather").copy(version = "2.0.0"),
            ),
        )
        val localSameVerApproved = PluginSyncLedger(
            records = mapOf(
                "weather" to remoteApproved.records.getValue("weather"),
            ),
        )
        val propagate = engine.reconcile(localSameVerApproved, remoteSameVer).single()
        assertEquals(SyncActionType.PUSH_LOCAL, propagate.action)
    }

    @Test
    fun `tombstone uninstall propagation and reinstall after uninstall`() {
        val installedOld = PluginSyncRecord(
            slug = "podcast",
            kind = PluginSyncKind.AUDIO_EXTENSION,
            version = "1.2.0",
            installed = true,
            updatedAtEpochMs = 1_000L,
        )
        val tombstoneNew = installedOld.copy(
            installed = false,
            updatedAtEpochMs = 2_000L,
            deletedAtEpochMs = 2_000L,
        )
        val uninstallDecision = engine.reconcile(
            PluginSyncLedger(records = mapOf("podcast" to installedOld)),
            PluginSyncLedger(records = mapOf("podcast" to tombstoneNew)),
        ).single()
        assertEquals(SyncActionType.UNINSTALL_FROM_REMOTE, uninstallDecision.action)

        // Reinstall after uninstall (remote install timestamp > local tombstone timestamp)
        val reinstalledNewer = installedOld.copy(
            installed = true,
            updatedAtEpochMs = 3_000L,
            deletedAtEpochMs = null,
        )
        val reinstallDecision = engine.reconcile(
            PluginSyncLedger(records = mapOf("podcast" to tombstoneNew)),
            PluginSyncLedger(records = mapOf("podcast" to reinstalledNewer)),
        ).single()
        assertEquals(SyncActionType.INSTALL_FROM_REMOTE, reinstallDecision.action)
    }

    @Test
    fun `secret crypto roundtrips and rejects tampering or wrong slug`() {
        val secrets = mapOf("api_key" to "super-secret-value", "webhook" to "https://hooks.example/abc")
        val compact = PluginSecretCrypto.encryptCompact("launcher-token-123", "jellyfin", secrets)
        val decrypted = PluginSecretCrypto.decryptCompact("launcher-token-123", "jellyfin", compact)
        assertEquals(secrets, decrypted)

        // Wrong slug must fail GCM authentication
        val wrongSlug = runCatching {
            PluginSecretCrypto.decryptCompact("launcher-token-123", "other-plugin", compact)
        }
        assertTrue(wrongSlug.exceptionOrNull() is AEADBadTagException)

        // Wrong token must fail GCM authentication
        val wrongToken = runCatching {
            PluginSecretCrypto.decryptCompact("wrong-token", "jellyfin", compact)
        }
        assertTrue(wrongToken.exceptionOrNull() is AEADBadTagException)

        // Tampered ciphertext must fail GCM authentication
        val blob = EncryptedSecretBlob.fromCompactString(compact)
        val mutatedChar = if (blob.ciphertextBase64.first() == 'A') 'B' else 'A'
        val tampered = blob.copy(ciphertextBase64 = mutatedChar + blob.ciphertextBase64.drop(1))
        val tamperedRes = runCatching {
            PluginSecretCrypto.decrypt("launcher-token-123", "jellyfin", tampered)
        }
        assertTrue(tamperedRes.exceptionOrNull() is AEADBadTagException)
    }

    @Test
    fun `http sync client fetches and pushes ledger with bearer auth`() = runTest {
        val server = MockWebServer()
        val ledger = PluginSyncLedger(
            updatedAtEpochMs = 5_000L,
            records = mapOf(
                "builtin-media" to PluginSyncRecord(
                    slug = "builtin-media",
                    kind = PluginSyncKind.BUILTIN,
                    version = "1.0.0",
                    updatedAtEpochMs = 5_000L,
                ),
            ),
        )
        server.enqueue(MockResponse().setBody(ledger.toJson().toString()))
        server.enqueue(MockResponse().setBody(ledger.toJson().toString()))
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val fetched = engine.fetchRemoteLedger(base, "tok-abc").getOrThrow()
            assertEquals("1.0.0", fetched.records["builtin-media"]?.version)
            val getReq = server.takeRequest()
            assertEquals(PluginFleetSyncEngine.SYNC_PATH, getReq.path)
            assertEquals("Bearer tok-abc", getReq.getHeader("Authorization"))

            val pushed = engine.pushLedger(base, "tok-abc", ledger).getOrThrow()
            assertEquals(1, pushed.records.size)
            val postReq = server.takeRequest()
            assertEquals("POST", postReq.method)
            assertEquals("Bearer tok-abc", postReq.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }
}
