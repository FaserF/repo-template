// SPDX-License-Identifier: MIT
package de.faserf.minios

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Typed cross-app entities published across the launcher shell, Hermes sub-apps,
 * Voice Assistant, Notification Autopilot, and Connector plugins.
 */
sealed interface EcosystemEntity {
    val id: String
    val title: String
    val deepLink: String
}

data class SharedDocumentEntity(
    override val id: String,
    override val title: String,
    val correspondent: String = "",
    val documentType: String = "",
    val amountEur: Double? = null,
    val taxCategory: String? = null,
    override val deepLink: String = "faserf-app://integrations?connector=paperless_ngx",
) : EcosystemEntity

data class FinanceTransactionEntity(
    override val id: String,
    override val title: String,
    val amountEur: Double,
    val category: String = "",
    val paperlessDocId: String? = null,
    val taxDeductible: Boolean = false,
    override val deepLink: String = "faserf-app://finance",
) : EcosystemEntity

data class CommuteAlertEntity(
    override val id: String,
    override val title: String,
    val line: String,
    val delayMinutes: Int,
    val rainProbabilityPct: Int,
    val leaveNow: Boolean,
    val recommendedDepartureIso: String = "",
    override val deepLink: String = "faserf-app://integrations?connector=dbf",
) : EcosystemEntity

data class CodingSessionEntity(
    override val id: String,
    override val title: String,
    val provider: String, // "paseo" | "jules" | "agy"
    val repo: String,
    val status: String,
    val prUrl: String? = null,
    override val deepLink: String = "faserf-app://agents?tab=coding",
) : EcosystemEntity

data class MemoryNoteEntity(
    override val id: String,
    override val title: String,
    val body: String,
    val pinned: Boolean = false,
    val tags: List<String> = emptyList(),
    override val deepLink: String = "faserf-app://knowledge_memory",
) : EcosystemEntity

data class CrossAppActionReceipt(
    val id: String,
    val source: String,
    val action: String,
    val summary: String,
    val rollbackId: String? = null,
    val rollbackLabel: String = "Undo",
    val timestampMs: Long = System.currentTimeMillis(),
)

data class ProactiveShellInsight(
    val id: String,
    val source: String,
    val title: String,
    val subtitle: String,
    val deepLink: String,
    val badge: String = "",
    val priority: Int = 50,
    val expiresAtMs: Long = Long.MAX_VALUE,
)

sealed interface EcosystemEvent {
    data class EntityPublished(val entity: EcosystemEntity) : EcosystemEvent
    data class ReceiptRecorded(val receipt: CrossAppActionReceipt) : EcosystemEvent
    data class ReceiptRolledBack(val receiptId: String, val ok: Boolean) : EcosystemEvent
    data class DeepLinkRequested(val deepLink: String, val source: String) : EcosystemEvent
}

data class CrossAppActionRequest(
    val actionId: String,
    val params: Map<String, String> = emptyMap(),
    val source: String = "shell",
)

fun interface CrossAppActionHandler {
    suspend fun execute(request: CrossAppActionRequest): CrossAppActionReceipt?
}

/**
 * Pure-JVM reactive bus uniting sub-apps, voice assistant, share targets, At-a-Glance,
 * Smart Feed, and connectors without coupling modules to each other or Android Context.
 */
object FaserfEcosystemBus {
    private val _events = MutableSharedFlow<EcosystemEvent>(replay = 0, extraBufferCapacity = 64)
    val events: SharedFlow<EcosystemEvent> = _events.asSharedFlow()

    private val _insights = MutableStateFlow<List<ProactiveShellInsight>>(emptyList())
    val insights: StateFlow<List<ProactiveShellInsight>> = _insights.asStateFlow()

    private val _recentReceipts = MutableStateFlow<List<CrossAppActionReceipt>>(emptyList())
    val recentReceipts: StateFlow<List<CrossAppActionReceipt>> = _recentReceipts.asStateFlow()

    private val handlers = ConcurrentHashMap<String, CrossAppActionHandler>()

    fun publishEntity(entity: EcosystemEntity) {
        _events.tryEmit(EcosystemEvent.EntityPublished(entity))
    }

    fun recordReceipt(receipt: CrossAppActionReceipt) {
        val updated = (listOf(receipt) + _recentReceipts.value.filterNot { it.id == receipt.id }).take(25)
        _recentReceipts.value = updated
        _events.tryEmit(EcosystemEvent.ReceiptRecorded(receipt))
    }

    fun markReceiptRolledBack(receiptId: String, ok: Boolean) {
        if (ok) {
            _recentReceipts.value = _recentReceipts.value.filterNot { it.id == receiptId }
        }
        _events.tryEmit(EcosystemEvent.ReceiptRolledBack(receiptId, ok))
    }

    fun upsertInsight(insight: ProactiveShellInsight, nowMs: Long = System.currentTimeMillis()) {
        val active = (_insights.value.filterNot { it.id == insight.id } + insight)
            .filter { it.expiresAtMs > nowMs }
            .sortedByDescending { it.priority }
            .take(12)
        _insights.value = active
    }

    fun removeInsight(id: String) {
        _insights.value = _insights.value.filterNot { it.id == id }
    }

    fun requestDeepLink(deepLink: String, source: String) {
        _events.tryEmit(EcosystemEvent.DeepLinkRequested(deepLink, source))
    }

    fun registerActionHandler(actionId: String, handler: CrossAppActionHandler) {
        handlers[actionId.trim().lowercase()] = handler
    }

    fun unregisterActionHandler(actionId: String) {
        handlers.remove(actionId.trim().lowercase())
    }

    suspend fun dispatchAction(request: CrossAppActionRequest): CrossAppActionReceipt? {
        val handler = handlers[request.actionId.trim().lowercase()] ?: return null
        val receipt = handler.execute(request) ?: return null
        recordReceipt(receipt)
        return receipt
    }

    fun clearForTesting() {
        _insights.value = emptyList()
        _recentReceipts.value = emptyList()
        handlers.clear()
    }
}
