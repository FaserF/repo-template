// SPDX-License-Identifier: MIT
package de.faserf.issuereporter

enum class IssueReportTarget {
    GITHUB,
    SCRUM,
    BOTH,
}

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
    ANOMALY,
    ERROR,
}

data class OpenGitHubIssue(
    val number: Int,
    val title: String,
    val htmlUrl: String,
    val state: String = "open",
    val labels: List<String> = emptyList(),
    val updatedAt: String = "",
    val comments: Int = 0,
    val issueKey: String? = null,
    val target: IssueReportTarget = IssueReportTarget.GITHUB,
    val status: String = "",
    val fixedInVersion: String = "",
    val fixedChannel: String = "",
)

data class OpenIssuesResult(
    val ok: Boolean,
    val issues: List<OpenGitHubIssue> = emptyList(),
    val cached: Boolean = false,
    val error: String? = null,
)

const val DEFAULT_GITHUB_OAUTH_CLIENT_ID: String = "Ov23liE95Rkax0xQLKIe"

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
    val repo: String = "FaserF/Cevlon",
    val mode: IssueReportMode = IssueReportMode.PREVIEW,
    val authMethod: IssueAuthMethod = IssueAuthMethod.HERMES_RELAY,
    val relayUrl: String = "",
    val relayToken: String = "",
    val githubAppId: String = "",
    val githubInstallationId: String = "",
    val githubPrivateKeyPem: String = "",
    val githubToken: String = "",
    val appName: String = "Cevlon",
    val appVersion: String = "unknown",
    val maxPerHour: Int = 5,
    val dedupWindowSeconds: Long = 3600L,
    val labels: List<String> = listOf("bug", "area:android"),
    val target: IssueReportTarget = IssueReportTarget.GITHUB,
    val scrumUrl: String = "",
    val scrumToken: String = "",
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
    val issueKey: String? = null,
    val target: IssueReportTarget = IssueReportTarget.GITHUB,
)
