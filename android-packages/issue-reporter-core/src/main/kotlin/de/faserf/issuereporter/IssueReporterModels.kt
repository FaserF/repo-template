// SPDX-License-Identifier: MIT
package de.faserf.issuereporter

enum class IssueReportMode {
    PREVIEW,
    COMMENT_ON_DUPLICATE,
    AUTO_SUBMIT,
}

enum class IssueAuthMethod {
    HERMES_RELAY,
    GITHUB_APP,
    GITHUB_TOKEN,
}

enum class IssueSeverity {
    CRASH,
    ANR,
    UI_BUG,
    ERROR,
}

enum class IssueSubmitStatus {
    DISABLED,
    FILTERED,
    DEDUPLICATED,
    RATE_LIMITED,
    PREVIEW,
    SUBMITTED,
    COMMENTED,
    QUEUED,
    ERROR,
}

data class IssueReporterConfig(
    val enabled: Boolean = false,
    val repo: String = "FaserF/smarthome-launcher",
    val mode: IssueReportMode = IssueReportMode.PREVIEW,
    val authMethod: IssueAuthMethod = IssueAuthMethod.HERMES_RELAY,
    val relayUrl: String = "",
    val relayToken: String = "",
    val githubAppId: String = "",
    val githubInstallationId: String = "",
    val githubPrivateKeyPem: String = "",
    val githubToken: String = "",
    val appName: String = "smarthome-launcher",
    val appVersion: String = "unknown",
    val maxPerHour: Int = 5,
    val dedupWindowSeconds: Long = 3600L,
    val labels: List<String> = listOf("bug", "auto-reported", "android"),
)

data class IssueEvent(
    val severity: IssueSeverity,
    val source: String,
    val message: String,
    val stacktrace: String = "",
    val context: Map<String, String> = emptyMap(),
    val timestampMs: Long = System.currentTimeMillis(),
)

data class IssueDraft(
    val id: String,
    val fingerprint: String,
    val title: String,
    val body: String,
    val severity: IssueSeverity,
    val labels: List<String>,
    val source: String,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class IssueSubmitResult(
    val status: IssueSubmitStatus,
    val message: String = "",
    val issueUrl: String? = null,
    val issueNumber: Int? = null,
    val fingerprint: String = "",
    val draft: IssueDraft? = null,
)
