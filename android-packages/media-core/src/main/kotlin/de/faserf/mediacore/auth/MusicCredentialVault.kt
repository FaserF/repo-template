// SPDX-License-Identifier: MIT
package de.faserf.mediacore.auth

import android.content.Context
import android.content.SharedPreferences
import de.faserf.ecosystem.config.EncryptedPrefsFactory
import org.json.JSONObject

/** Account subscription tier detected on login / periodic refresh. */
enum class AccountTier {
    UNKNOWN,
    ANONYMOUS,
    FREE,
    PREMIUM;

    companion object {
        fun fromRaw(raw: String?): AccountTier =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: UNKNOWN
    }
}

/**
 * Per-device session isolation mode.
 * [SEPARATE_PER_DEVICE] is the recommended privacy/security default so Phone, TV,
 * and optional server keep independent encrypted sessions without dual-IP cookie sharing.
 */
enum class SessionIsolationMode {
    SEPARATE_PER_DEVICE,
    SHARED_WITH_HUB_OPT_IN;

    companion object {
        fun fromRaw(raw: String?): SessionIsolationMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: SEPARATE_PER_DEVICE
    }
}

/**
 * Pure JVM storage contract backing [MusicCredentialVault] so unit tests
 * run cleanly without Android Keystore / Robolectric.
 */
interface CredentialStorage {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
    fun clearAll()
}

/** Thread-safe in-memory [CredentialStorage] for unit tests and ephemeral sessions. */
class InMemoryCredentialStorage : CredentialStorage {
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        map[key] = value
    }
    override fun remove(key: String) {
        map.remove(key)
    }
    override fun clearAll() {
        map.clear()
    }
}

/** Android Keystore AES-256-GCM / AES-256-SIV backed [CredentialStorage]. */
class AndroidKeystoreCredentialStorage(context: Context, prefsName: String = DEFAULT_PREFS_NAME) : CredentialStorage {
    private val prefs: SharedPreferences = EncryptedPrefsFactory.create(context.applicationContext, prefsName)

    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }
    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
    override fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        const val DEFAULT_PREFS_NAME = "faserf_music_credential_vault"
    }
}

/** Encrypted on-device Spotify web/OAuth session data. */
data class SpotifySessionData(
    val spDc: String = "",
    val accessToken: String = "",
    val expiresAtEpochMs: Long = 0L,
    val displayName: String = "",
    val avatarUrl: String = "",
    val isPremium: Boolean = false,
    val tier: AccountTier = if (isPremium) AccountTier.PREMIUM else AccountTier.UNKNOWN,
    val tierCheckedAtEpochMs: Long = 0L,
) {
    val hasSession: Boolean get() = spDc.isNotBlank() || accessToken.isNotBlank()
    val effectiveTier: AccountTier
        get() = when {
            !hasSession -> AccountTier.ANONYMOUS
            tier != AccountTier.UNKNOWN -> tier
            isPremium -> AccountTier.PREMIUM
            else -> AccountTier.UNKNOWN
        }
    val isAccessTokenValid: Boolean
        get() = accessToken.isNotBlank() && expiresAtEpochMs > System.currentTimeMillis() + 30_000L

    fun toJson(): String = JSONObject()
        .put("spDc", spDc)
        .put("accessToken", accessToken)
        .put("expiresAtEpochMs", expiresAtEpochMs)
        .put("displayName", displayName)
        .put("avatarUrl", avatarUrl)
        .put("isPremium", isPremium)
        .put("tier", tier.name)
        .put("tierCheckedAtEpochMs", tierCheckedAtEpochMs)
        .toString()

    companion object {
        fun fromJson(raw: String?): SpotifySessionData? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val isPrem = obj.optBoolean("isPremium", false)
                val parsedTier = AccountTier.fromRaw(obj.optString("tier"))
                    .let { if (it == AccountTier.UNKNOWN && isPrem) AccountTier.PREMIUM else it }
                SpotifySessionData(
                    spDc = obj.optString("spDc"),
                    accessToken = obj.optString("accessToken"),
                    expiresAtEpochMs = obj.optLong("expiresAtEpochMs", 0L),
                    displayName = obj.optString("displayName"),
                    avatarUrl = obj.optString("avatarUrl"),
                    isPremium = isPrem || parsedTier == AccountTier.PREMIUM,
                    tier = parsedTier,
                    tierCheckedAtEpochMs = obj.optLong("tierCheckedAtEpochMs", 0L),
                )
            }.getOrNull()
        }
    }
}

