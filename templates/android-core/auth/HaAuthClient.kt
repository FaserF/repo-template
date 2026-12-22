package de.faserf.androidcore.auth

import android.net.Uri
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Shared Unified Home Assistant Auth helper matching `shared/ecosystem/ha-auth-spec.json`.
 * Provides RFC 7636 PKCE verifier/challenge and RFC 8252 redirect URI generation.
 */
object HaAuthSpec {
    data class PkcePair(val verifier: String, val challenge: String)

    fun generatePkce(): PkcePair {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        return PkcePair(verifier = verifier, challenge = challenge)
    }

    fun callbackUri(applicationId: String): String = "$applicationId://auth-callback"

    fun buildAuthorizeUrl(
        haBaseUrl: String,
        clientId: String,
        redirectUri: String,
        state: String,
        codeChallenge: String? = null,
    ): String {
        val builder = Uri.parse("${haBaseUrl.trimEnd('/')}/auth/authorize").buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("state", state)
        if (!codeChallenge.isNullOrBlank()) {
            builder.appendQueryParameter("code_challenge", codeChallenge)
                .appendQueryParameter("code_challenge_method", "S256")
        }
        return builder.build().toString()
    }
}
