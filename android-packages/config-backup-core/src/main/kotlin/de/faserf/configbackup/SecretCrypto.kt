// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Handles PBKDF2-HMAC-SHA256 + AES-256-GCM encryption for optional `secretsEnc` blocks
 * and recursive scrubbing of secret keys for safe default exports and 24h server sync.
 */
object SecretCrypto {
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128

    private val SECRET_EXACT_KEYS = setOf(
        "pin", "pinsalt", "pinhash", "token", "apikey", "api_key", "password",
        "secret", "clientsecret", "client_secret", "devicesecret", "device_secret",
        "oauth", "cookie", "authorization", "credential", "credentials",
        "hatoken", "ha_token", "mediahubtoken", "media_hub_token",
        "hermestoken", "hermes_token", "jellyfinapikey", "jellyfin_api_key",
        "seerrapikey", "seerr_api_key", "mqttpassword", "mqtt_password",
        "omnirouteapikey", "omniroute_api_key", "paperlesstoken", "paperless_token",
        "shielddnstoken", "shield_dns_token", "aegisbottoken", "aegis_bot_token",
        "tailscaleapikey", "tailscale_api_key", "morpheportaltoken", "morphe_portal_token",
        "virtualandroidapitoken", "virtual_android_api_token", "youtubeoauthjson",
        "youtube_oauth_json", "omdbapikey", "omdb_api_key", "mdblistapikey", "mdblist_api_key",
    )

    private val SECRET_SUFFIXES = listOf(
        "token", "apikey", "api_key", "password", "secret", "pinsalt", "pinhash", "oauth", "oauthjson",
    )

    private val rng = SecureRandom()

    fun isSecretKey(key: String): Boolean {
        val norm = key.trim().lowercase()
        if (norm in SECRET_EXACT_KEYS) return true
        if (norm.endsWith("enabled") || norm.endsWith("url") || norm.endsWith("host")) return false
        return SECRET_SUFFIXES.any { norm.endsWith(it) }
    }

    /** Deep-copies [input] removing any secret-like entries and returning extracted secrets separately. */
    fun extractAndScrub(input: JSONObject): Pair<JSONObject, JSONObject> {
        val clean = JSONObject()
        val secrets = JSONObject()
        scrubObject(input, clean, secrets, "")
        return clean to secrets
    }

    fun scrub(input: JSONObject): JSONObject = extractAndScrub(input).first

    private fun scrubObject(src: JSONObject, dst: JSONObject, secrets: JSONObject, prefix: String) {
        val keys = src.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = src.opt(k)
            val path = if (prefix.isEmpty()) k else "$prefix.$k"
            if (isSecretKey(k)) {
                val str = v?.toString().orEmpty()
                if (v != null && v != JSONObject.NULL && str.isNotBlank() && !isPlaceholder(str)) {
                    secrets.put(path, v)
                }
                continue
            }
            when (v) {
                is JSONObject -> {
                    val child = JSONObject()
                    scrubObject(v, child, secrets, path)
                    dst.put(k, child)
                }
                is JSONArray -> dst.put(k, scrubArray(v, secrets, path))
                else -> dst.put(k, v)
            }
        }
    }

    private fun scrubArray(src: JSONArray, secrets: JSONObject, prefix: String): JSONArray {
        val dst = JSONArray()
        for (i in 0 until src.length()) {
            val v = src.opt(i)
            when (v) {
                is JSONObject -> {
                    val child = JSONObject()
                    scrubObject(v, child, secrets, "$prefix[$i]")
                    dst.put(child)
                }
                is JSONArray -> dst.put(scrubArray(v, secrets, "$prefix[$i]"))
                else -> dst.put(v)
            }
        }
        return dst
    }

    fun isPlaceholder(value: String): Boolean {
        val trimmed = value.trim()
        return trimmed.startsWith("\${") && trimmed.endsWith("}")
    }

    /** Returns true if any non-placeholder raw secret key with a non-empty value is present. */
    fun hasRawSecrets(obj: JSONObject): Boolean = extractAndScrub(obj).second.length() > 0

    fun encryptSecrets(
        secrets: JSONObject,
        passphrase: String,
        iterations: Int = EncryptedSecretsEnvelope.DEFAULT_ITERATIONS,
    ): EncryptedSecretsEnvelope {
        require(passphrase.length >= 6) { "Passphrase must be at least 6 characters" }
        val salt = ByteArray(SALT_BYTES).also(rng::nextBytes)
        val iv = ByteArray(IV_BYTES).also(rng::nextBytes)
        val key = deriveKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val plaintext = secrets.toString().toByteArray(Charsets.UTF_8)
        val ciphertext = cipher.doFinal(plaintext)
        val enc = Base64.getEncoder()
        return EncryptedSecretsEnvelope(
            alg = EncryptedSecretsEnvelope.ALG_AES_GCM,
            kdf = EncryptedSecretsEnvelope.KDF_PBKDF2,
            iterations = iterations,
            saltB64 = enc.encodeToString(salt),
            ivB64 = enc.encodeToString(iv),
            ciphertextB64 = enc.encodeToString(ciphertext),
        )
    }

    fun decryptSecrets(envelope: EncryptedSecretsEnvelope, passphrase: String): JSONObject {
        val dec = Base64.getDecoder()
        val salt = dec.decode(envelope.saltB64)
        val iv = dec.decode(envelope.ivB64)
        val ct = dec.decode(envelope.ciphertextB64)
        val key = deriveKey(passphrase, salt, envelope.iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val plaintext = cipher.doFinal(ct)
        return JSONObject(String(plaintext, Charsets.UTF_8))
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