/** Encrypted on-device YouTube / YouTube Music OAuth & optional cookie session. */
data class YouTubeSessionData(
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtEpochMs: Long = 0L,
    val pageIdToken: String = "",
    val cookieHeader: String = "",
    val displayName: String = "",
    val avatarUrl: String = "",
    val tier: AccountTier = AccountTier.UNKNOWN,
    val tierCheckedAtEpochMs: Long = 0L,
) {
    val hasSession: Boolean
        get() = accessToken.isNotBlank() || refreshToken.isNotBlank() || cookieHeader.isNotBlank()
    val effectiveTier: AccountTier
        get() = if (!hasSession) AccountTier.ANONYMOUS else tier
    val isAccessTokenValid: Boolean
        get() = accessToken.isNotBlank() && expiresAtEpochMs > System.currentTimeMillis() + 60_000L

    fun toJson(): String = JSONObject()
        .put("accessToken", accessToken)
        .put("refreshToken", refreshToken)
        .put("expiresAtEpochMs", expiresAtEpochMs)
        .put("pageIdToken", pageIdToken)
        .put("cookieHeader", cookieHeader)
        .put("displayName", displayName)
        .put("avatarUrl", avatarUrl)
        .put("tier", tier.name)
        .put("tierCheckedAtEpochMs", tierCheckedAtEpochMs)
        .toString()

    companion object {
        fun fromJson(raw: String?): YouTubeSessionData? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                YouTubeSessionData(
                    accessToken = obj.optString("accessToken"),
                    refreshToken = obj.optString("refreshToken"),
                    expiresAtEpochMs = obj.optLong("expiresAtEpochMs", 0L),
                    pageIdToken = obj.optString("pageIdToken"),
                    cookieHeader = obj.optString("cookieHeader"),
                    displayName = obj.optString("displayName"),
                    avatarUrl = obj.optString("avatarUrl"),
                    tier = AccountTier.fromRaw(obj.optString("tier")),
                    tierCheckedAtEpochMs = obj.optLong("tierCheckedAtEpochMs", 0L),
                )
            }.getOrNull()
        }
    }
}

/** Explicit user-controlled privacy, session-isolation & tier-filtering settings. */
data class MusicPrivacySettings(
    val incognitoMode: Boolean = false,
    val allowSponsorBlock: Boolean = true,
    val allowDeArrow: Boolean = true,
    val allowScrobbling: Boolean = false,
    val allowHubSync: Boolean = false,
    val allowExternalLyrics: Boolean = true,
    val sessionIsolationMode: SessionIsolationMode = SessionIsolationMode.SEPARATE_PER_DEVICE,
    val strictFreeTierFiltering: Boolean = true,
) {
    val canMirrorCredentialsToHub: Boolean
        get() = allowHubSync && sessionIsolationMode == SessionIsolationMode.SHARED_WITH_HUB_OPT_IN

    fun toJson(): String = JSONObject()
        .put("incognitoMode", incognitoMode)
        .put("allowSponsorBlock", allowSponsorBlock)
        .put("allowDeArrow", allowDeArrow)
        .put("allowScrobbling", allowScrobbling)
        .put("allowHubSync", allowHubSync)
        .put("allowExternalLyrics", allowExternalLyrics)
        .put("sessionIsolationMode", sessionIsolationMode.name)
        .put("strictFreeTierFiltering", strictFreeTierFiltering)
        .toString()

    companion object {
        fun fromJson(raw: String?): MusicPrivacySettings {
            if (raw.isNullOrBlank()) return MusicPrivacySettings()
            return runCatching {
                val obj = JSONObject(raw)
                MusicPrivacySettings(
                    incognitoMode = obj.optBoolean("incognitoMode", false),
                    allowSponsorBlock = obj.optBoolean("allowSponsorBlock", true),
                    allowDeArrow = obj.optBoolean("allowDeArrow", true),
                    allowScrobbling = obj.optBoolean("allowScrobbling", false),
                    allowHubSync = obj.optBoolean("allowHubSync", false),
                    allowExternalLyrics = obj.optBoolean("allowExternalLyrics", true),
                    sessionIsolationMode = SessionIsolationMode.fromRaw(obj.optString("sessionIsolationMode")),
                    strictFreeTierFiltering = obj.optBoolean("strictFreeTierFiltering", true),
                )
            }.getOrDefault(MusicPrivacySettings())
        }
    }
}

