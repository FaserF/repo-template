// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap

class FullBackupEnvelopeAndGistTest {
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val gists = ConcurrentHashMap<String, JSONObject>()
    private var pollCount = 0
    private var lastScope = ""
    private var lastCreatePublic: Boolean? = null

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        baseUrl = "http://127.0.0.1:${server.address.port}"
        server.createContext("/login/device/code") { ex ->
            val form = readBody(ex)
            lastScope = form.substringAfter("scope=", "").substringBefore("&")
            respond(ex, 200, JSONObject().put("device_code", "dc_1").put("user_code", "ABCD-1234").put("verification_uri", "https://github.com/login/device").put("expires_in", 900).put("interval", 1).toString())
        }
        server.createContext("/login/oauth/access_token") { ex ->
            pollCount += 1
            if (pollCount == 1) {
                respond(ex, 200, JSONObject().put("error", "authorization_pending").toString())
            } else {
                respond(ex, 200, JSONObject().put("access_token", "gho_test_token").toString())
            }
        }
        server.createContext("/user") { ex ->
            respond(ex, 200, JSONObject().put("login", "octocat").toString())
        }
        server.createContext("/gists") { ex ->
            handleGists(ex)
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    private fun handleGists(ex: HttpExchange) {
        val path = ex.requestURI.path
        val method = ex.requestMethod
        when {
            path == "/gists" && method == "GET" -> {
                val arr = JSONArray()
                gists.values.forEach(arr::put)
                respond(ex, 200, arr.toString())
            }
            path == "/gists" && method == "POST" -> {
                val body = JSONObject(readBody(ex))
                lastCreatePublic = body.optBoolean("public", true)
                val id = "gist_123"
                val gist = JSONObject()
                    .put("id", id)
                    .put("html_url", "https://gist.github.com/octocat/$id")
                    .put("public", body.optBoolean("public"))
                    .put("description", body.optString("description"))
                    .put("files", normalizeFiles(body.optJSONObject("files")))
                gists[id] = gist
                respond(ex, 201, gist.toString())
            }
            path.startsWith("/gists/") && method == "GET" -> {
                val id = path.removePrefix("/gists/")
                val gist = gists[id]
                if (gist == null) respond(ex, 404, """{"message":"Not Found"}""")
                else respond(ex, 200, gist.toString())
            }
            path.startsWith("/gists/") && method == "PATCH" -> {
                val id = path.removePrefix("/gists/")
                val existing = gists[id] ?: run {
                    respond(ex, 404, """{"message":"Not Found"}""")
                    return
                }
                val body = JSONObject(readBody(ex))
                val mergedFiles = JSONObject(existing.getJSONObject("files").toString())
                val incoming = normalizeFiles(body.optJSONObject("files"))
                val keys = incoming.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    mergedFiles.put(k, incoming.getJSONObject(k))
                }
                existing.put("files", mergedFiles)
                respond(ex, 200, existing.toString())
            }
            else -> respond(ex, 404, """{"message":"Unknown route"}""")
        }
    }

