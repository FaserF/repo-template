// SPDX-License-Identifier: MIT
package de.faserf.issuereporter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

class IssueReporterCoreTest {
    @Test
    fun redactsSensitiveTokensHostsIpsEmailsAndPaths() {
        val raw = buildString {
            appendLine("Bearer eyJhbGciOiJSUzI1NiJ9.eyJpc3MiOiIxMjM0NTY3OCJ9.abcdefghijklmno")
            appendLine("token=ghp_1234567890abcdefghij1234567890")
            appendLine("api_key=sk-1234567890abcdefghij1234")
            appendLine("host=node.tailnet.example.com 100.64.0.42 192.168.1.10 10.0.0.5")
            appendLine("user=alice@example.org /Users/alice/app C:\\Users\\alice\\app")
            appendLine("-----BEGIN PRIVATE KEY-----\nSECRET\n-----END PRIVATE KEY-----")
        }
        val scrubbed = IssueRedactorAndDedup.redact(raw)
        assertFalse(scrubbed.contains("ghp_123456"))
        assertFalse(scrubbed.contains("sk-123456"))
        assertFalse(scrubbed.contains("node.tailnet.example.com"))
        assertFalse(scrubbed.contains("100.64.0.42"))
        assertFalse(scrubbed.contains("192.168.1.10"))
        assertFalse(scrubbed.contains("10.0.0.5"))
        assertFalse(scrubbed.contains("alice@example.org"))
        assertFalse(scrubbed.contains("/Users/alice"))
        assertFalse(scrubbed.contains("C:\\Users\\alice"))
        assertFalse(scrubbed.contains("BEGIN PRIVATE KEY"))
        val (clean, leaks) = IssueRedactorAndDedup.verifyNoLeaks("Title", scrubbed)
        assertTrue("Unexpected leaks: $leaks", clean)
    }

    @Test
    fun leakGuardDetectsUnredactedSecrets() {
        val (clean, leaks) = IssueRedactorAndDedup.verifyNoLeaks(
            "Crash on host.ts.net",
            "Contact bob@example.org with 100.64.1.2",
        )
        assertFalse(clean)
        assertTrue(leaks.contains("private_domain"))
        assertTrue(leaks.contains("email"))
        assertTrue(leaks.contains("tailscale_ip"))
    }

    @Test
    fun noiseFilterIgnoresTransientErrorsButKeepsCrashes() {
        val noise = IssueEvent(IssueSeverity.ERROR, "net", "java.net.SocketTimeoutException: timed out")
        val cancel = IssueEvent(IssueSeverity.UI_BUG, "ui", "JobCancellationException during load")
        val crash = IssueEvent(IssueSeverity.CRASH, "net", "SocketTimeoutException uncaught")
        assertTrue(IssueRedactorAndDedup.isNoise(noise))
        assertTrue(IssueRedactorAndDedup.isNoise(cancel))
        assertFalse(IssueRedactorAndDedup.isNoise(crash))
    }

    @Test
    fun fingerprintIsStableAcrossVolatileTokens() {
        val fp1 = IssueRedactorAndDedup.fingerprint(
            "HomeScreen",
            "Failed at 2026-12-25T01:02:03Z obj@0x1a2b3c4d id=550e8400-e29b-41d4-a716-446655440000",
            "at HomeScreen.kt:42",
        )
        val fp2 = IssueRedactorAndDedup.fingerprint(
            "HomeScreen",
            "Failed at 2026-12-26T10:11:12Z obj@0xdeadbeef id=123e4567-e89b-12d3-a456-426614174000",
            "at HomeScreen.kt:99",
        )
        assertEquals(fp1, fp2)
        assertEquals(16, fp1.length)
    }

    @Test
    fun signsValidRs256JwtFromFreshRsaKey() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val pair = kpg.generateKeyPair()
        val pem = buildString {
            appendLine("-----BEGIN PRIVATE KEY-----")
            appendLine(Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(pair.private.encoded))
            appendLine("-----END PRIVATE KEY-----")
        }
        val jwt = GitHubAppJwtSigner.createAppJwt("12345", pem, nowEpochSeconds = 1_700_000_000L)
        val parts = jwt.split(".")
        assertEquals(3, parts.size)
        val payload = String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
        assertTrue(payload.contains("\"iss\":\"12345\""))
        assertTrue(payload.contains("\"iat\":1699999940"))
        assertTrue(payload.contains("\"exp\":1700000540"))

