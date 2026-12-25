// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.vault

import de.faserf.network.FaserfHttpPool

import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.buildMediaBrowserAuthHeader
import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/**
 * Authenticated session returned by username/password or Quick Connect sign-in.
 */
data class MediaAuthSession(
    val userId: String,
    val userName: String,
    val accessToken: String,
    val serverId: String?,
)

/**
 * Public user summary returned by `/Users/Public`.
 */
data class PublicUserSummary(
    val id: String,
    val name: String,
    val hasPassword: Boolean,
    val primaryImageTag: String?,
)

/**
 * Quick Connect handshake state returned by Jellyfin `/QuickConnect/Initiate` and `/QuickConnect/Connect`.
 */
data class QuickConnectState(
    val secret: String,
    val code: String,
    val authenticated: Boolean,
)

/**
 * Salted SHA-256 PIN hashing and constant-time verification helper for local profile switching.
 */
object PinHasher {
    private val random = SecureRandom()
    private const val PREFIX = "sha256$"

    fun hashPin(pin: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        val digest = computeDigest(salt, pin)
        val enc = Base64.getEncoder()
        return "$PREFIX${enc.encodeToString(salt)}$${enc.encodeToString(digest)}"
    }

    fun verifyPin(pin: String, storedHash: String?): Boolean {
        if (storedHash.isNullOrBlank()) return false
        val parts = storedHash.removePrefix(PREFIX).split('$')
        if (parts.size != 2 || !storedHash.startsWith(PREFIX)) return false
        return try {
            val dec = Base64.getDecoder()
            val salt = dec.decode(parts[0])
            val expected = dec.decode(parts[1])
            val actual = computeDigest(salt, pin)
            MessageDigest.isEqual(expected, actual)
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun computeDigest(salt: ByteArray, pin: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        md.update(pin.toByteArray(Charsets.UTF_8))
        return md.digest()
    }
}

/**
 * Clean-room Jellyfin & Emby authentication client supporting password login,
 * Jellyfin Quick Connect, and `/Users/Public` listing.
 */
class MediaServerAuthClient(
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
    private val clientName: String = "FaserF Cinema",
    private val deviceName: String = "Client",
    private val clientVersion: String = "8.6.0",
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun listPublicUsers(
        baseUrl: String,
        deviceId: String = UUID.randomUUID().toString(),
    ): List<PublicUserSummary> = withContext(Dispatchers.IO) {
        val url = "${normalizeBaseUrl(baseUrl)}/Users/Public"
        val req = Request.Builder()
            .url(url)
            .header("X-Emby-Authorization", authHeader(deviceId))
            .header("Authorization", authHeader(deviceId))
            .get()
            .build()
        val body = executeForBody(req)
        val arr = JSONArray(body)
        arr.toObjectList().mapNotNull { obj ->
            val id = obj.optNonBlankString("Id") ?: return@mapNotNull null
            val name = obj.optNonBlankString("Name") ?: id
            PublicUserSummary(
                id = id,
                name = name,
                hasPassword = obj.optBoolOrNull("HasPassword") ?: true,
                primaryImageTag = obj.optNonBlankString("PrimaryImageTag"),
            )
        }
    }

    suspend fun authenticateByName(
        baseUrl: String,
        username: String,
        password: String,
        deviceId: String = UUID.randomUUID().toString(),
    ): MediaAuthSession = withContext(Dispatchers.IO) {
        val url = "${normalizeBaseUrl(baseUrl)}/Users/AuthenticateByName"
        val payload = JSONObject().apply {
            put("Username", username)
            put("Pw", password)
        }
        val req = Request.Builder()
            .url(url)
            .header("X-Emby-Authorization", authHeader(deviceId))
            .header("Authorization", authHeader(deviceId))
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        parseAuthSession(JSONObject(executeForBody(req)))
    }

    suspend fun isQuickConnectEnabled(
        baseUrl: String,
        deviceId: String = UUID.randomUUID().toString(),
    ): Boolean = withContext(Dispatchers.IO) {
        val url = "${normalizeBaseUrl(baseUrl)}/QuickConnect/Enabled"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", authHeader(deviceId))
            .get()
            .build()
        try {
            val raw = executeForBody(req).trim().lowercase()
            raw == "true"
        } catch (ex: CinemaHttpException) {
            if (ex.statusCode == 404 || ex.statusCode == 401 || ex.statusCode == 501) false else throw ex
        }
    }

    suspend fun initiateQuickConnect(
        baseUrl: String,
        deviceId: String = UUID.randomUUID().toString(),
    ): QuickConnectState = withContext(Dispatchers.IO) {
        val url = "${normalizeBaseUrl(baseUrl)}/QuickConnect/Initiate"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", authHeader(deviceId))
            .post("".toRequestBody(jsonMediaType))
            .build()
        parseQuickConnect(JSONObject(executeForBody(req)))
    }

    suspend fun pollQuickConnect(
        baseUrl: String,
        secret: String,
        deviceId: String = UUID.randomUUID().toString(),
    ): QuickConnectState = withContext(Dispatchers.IO) {
        val encoded = java.net.URLEncoder.encode(secret, Charsets.UTF_8.name())
        val url = "${normalizeBaseUrl(baseUrl)}/QuickConnect/Connect?secret=$encoded"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", authHeader(deviceId))
            .get()
            .build()
        parseQuickConnect(JSONObject(executeForBody(req)))
    }

    suspend fun authenticateWithQuickConnect(
        baseUrl: String,
        secret: String,
        deviceId: String = UUID.randomUUID().toString(),
    ): MediaAuthSession = withContext(Dispatchers.IO) {
        val url = "${normalizeBaseUrl(baseUrl)}/Users/AuthenticateWithQuickConnect"
        val payload = JSONObject().put("Secret", secret)
        val req = Request.Builder()
            .url(url)
            .header("Authorization", authHeader(deviceId))
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        parseAuthSession(JSONObject(executeForBody(req)))
    }

    /**
     * Resolves the user ID owning [accessToken] via `/Users/Me`, falling back to `/Users`
     * (preferring the first active administrator, then first active user).
     */
    suspend fun resolveTokenUserId(
        baseUrl: String,
        accessToken: String,
        deviceId: String = UUID.randomUUID().toString(),
    ): String? = withContext(Dispatchers.IO) {
        val cleanBase = normalizeBaseUrl(baseUrl)
        val cleanToken = accessToken.trim()
        if (cleanBase.isEmpty() || cleanToken.isEmpty()) return@withContext null
        val header = buildMediaBrowserAuthHeader(clientName, deviceName, deviceId, clientVersion, cleanToken)
        try {
            val meReq = Request.Builder()
                .url("$cleanBase/Users/Me")
                .header("Authorization", header)
                .header("X-Emby-Authorization", header)
                .header("X-Emby-Token", cleanToken)
                .header("X-MediaBrowser-Token", cleanToken)
                .get()
                .build()
            val meObj = JSONObject(executeForBody(meReq))
            meObj.optNonBlankString("Id")?.let { return@withContext it }
        } catch (_: CinemaHttpException) {
            // Fall through to /Users lookup for API keys or Emby tokens without /Users/Me.
        }
        val usersReq = Request.Builder()
            .url("$cleanBase/Users")
            .header("Authorization", header)
            .header("X-Emby-Authorization", header)
            .header("X-Emby-Token", cleanToken)
            .header("X-MediaBrowser-Token", cleanToken)
            .get()
            .build()
        val arr = JSONArray(executeForBody(usersReq))
        pickPreferredUserId(arr.toObjectList())
    }

    internal fun pickPreferredUserId(users: List<JSONObject>): String? {
        val withId = users.filter { !it.optNonBlankString("Id").isNullOrBlank() }
        val activeAdmin = withId.firstOrNull { u ->
            val p = u.optJSONObject("Policy")
            p?.optBoolOrNull("IsDisabled") != true && p?.optBoolOrNull("IsAdministrator") == true
        }
        val activeUser = withId.firstOrNull { u ->
            u.optJSONObject("Policy")?.optBoolOrNull("IsDisabled") != true
        }
        return (activeAdmin ?: activeUser ?: withId.firstOrNull())?.optNonBlankString("Id")
    }

    fun buildConfig(
        id: String,
        name: String,
        kind: MediaServerKind,
        baseUrls: List<String>,
        deviceId: String,
        session: MediaAuthSession,
        pinHash: String? = null,
    ): MediaServerConfig = MediaServerConfig(
        id = id,
        name = name,
        kind = kind,
        baseUrls = baseUrls.map(::normalizeBaseUrl).filter { it.isNotEmpty() }.distinct(),
        userId = session.userId,
        userName = session.userName,
        deviceId = deviceId,
        token = session.accessToken,
        pinHash = pinHash,
    )

    private fun authHeader(deviceId: String): String =
        buildMediaBrowserAuthHeader(clientName, deviceName, deviceId, clientVersion)

    private fun parseAuthSession(obj: JSONObject): MediaAuthSession {
        val user = obj.optJSONObject("User")
            ?: throw IllegalStateException("Missing User object in authentication response")
        val token = obj.optNonBlankString("AccessToken")
            ?: throw IllegalStateException("Missing AccessToken in authentication response")
        val userId = user.optNonBlankString("Id")
            ?: throw IllegalStateException("Missing User.Id in authentication response")
        val userName = user.optNonBlankString("Name") ?: userId
        val serverId = obj.optNonBlankString("ServerId") ?: user.optNonBlankString("ServerId")
        return MediaAuthSession(
            userId = userId,
            userName = userName,
            accessToken = token,
            serverId = serverId,
        )
    }

    private fun parseQuickConnect(obj: JSONObject): QuickConnectState {
        val secret = obj.optNonBlankString("Secret")
            ?: throw IllegalStateException("Missing QuickConnect Secret")
        val code = obj.optNonBlankString("Code").orEmpty()
        val authenticated = obj.optBoolOrNull("Authenticated") ?: false
        return QuickConnectState(secret = secret, code = code, authenticated = authenticated)
    }

    private fun executeForBody(request: Request): String {
        httpClient.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CinemaHttpException(
                    statusCode = resp.code,
                    url = request.url.toString(),
                    responseBody = body,
                )
            }
            return body
        }
    }
}
