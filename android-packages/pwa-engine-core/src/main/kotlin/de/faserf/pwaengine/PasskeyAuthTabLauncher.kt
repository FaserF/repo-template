// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** PKCE code pair generated for native Passkey-capable OAuth flows inside Chrome Custom Tabs. */
data class OAuthPkcePair(
    val codeVerifier: String,
    val codeChallenge: String,
    val state: String,
)

/**
 * Passkey-native authentication launcher using Chrome Custom Tabs (`CustomTabsIntent`).
 *
 * Android OS restricts third-party WebAuthn/Passkeys inside embedded `WebView` when the app
 * does not control the identity provider's `assetlinks.json`. Launching OAuth/Device-Code flows
 * in a Custom Tab gives 100% native OS Passkey / Credential Manager support on phones, while
 * [buildTvActivationQrPayload] enables seamless QR → Phone Passkey login on Android TV.
 */
object PasskeyAuthTabLauncher {
    private val random = SecureRandom()

    fun generatePkcePair(): OAuthPkcePair {
        val verifierBytes = ByteArray(32).also { random.nextBytes(it) }
        val stateBytes = ByteArray(16).also { random.nextBytes(it) }
        val verifier = base64Url(verifierBytes)
        val challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.UTF_8)))
        return OAuthPkcePair(
            codeVerifier = verifier,
            codeChallenge = challenge,
            state = base64Url(stateBytes),
        )
    }

    /** Builds the verification URI shown as a QR code on TV for Phone Passkey approval. */
    fun buildTvActivationQrPayload(verificationUrl: String, userCode: String): String {
        val base = verificationUrl.trim().ifBlank { "https://yt.be/activate" }
        val cleanCode = userCode.trim()
        if (cleanCode.isEmpty()) return base
        val sep = if (base.contains('?')) '&' else '?'
        return "$base${sep}user_code=${Uri.encode(cleanCode)}"
    }

    /** Opens [url] in a Chrome Custom Tab (supports native Passkeys & Google/Spotify sessions). */
    fun launch(context: Context, url: String, toolbarColorArgb: Int = 0xFF0B1220.toInt()): Boolean {
        val safeUrl = url.trim()
        if (!safeUrl.startsWith("https://")) return false
        return runCatching {
            val intent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .setUrlBarHidingEnabled(true)
                .build()
            intent.intent.putExtra(
                "android.support.customtabs.extra.TOOLBAR_COLOR",
                toolbarColorArgb,
            )
            if (context !is android.app.Activity) {
                intent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            intent.launchUrl(context, Uri.parse(safeUrl))
            true
        }.getOrElse {
            runCatching {
                val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                    if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
                true
            }.getOrDefault(false)
        }
    }

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}
