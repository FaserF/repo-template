// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

/**
 * Extended first-class domain models for kept former Jarvis capabilities:
 * Unified Coding Fleet (Paseo + Jules + AGY), OpenWiki, Beleg-OCR/Tax/Trading,
 * Commute Buffer, Duplex Voice, and 1-Scan Auto-Discovery Bootstrap.
 */
data class UnifiedCodingSession(
    val id: String,
    val title: String,
    val provider: String, // "paseo" | "jules" | "agy"
    val node: String = "",
    val repo: String = "",
    val branch: String = "main",
    val status: String = "idle",
    val lastOutput: String = "",
    val prUrl: String = "",
    val ciStatus: String = "",
)

data class OpenWikiPage(
    val repo: String,
    val title: String,
    val summary: String = "",
    val markdown: String = "",
    val updatedAt: String = "",
)

data class TaxCategorySummary(
    val category: String,
    val totalEur: Double,
    val documentCount: Int,
    val deductible: Boolean = true,
)

data class TradingAlertItem(
    val id: String,
    val symbol: String,
    val signal: String, // "buy" | "sell" | "watch"
    val price: Double = 0.0,
    val changePct: Double = 0.0,
    val message: String = "",
    val timestamp: String = "",
)

data class BelegOcrResult(
    val documentId: String,
    val action: String,
    val docType: String = "",
    val vendor: String = "",
    val amountEur: Double? = null,
    val taxCategory: String = "",
    val receiptId: String? = null,
)

data class CommuteBufferSnapshot(
    val line: String = "",
    val stopName: String = "",
    val delayMinutes: Int = 0,
    val rainProbabilityPct: Int = 0,
    val earlyBufferMinutes: Int = 0,
    val leaveNow: Boolean = false,
    val scheduledDeparture: String = "",
    val recommendedDeparture: String = "",
    val advisoryText: String = "",
)

data class DuplexVoiceReply(
    val replyText: String,
    val spokenText: String = replyText,
    val actionId: String? = null,
    val receipt: ActionReceipt? = null,
    val callHandoffUrl: String? = null,
)

data class UnifiedBootstrapConfig(
    val hubUrl: String = "",
    val haUrl: String = "",
    val omniRouteUrl: String = "",
    val voiceWsUrl: String = "",
    val eventsSseUrl: String = "",
    val pluginSyncUrl: String = "",
    val enabledCapabilities: Set<String> = emptySet(),
    val connectors: Map<String, String> = emptyMap(),
)
