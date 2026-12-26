// SPDX-License-Identifier: MIT
package de.faserf.pixelai

/** Result of on-device Pixel 10 Pro AICore / Gemini Nano notification triage. */
data class LocalNotificationTriage(
    val category: String,
    val noiseScore: Double,
    val extractedOtp: String = "",
    val trackingNumber: String = "",
    val suggestSoftDismiss: Boolean = false,
    val draftReply: String? = null,
    val draftConfidence: Double = 0.0,
    val modelTier: String = "heuristic",
)

/**
 * Privacy-first on-device notification triage & substantive-only reply drafter.
 * Strict guard: NEVER auto-sends replies, and skips trivial <= 3-word filler drafts.
 */
object NotificationAiTriageDelegate {
    private val OTP_RE = Regex("""\b(?<!\d)(\d{4,8})(?!\d)\b""")
    private val OTP_HINT_RE = Regex("""(?i)\b(code|otp|tan|pin|verification|bestätigungscode|sicherheitscode)\b""")
    private val TRACKING_RE = Regex("""\b((?:003404|JJD|1Z)[A-Z0-9]{10,22})\b""")
    private val PROMO_RE = Regex("""(?i)\b(sale|rabatt|gutschein|newsletter|discount|deal|%\s*off|angebot|aktion)\b""")
    private val TRIVIAL_REPLY_RE = Regex("""(?i)^(ok|okay|k|thx|thanks|danke|super|top|cool|alles klar|jo|ja|nein|yes|no|kk)[.!?\s]*$""")

    fun triageLocal(title: String, body: String, packageName: String): LocalNotificationTriage {
        val combined = "$title $body".trim()
        val otp = if (OTP_HINT_RE.containsMatchIn(combined)) OTP_RE.find(combined)?.groupValues?.get(1).orEmpty() else ""
        val tracking = TRACKING_RE.find(combined)?.groupValues?.get(1).orEmpty()
        val isPromo = PROMO_RE.containsMatchIn(combined) && otp.isEmpty() && tracking.isEmpty()
        val category = when {
            otp.isNotEmpty() -> "otp"
            tracking.isNotEmpty() -> "parcel"
            isPromo -> "promo"
            packageName.contains("whatsapp", true) || packageName.contains("signal", true) || packageName.contains("telegram", true) -> "messaging"
            else -> "general"
        }
        val noise = when {
            otp.isNotEmpty() || tracking.isNotEmpty() -> 0.05
            isPromo -> 0.88
            category == "messaging" -> 0.15
            else -> 0.45
        }
        return LocalNotificationTriage(
            category = category,
            noiseScore = noise,
            extractedOtp = otp,
            trackingNumber = tracking,
            suggestSoftDismiss = isPromo,
            modelTier = "on_device_heuristic",
        )
    }

    /**
     * Validates a candidate reply draft produced by AICore / Gemini Nano or OmniRoute.
     * Returns `null` if the draft lacks substance (<= 3 words), matches filler, or lacks context.
     */
    fun filterSubstantiveDraft(candidate: String?, contextLength: Int): String? {
        if (contextLength < 25) return null
        val clean = candidate?.trim()?.replace(Regex("""\s+"""), " ").orEmpty()
        if (clean.isEmpty()) return null
        if (TRIVIAL_REPLY_RE.matches(clean)) return null
        val wordCount = clean.split(' ').count { it.isNotBlank() }
        if (wordCount <= 3) return null
        return clean.take(400)
    }
}
