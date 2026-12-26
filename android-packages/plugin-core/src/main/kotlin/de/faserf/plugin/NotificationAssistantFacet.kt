// SPDX-License-Identifier: MIT
package de.faserf.plugin

/** Structured triage recommendation returned by an `autonomous_assistant` plugin. */
data class AssistantTriageResult(
    val pluginId: String,
    val recommendedAction: String = "keep", // keep | soft_dismiss | digest | promote_live_update | draft_reply | escalate
    val priorityScore: Double = 0.5,
    val extractedOtp: String = "",
    val trackingNumber: String = "",
    val draftReply: String = "",
    val draftConfidence: Double = 0.0,
    val reflexQuestion: String = "",
    val reflexPatternId: String = "",
    val proposedJobAction: String = "",
    val reason: String = "",
)

/** Result of an autonomous assistant job execution. */
data class AssistantJobResult(
    val ok: Boolean,
    val summary: String = "",
    val auditEntry: String = "",
    val undoPayload: String = "",
)

/**
 * Facet SPI implemented by `kind: autonomous_assistant` plugins extending
 * notification triage, substantive draft replies, OTP/parcel live updates,
 * and safe learned reflex jobs.
 */
interface NotificationAssistantProvider {
    val providerId: String
    val displayName: String
    val supportedPackages: Set<String> get() = emptySet()

    suspend fun triageNotification(payloadJson: String): AssistantTriageResult? = null
    suspend fun executeAssistantJob(jobId: String, paramsJson: String): AssistantJobResult =
        AssistantJobResult(ok = false, summary = "not_implemented")
    suspend fun onReflexFeedback(patternId: String, approved: Boolean): Unit = Unit
}