        val verifier = Signature.getInstance("SHA256withRSA").apply {
            initVerify(pair.public)
            update("${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII))
        }
        assertTrue(verifier.verify(Base64.getUrlDecoder().decode(parts[2])))
    }

    @Test
    fun previewSubmitDedupAndRateLimitFlow() {
        var now = 1_000_000L
        var sentCount = 0
        val fakeTransport = object : IssueReporterTransport {
            override fun submit(config: IssueReporterConfig, draft: IssueDraft): IssueSubmitResult {
                sentCount++
                return IssueSubmitResult(IssueSubmitStatus.SUBMITTED, "ok", "https://example.invalid/$sentCount", sentCount, draft.fingerprint)
            }
        }
        val reporter = AndroidIssueReporter(IssueReporterStore(InMemoryIssueReporterPrefs()), fakeTransport) { now }
        val ev = IssueEvent(IssueSeverity.UI_BUG, "MainActivity", "NullPointerException rendering card")

        assertEquals(IssueSubmitStatus.DISABLED, reporter.submitEvent(ev).status)

        reporter.updateConfig(IssueReporterConfig(enabled = true, mode = IssueReportMode.PREVIEW))
        val preview = reporter.submitEvent(ev)
        assertEquals(IssueSubmitStatus.PREVIEW, preview.status)
        assertNotNull(preview.draft)
        assertEquals(1, reporter.listDrafts().size)
        assertEquals(IssueSubmitStatus.DEDUPLICATED, reporter.submitEvent(ev).status)

        val submitted = reporter.submitDraft(preview.draft!!.id)
        assertEquals(IssueSubmitStatus.SUBMITTED, submitted.status)
        assertEquals(0, reporter.listDrafts().size)
        assertEquals(1, sentCount)

        reporter.updateConfig(IssueReporterConfig(enabled = true, mode = IssueReportMode.AUTO_SUBMIT, maxPerHour = 2, dedupWindowSeconds = 0L))
        assertEquals(IssueSubmitStatus.SUBMITTED, reporter.submitEvent(IssueEvent(IssueSeverity.ERROR, "A", "err1")).status)
        assertEquals(IssueSubmitStatus.SUBMITTED, reporter.submitEvent(IssueEvent(IssueSeverity.ERROR, "B", "err2")).status)
        assertEquals(IssueSubmitStatus.RATE_LIMITED, reporter.submitEvent(IssueEvent(IssueSeverity.ERROR, "C", "err3")).status)
        now += 3_700_000L
        assertEquals(IssueSubmitStatus.SUBMITTED, reporter.submitEvent(IssueEvent(IssueSeverity.ERROR, "D", "err4")).status)
    }

    @Test
    fun reportsAnomaliesAndFetchesOpenIssuesViaTransport() {
        val fakeTransport = object : IssueReporterTransport {
            override fun submit(config: IssueReporterConfig, draft: IssueDraft): IssueSubmitResult =
                IssueSubmitResult(IssueSubmitStatus.SUBMITTED, "ok", "https://example.invalid/1", 1, draft.fingerprint)

            override fun fetchOpenIssues(config: IssueReporterConfig, limit: Int): OpenIssuesResult =
                OpenIssuesResult(
                    ok = true,
                    issues = listOf(OpenGitHubIssue(number = 7, title = "Empty notification", htmlUrl = "https://example.invalid/7")),
                )
        }
        val reporter = AndroidIssueReporter(IssueReporterStore(InMemoryIssueReporterPrefs()), fakeTransport)
        assertEquals("Cevlon", reporter.getConfig().appName)
        reporter.updateConfig(IssueReporterConfig(enabled = true, mode = IssueReportMode.AUTO_SUBMIT))
        val anomaly = reporter.reportAnomaly("empty_live_notification", "NotificationListener", "Blank summary")
        assertEquals(IssueSubmitStatus.SUBMITTED, anomaly.status)
        val open = reporter.fetchOpenIssues(10)
        assertTrue(open.ok)
        assertEquals(1, open.issues.size)
        assertEquals(7, open.issues[0].number)
    }
}
