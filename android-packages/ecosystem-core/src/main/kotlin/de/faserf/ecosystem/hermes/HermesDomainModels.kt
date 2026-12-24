// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

/** Result wrapper distinguishing live network data from offline cache fallbacks. */
data class DomainResult<T>(val data: T, val fromCache: Boolean = false, val error: String? = null)

data class HermesCapabilities(val enabled: Set<String> = emptySet(), val mcphubConnected: Boolean = false) {
    fun has(capability: String): Boolean = enabled.contains(capability.trim().lowercase())
}

data class HermesChatAction(
    val actionId: String,
    val label: String,
    val destructive: Boolean = false,
    val copyText: String? = null,
    val confirmToken: String? = null,
    val resolvedBy: String? = null,
    val resolvedStatus: String? = null,
)

data class HermesChatThread(
    val id: String,
    val title: String,
    val specialist: String = "hermes",
    val unreadCount: Int = 0,
    val lastMessage: String = "",
    val updatedAtMs: Long = 0L,
    val badge: String = "",
    val pinnedCard: String? = null,
    val roleLevel: Int = 10,
)

data class HermesChatMessage(
    val id: String,
    val threadId: String,
    val role: String,
    val content: String,
    val createdAtMs: Long = 0L,
    val queuedOffline: Boolean = false,
    val expandableDetails: String? = null,
    val actions: List<HermesChatAction> = emptyList(),
    val resolvedBy: String? = null,
    val occurrenceCount: Int = 1,
)

data class FleetServiceHealth(
    val id: String,
    val name: String,
    val group: String,
    val status: String,
    val latencyMs: Int? = null,
    val detail: String = "",
)

data class FleetCronJob(
    val id: String,
    val name: String,
    val schedule: String,
    val lastStatus: String = "ok",
    val nextRun: String = "",
)

data class HermesFleetStatus(
    val services: List<FleetServiceHealth> = emptyList(),
    val crons: List<FleetCronJob> = emptyList(),
    val containersRunning: Int = 0,
    val containersTotal: Int = 0,
)

data class AgyNodeQuota(
    val node: String,
    val activeAccount: String = "",
    val running: Boolean = false,
    val agentsRunning: Int = 0,
    val geminiWeeklyRem: Int = 0,
    val geminiWeeklyReset: String = "",
    val gemini5hRem: Int = 0,
    val gemini5hReset: String = "",
    val claudeWeeklyRem: Int = 0,
    val claude5hRem: Int = 0,
    val tosStatus: String = "ok",
)

data class AgyTaskItem(
    val id: String,
    val node: String,
    val title: String,
    val status: String,
    val summary: String = "",
)

data class AgyOverview(
    val nodes: List<AgyNodeQuota> = emptyList(),
    val tasks: List<AgyTaskItem> = emptyList(),
    val cliVersion: String = "",
)

data class HermesRoutineStep(val label: String, val target: String = "", val action: String = "")

data class HermesRoutine(
    val id: String,
    val name: String,
    val category: String = "scene",
    val schedule: String = "manual",
    val enabled: Boolean = true,
    val steps: List<HermesRoutineStep> = emptyList(),
)

data class HermesTimerItem(val id: String, val label: String, val remainingSeconds: Int, val state: String = "running")

data class NewsArticle(
    val id: String,
    val title: String,
    val source: String,
    val category: String,
    val summary: String = "",
    val body: String = "",
    val url: String = "",
    val publishedAt: String = "",
    val saved: Boolean = false,
)

data class DailyBriefing(val title: String, val summary: String, val bulletPoints: List<String> = emptyList(), val updatedAt: String = "")

data class NewsBundle(val briefing: DailyBriefing? = null, val articles: List<NewsArticle> = emptyList())

data class PaseoSession(
    val id: String,
    val title: String,
    val node: String,
    val status: String,
    val repo: String = "",
    val lastOutput: String = "",
)

data class PullRequestSummary(
    val id: String,
    val repo: String,
    val title: String,
    val checkStatus: String = "pending",
    val url: String = "",
)

data class CodingFleetSnapshot(val sessions: List<PaseoSession> = emptyList(), val pullRequests: List<PullRequestSummary> = emptyList())

data class AgoraSpecialist(val id: String, val name: String, val role: String, val status: String = "idle")

data class AgoraThread(
    val id: String,
    val title: String,
    val topic: String = "",
    val participants: List<String> = emptyList(),
    val lastMessage: String = "",
    val status: String = "active",
)

data class AgoraKanbanTask(val id: String, val title: String, val column: String, val assignee: String = "")

data class AgoraSnapshot(
    val specialists: List<AgoraSpecialist> = emptyList(),
    val threads: List<AgoraThread> = emptyList(),
    val tasks: List<AgoraKanbanTask> = emptyList(),
)

data class MemoryEntry(
    val id: String,
    val title: String,
    val content: String,
    val score: Float = 1f,
    val pinned: Boolean = false,
    val tags: List<String> = emptyList(),
)

data class ActionReceipt(val id: String, val action: String, val status: String, val timestamp: String = "", val reversible: Boolean = false)

data class MemorySnapshot(val entries: List<MemoryEntry> = emptyList(), val receipts: List<ActionReceipt> = emptyList())

data class AssetAllocationSlice(val category: String, val valueEur: Double, val sharePercent: Double)

data class FinanceAccount(val id: String, val name: String, val type: String, val balanceEur: Double)

data class FinanceSummary(
    val netWorthEur: Double = 0.0,
    val monthlyCashflowEur: Double = 0.0,
    val savingsRatePercent: Double = 0.0,
    val monthlyDeltaPercent: Double = 0.0,
    val allocations: List<AssetAllocationSlice> = emptyList(),
    val accounts: List<FinanceAccount> = emptyList(),
)

data class GameDiscoverItem(
    val id: String,
    val title: String,
    val platform: String,
    val genre: String = "",
    val releaseYear: Int = 0,
    val rating: Double = 0.0,
    val status: String = "available",
)

data class ShopDraftItem(
    val id: String,
    val title: String,
    val language: String = "EN",
    val priceEur: Double = 0.0,
    val status: String = "draft",
    val qaScore: Int = 0,
)

data class OmniDeskState(
    val keyboardProfile: String = "Gaming",
    val pollingRateHz: Int = 8000,
    val rapidTriggerMm: Float = 0.3f,
    val deskGlowEnabled: Boolean = true,
    val deskGlowBrightness: Float = 0.7f,
    val deskGlowScene: String = "Focus",
    val ambilightEnabled: Boolean = true,
    val ambilightMode: String = "Screen Sync",
)

data class PwaAppEntry(
    val id: String,
    val title: String,
    val url: String,
    val category: String = "panel",
    val description: String = "",
    val pinned: Boolean = false,
)