/**
 * Single encrypted on-device vault for Music & Spotify Connect credentials plus privacy flags.
 * Zero plaintext tokens or credential files are persisted on disk.
 */
class MusicCredentialVault(private val storage: CredentialStorage) {
    fun readSpotify(): SpotifySessionData? = SpotifySessionData.fromJson(storage.getString(KEY_SPOTIFY))
    fun saveSpotify(session: SpotifySessionData) = storage.putString(KEY_SPOTIFY, session.toJson())
    fun clearSpotify() = storage.remove(KEY_SPOTIFY)

    fun readYouTube(): YouTubeSessionData? = YouTubeSessionData.fromJson(storage.getString(KEY_YOUTUBE))
    fun saveYouTube(session: YouTubeSessionData) = storage.putString(KEY_YOUTUBE, session.toJson())
    fun clearYouTube() = storage.remove(KEY_YOUTUBE)

    fun readLibrespotCredsBlob(): String? = storage.getString(KEY_LIBRESPOT)?.takeIf { it.isNotBlank() }
    fun saveLibrespotCredsBlob(jsonBlob: String) {
        if (jsonBlob.isBlank()) storage.remove(KEY_LIBRESPOT)
        else storage.putString(KEY_LIBRESPOT, jsonBlob)
    }
    fun clearLibrespotCredsBlob() = storage.remove(KEY_LIBRESPOT)

    fun readPrivacy(): MusicPrivacySettings = MusicPrivacySettings.fromJson(storage.getString(KEY_PRIVACY))
    fun savePrivacy(settings: MusicPrivacySettings) = storage.putString(KEY_PRIVACY, settings.toJson())
    fun updatePrivacy(transform: (MusicPrivacySettings) -> MusicPrivacySettings): MusicPrivacySettings {
        val next = transform(readPrivacy())
        savePrivacy(next)
        return next
    }

    /** Clears all stored credentials while preserving explicit privacy flags. */
    fun signOutAll() {
        storage.remove(KEY_SPOTIFY)
        storage.remove(KEY_YOUTUBE)
        storage.remove(KEY_LIBRESPOT)
    }

    /** Helper extracting `SAPISID` / `__Secure-3PAPISID` value from a raw cookie string. */
    fun extractSapisid(cookieHeader: String): String = cookieHeader.split(';')
        .map { it.trim() }
        .firstOrNull { it.startsWith("SAPISID=") || it.startsWith("__Secure-3PAPISID=") }
        ?.substringAfter('=')
        ?.trim()
        .orEmpty()

    companion object {
        private const val KEY_SPOTIFY = "cred_spotify_v1"
        private const val KEY_YOUTUBE = "cred_youtube_v1"
        private const val KEY_LIBRESPOT = "cred_librespot_v1"
        private const val KEY_PRIVACY = "cfg_privacy_v1"

        @Volatile
        private var shared: MusicCredentialVault? = null

        fun forContext(context: Context): MusicCredentialVault =
            shared ?: synchronized(this) {
                shared ?: MusicCredentialVault(AndroidKeystoreCredentialStorage(context.applicationContext)).also {
                    shared = it
                }
            }
    }
}
