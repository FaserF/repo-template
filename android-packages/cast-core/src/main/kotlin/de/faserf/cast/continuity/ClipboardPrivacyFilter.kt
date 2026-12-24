package de.faserf.cast.continuity

/** Outcome of evaluating clipboard text against cross-device privacy guardrails. */
data class ClipboardFilterResult(
    val allowed: Boolean,
    val reason: String? = null,
)

/**
 * Blocks sensitive clipboard payloads (API keys, bearer/JWT tokens, private keys, password/PIN/OTP hints,
 * OS-flagged sensitive content, and Kids mode) from syncing across devices.
 */
object ClipboardPrivacyFilter {
    private val SECRET_PATTERNS: List<Pair<String, Regex>> = listOf(
        "private_key" to Regex("""-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----"""),
        "jwt_token" to Regex("""eyJ[A-Za-z0-9_-]{10,}\.eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}"""),
        "bearer_token" to Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=-]{12,}"""),
        "api_key" to Regex("""\bsk-[A-Za-z0-9_-]{12,}"""),
        "github_token" to Regex("""\b(?:ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})"""),
        "aws_access_key" to Regex("""\bAKIA[0-9A-Z]{16}\b"""),
        "google_api_key" to Regex("""\bAIza[0-9A-Za-z_-]{20,}"""),
        "slack_token" to Regex("""\bxox[baprs]-[A-Za-z0-9-]{10,}"""),
        "credential_hint" to Regex(
            """(?i)\b(?:password|passcode|passwd|secret|api[_-]?key|access[_-]?token|otp|totp|2fa|pin(?:[\s_-]?code)?|one[- ]time[- ](?:code|password))\s*[:=]\s*\S+""",
        ),
        "otp_code" to Regex(
            """(?i)\b(?:otp|pin|passcode|verification(?:\s+code)?|security\s+code|one[- ]time\s+code|2fa)\b[^\n\r]{0,24}\b\d{4,8}\b""",
        ),
    )

    fun evaluate(
        text: String,
        isSensitive: Boolean = false,
        kidsMode: Boolean = false,
    ): ClipboardFilterResult {
        if (kidsMode) return ClipboardFilterResult(allowed = false, reason = "kids_mode")
        if (isSensitive) return ClipboardFilterResult(allowed = false, reason = "marked_sensitive")
        if (text.isBlank()) return ClipboardFilterResult(allowed = false, reason = "empty_text")
        for ((reason, regex) in SECRET_PATTERNS) {
            if (regex.containsMatchIn(text)) {
                return ClipboardFilterResult(allowed = false, reason = reason)
            }
        }
        return ClipboardFilterResult(allowed = true, reason = null)
    }

    fun isAllowed(
        text: String,
        isSensitive: Boolean = false,
        kidsMode: Boolean = false,
    ): Boolean = evaluate(text, isSensitive = isSensitive, kidsMode = kidsMode).allowed
}
