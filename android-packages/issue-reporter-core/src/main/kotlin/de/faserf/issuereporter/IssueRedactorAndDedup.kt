// SPDX-License-Identifier: MIT
package de.faserf.issuereporter

import java.security.MessageDigest

/**
 * Redaction, leak guard, noise filtering, and stable SHA-256 deduplication
 * aligned with `shared/issue-reporter/` JSON specs.
 */
object IssueRedactorAndDedup {
    const val MAX_HEADLINE_LENGTH = 86
    const val REDACTION_DISCLOSURE =
        "All credentials, tokens, hosts, and personal identifiers were redacted prior to submission."

    private data class Rule(val name: String, val regex: Regex, val replacement: String)

    private val scrubRules = listOf(
        Rule(
            "private_key",
            Regex("""-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----"""),
            "[REDACTED_PRIVATE_KEY]",
        ),
        Rule(
            "github_token",
            Regex("""\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{20,255}\b|\bgithub_pat_[A-Za-z0-9_]{20,255}\b"""),
            "[REDACTED_TOKEN]",
        ),
        Rule(
            "jwt",
            Regex("""\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b"""),
            "[REDACTED_TOKEN]",
        ),
        Rule(
            "known_api_token",
            Regex("""\b(?:sk-[A-Za-z0-9_-]{20,}|xox[baprs]-[A-Za-z0-9-]{10,}|AKIA[0-9A-Z]{16}|\d{8,10}:[A-Za-z0-9_-]{35})\b"""),
            "[REDACTED_TOKEN]",
        ),
        Rule(
            "auth_header",
            Regex(
                """((?:Authorization|X-Api-Key|X-Auth-Token|Cookie|Set-Cookie)\s*[:=]\s*(?:(?:Bearer|Basic|Token)\s+)?)([^\s;"']+)""",
                RegexOption.IGNORE_CASE,
            ),
            "$1[REDACTED_TOKEN]",
        ),
        Rule(
            "bearer_inline",
            Regex("""(\bBearer\s+)([A-Za-z0-9._~+/=-]{8,})""", RegexOption.IGNORE_CASE),
            "$1[REDACTED_TOKEN]",
        ),
        Rule(
            "url_credentials",
            Regex("""\b([a-zA-Z][a-zA-Z0-9+.-]*://)([^:@/\s]+):([^@/\s]+)@"""),
            "$1[REDACTED_CRED]@",
        ),
        Rule(
            "kv_secret",
            Regex(
                """((?:password|passwd|pwd|secret|token|api[_-]?key|access_token|refresh_token|client_secret|pin|passphrase|session_id|session_token|cookie)\s*[:=]\s*['"]?)([^\s'",;}\]]+)""",
                RegexOption.IGNORE_CASE,
            ),
            "$1[REDACTED_SECRET]",
        ),
        Rule(
            "private_domain",
            Regex(
                """\b[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?(?:\.[a-zA-Z0-9-]+)*\.(?:tailnet\.[a-zA-Z0-9.-]+|ts\.net|local|lan|home\.arpa|internal|fritz\.box)\b""",
                RegexOption.IGNORE_CASE,
            ),
            "[REDACTED_HOST]",
        ),
        Rule(
            "email",
            Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b"""),
            "[REDACTED_EMAIL]",
        ),
        Rule(
            "tailscale_ip",
            Regex("""\b100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){2}\b"""),
            "[REDACTED_IP]",
        ),
        Rule(
            "rfc1918_ip",
            Regex("""\b(?:10(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}|192\.168(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){2}|172\.(?:1[6-9]|2\d|3[01])(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){2})\b"""),
            "[REDACTED_IP]",
        ),
        Rule(
            "mac",
            Regex("""\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b"""),
            "[REDACTED_MAC]",
        ),
        Rule(
            "unix_user_path",
            Regex("""(?:/home|/Users)/[^/\s]+"""),
            "/home/[REDACTED_USER]",
        ),
        Rule(
            "win_user_path",
            Regex("""C:\\Users\\[^\\\s]+""", RegexOption.IGNORE_CASE),
            """C:\Users\[REDACTED_USER]""",
        ),
    )

    private val leakChecks = listOf(
        "private_key" to Regex("""-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----"""),
        "github_token" to Regex("""\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{20,255}\b|\bgithub_pat_[A-Za-z0-9_]{20,255}\b"""),
        "jwt" to Regex("""\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b"""),
        "known_api_token" to Regex("""\b(?:sk-[A-Za-z0-9_-]{20,}|xox[baprs]-[A-Za-z0-9-]{10,}|AKIA[0-9A-Z]{16})\b"""),
        "bearer" to Regex("""\bBearer\s+(?!\[REDACTED_TOKEN\])[A-Za-z0-9._~+/=-]{8,}""", RegexOption.IGNORE_CASE),
        "private_domain" to Regex(
            """\b[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?(?:\.[a-zA-Z0-9-]+)*\.(?:tailnet\.[a-zA-Z0-9.-]+|ts\.net|local|lan|home\.arpa|internal|fritz\.box)\b""",
            RegexOption.IGNORE_CASE,
        ),
        "tailscale_ip" to Regex("""\b100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){2}\b"""),
        "rfc1918_ip" to Regex("""\b(?:10(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}|192\.168(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){2}|172\.(?:1[6-9]|2\d|3[01])(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){2})\b"""),
        "email" to Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b"""),
        "unix_user_path" to Regex("""(?:/home|/Users)/(?!\[REDACTED_USER\])[^/\s]+"""),
        "win_user_path" to Regex("""C:\\Users\\(?!\[REDACTED_USER\])[^\\\s]+""", RegexOption.IGNORE_CASE),
    )

    private val noisePatterns = listOf(
        Regex("""\b(?:CancellationException|OperationCanceledException|TaskCanceledException|CancelledError|JobCancellationException)\b"""),
        Regex("""\b(?:UnknownHostException|ConnectException|SocketTimeoutException|NoRouteToHostException|SocketException|TimeoutException|EOFException)\b"""),
        Regex("""Name or service not known|Temporary failure in name resolution|Unable to resolve host""", RegexOption.IGNORE_CASE),
        Regex("""(?:Host|Network) is unreachable|Connection (?:refused|reset|timeout)|Request timeout|timed out""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:502 Bad Gateway|503 Service Unavailable|504 Gateway Timeout|429 Too Many Requests|Rate limit exceeded)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:401 Unauthorized|403 Forbidden|Invalid credentials|Token expired)\b""", RegexOption.IGNORE_CASE),
    )

    private val titlePrefixRegex = Regex(
        """^(?:\[?\d{4}[-/]\d{2}[-/]\d{2}(?:[T\s]\d{2}:\d{2}:\d{2}(?:[.,]\d+)?(?:Z|[+-]\d{2}:?\d{2})?)?\]?\s*|\[\d{2}:\d{2}:\d{2}\]\s*|\[\d+\]\s*|\[(?:CRITICAL|FATAL|CRIT|ERROR|ERR|WARNING|WARN)\]\s*|(?:CRITICAL|FATAL|CRIT|ERROR|ERR|WARNING|WARN)\s*[:|-]\s*)+""",
        RegexOption.IGNORE_CASE,
    )

    private val volatileRules = listOf(
        Regex("""\b\d{4}[-/]\d{2}[-/]\d{2}[T\s]\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:?\d{2})?\b""") to "<TS>",
        Regex("""\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b""") to "<UUID>",
        Regex("""\b0x[0-9a-fA-F]+\b""") to "<HEX>",
        Regex("""@\s*[0-9a-fA-F]{5,}""") to "@<HEX>",
        Regex("""\[REDACTED_[A-Z_]+\]""") to "<REDACT>",
        Regex("""\b\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?\b""") to "<IP>",
        Regex("""(?:\.kt|\.java):(\d+)""") to ":<LINE>",
        Regex("""\bline\s+\d+\b""", RegexOption.IGNORE_CASE) to "line <LINE>",
        Regex("""\b\d{4,}\b""") to "<NUM>",
    )

    fun redact(text: String): String {
        var out = text
        for (rule in scrubRules) {
            out = rule.regex.replace(out, rule.replacement)
        }
        return out
    }

    fun verifyNoLeaks(title: String, body: String): Pair<Boolean, List<String>> {
        val combined = "$title\n$body"
        val findings = leakChecks.mapNotNull { (name, regex) ->
            if (regex.containsMatchIn(combined)) name else null
        }
        return findings.isEmpty() to findings
    }

    fun isNoise(event: IssueEvent): Boolean {
        if (event.severity == IssueSeverity.CRASH || event.severity == IssueSeverity.ANR) {
            return false
        }
        val combined = "${event.message}\n${event.stacktrace}"
        return noisePatterns.any { it.containsMatchIn(combined) }
    }

    fun fingerprint(source: String, message: String, stacktrace: String = ""): String {
        var normalized = redact("${source.lowercase().trim()}\n${message.trim()}\n${stacktrace.lineSequence().take(5).joinToString("\n")}")
        for ((regex, repl) in volatileRules) {
            normalized = regex.replace(normalized, repl)
        }
        normalized = normalized.replace(Regex("""\s+"""), " ").trim().lowercase()
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    fun buildHeadline(event: IssueEvent): String {
        val firstLine = event.message.lineSequence().firstOrNull()?.trim().orEmpty().ifEmpty { event.source }
        val cleaned = redact(firstLine.replace(titlePrefixRegex, "")).replace(Regex("""\s+"""), " ").trim()
        val prefix = "[${event.severity.name}] "
        val full = if (cleaned.startsWith(prefix, ignoreCase = true)) cleaned else "$prefix$cleaned"
        return if (full.length <= MAX_HEADLINE_LENGTH) full else full.take(MAX_HEADLINE_LENGTH - 3).trimEnd() + "..."
    }

    fun buildBody(event: IssueEvent, fingerprint: String, appName: String, appVersion: String): String {
        val redactedMsg = redact(event.message)
        val redactedStack = redact(event.stacktrace).take(12_000)
        val ctxLines = event.context.entries.sortedBy { it.key }.joinToString("\n") { (k, v) ->
            "- **${redact(k)}:** `${redact(v)}`"
        }
        return buildString {
            appendLine("## Summary")
            appendLine(redactedMsg)
            appendLine()
            appendLine("## Metadata")
            appendLine("- **App:** `$appName` (`$appVersion`)")
            appendLine("- **Severity:** `${event.severity.name}`")
            appendLine("- **Source:** `${redact(event.source)}`")
            appendLine("- `fingerprint: $fingerprint`")
            if (ctxLines.isNotEmpty()) {
                appendLine()
                appendLine("## Context")
                appendLine(ctxLines)
            }
            if (redactedStack.isNotBlank()) {
                appendLine()
                appendLine("## Stacktrace")
                appendLine("```text")
                appendLine(redactedStack)
                appendLine("```")
            }
            appendLine()
            appendLine("> $REDACTION_DISCLOSURE")
        }.trimEnd()
    }
}