    private fun normalizeFiles(raw: JSONObject?): JSONObject {
        val out = JSONObject()
        if (raw == null) return out
        val keys = raw.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val entry = raw.optJSONObject(k) ?: continue
            out.put(k, JSONObject().put("filename", k).put("content", entry.optString("content")).put("truncated", false))
        }
        return out
    }

    private fun readBody(ex: HttpExchange): String =
        ex.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun respond(ex: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    @Test
    fun fullPayloadEncryptsAllSecretsAndScrubsWhenUnencrypted() {
        val sections = JSONObject().put(
            "common",
            JSONObject().put(
                "ecosystem",
                JSONObject()
                    .put("haUrl", "https://ha.example.com")
                    .put("haToken", "super-secret-ha-token")
                    .put("jellyfinApiKey", "jf-secret-999"),
            ),
        )
        val docWithSecrets = LauncherConfigCodec.create(
            platform = ConfigPlatform.ANDROID_PHONE,
            deviceId = "pixel-9",
            deviceName = "Pixel 9",
            appVersion = "1.0.0",
            sections = sections,
            includePlaintextSecrets = true,
        )
        val env = FullBackupEnvelopeCodec.encryptDocument(docWithSecrets, "correct-horse-9", iterations = 100_000)
        val wire = env.toJson().toString()
        assertTrue(env.encrypted)
        assertTrue(env.containsSecrets)
        assertFalse(wire.contains("super-secret-ha-token"))
        assertFalse(wire.contains("jf-secret-999"))

        val locked = FullBackupEnvelopeCodec.decodeAny(wire, null)
        assertTrue(locked is DecodedBackupPayload.LockedEncrypted)

        val unlocked = FullBackupEnvelopeCodec.decodeAny(wire, "correct-horse-9")
        assertTrue(unlocked is DecodedBackupPayload.Decrypted)
        val restoredEco = (unlocked as DecodedBackupPayload.Decrypted).document.sections
            .getJSONObject("common").getJSONObject("ecosystem")
        assertEquals("super-secret-ha-token", restoredEco.getString("haToken"))
        assertEquals("jf-secret-999", restoredEco.getString("jellyfinApiKey"))

        assertThrows(Exception::class.java) { FullBackupEnvelopeCodec.decryptDocument(env, "wrong-password") }
        assertThrows(IllegalArgumentException::class.java) { FullBackupEnvelopeCodec.encryptDocument(docWithSecrets, "short") }

        val scrubbed = LauncherConfigCodec.create(
            platform = ConfigPlatform.ANDROID_PHONE,
            deviceId = "pixel-9",
            deviceName = "Pixel 9",
            appVersion = "1.0.0",
            sections = sections,
            includePlaintextSecrets = false,
        )
        val scrubbedJson = LauncherConfigCodec.encode(scrubbed)
        assertTrue(scrubbed.meta.redactedSecrets)
        assertFalse(SecretCrypto.hasRawSecrets(scrubbed.sections))
        assertFalse(scrubbedJson.contains("super-secret-ha-token"))
        assertFalse(scrubbedJson.contains("jf-secret-999"))
    }

    @Test
    fun gistClientRunsDeviceFlowAndPreservesMultipleDevicesInSecretGist() {
        val client = GitHubGistBackupClient(githubBaseUrl = baseUrl, apiBaseUrl = baseUrl)
        val start = client.startDeviceFlow().getOrThrow()
        assertEquals("gist", lastScope)
        assertEquals("ABCD-1234", start.userCode)

        val pending = client.pollDeviceFlow(start.deviceCode).getOrThrow()
        assertEquals("authorization_pending", pending.status)

        val auth = client.pollDeviceFlow(start.deviceCode).getOrThrow()
        assertEquals("authorized", auth.status)
        assertEquals("gho_test_token", auth.accessToken)
        assertEquals("octocat", auth.userLogin)

        val token = auth.accessToken!!
        val up1 = client.uploadDeviceBackup(token, "tv-living", ConfigPlatform.ANDROID_TV, """{"v":1}""", true, "sha1").getOrThrow()
        assertEquals(false, lastCreatePublic)
        assertEquals("cevlon-backup-tv-living.json", up1.fileName)

        val up2 = client.uploadDeviceBackup(token, "pixel-9", ConfigPlatform.ANDROID_PHONE, """{"v":2}""", false, "sha2").getOrThrow()
        assertEquals(up1.gistId, up2.gistId)

        val devices = client.listDeviceBackups(token).getOrThrow()
        assertEquals(2, devices.size)
        assertEquals("""{"v":1}""", client.downloadDeviceBackup(token, "cevlon-backup-tv-living.json").getOrThrow())
        assertEquals("""{"v":2}""", client.downloadDeviceBackup(token, "cevlon-backup-pixel-9.json").getOrThrow())
    }
}
