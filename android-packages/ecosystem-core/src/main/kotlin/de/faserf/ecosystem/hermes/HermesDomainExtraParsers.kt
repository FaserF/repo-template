// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

import de.faserf.ecosystem.hermes.HermesDomainParsers.arrayOf
import de.faserf.ecosystem.hermes.HermesDomainParsers.objects
import de.faserf.ecosystem.hermes.HermesDomainParsers.str
import org.json.JSONObject

/** Secondary domain JSON parsers (routines, news, coding fleet, agora, memory, finance, shop, games, pwa). */
internal object HermesDomainExtraParsers {
    fun parseRoutines(json: JSONObject): Pair<List<HermesRoutine>, List<HermesTimerItem>> {
        val routines = json.arrayOf("routines", "flows", "items").objects().map { o ->
            val steps = o.arrayOf("steps").objects().map { s ->
                HermesRoutineStep(s.str("label", "name", default = "Step"), s.str("target"), s.str("action"))
            }
            HermesRoutine(
                id = o.str("id", "routine_id", "playbook_id"),
                name = o.str("name", "title", default = "Routine"),
                category = o.str("category", default = "scene"),
                schedule = o.str("schedule", default = "manual"),
                enabled = o.optBoolean("enabled", true),
                steps = steps,
            )
        }
        val timers = json.arrayOf("timers").objects().map { o ->
            HermesTimerItem(o.str("id", "timer_id"), o.str("label", "name", default = "Timer"), o.optInt("remaining_seconds", 0), o.str("state", "status", default = "running"))
        }
        return routines to timers
    }

    fun parseNews(json: JSONObject): NewsBundle {
        val briefing = json.optJSONObject("briefing")?.let { b ->
            val bullets = b.arrayOf("bullets", "bullet_points")
            DailyBriefing(
                title = b.str("title", default = "Daily Briefing"),
                summary = b.str("summary"),
                bulletPoints = (0 until bullets.length()).mapNotNull { i -> bullets.optString(i).takeIf(String::isNotBlank) },
                updatedAt = b.str("updated_at"),
            )
        }
        val articles = json.arrayOf("articles", "items", "feed").objects().map { o ->
            NewsArticle(
                id = o.str("id", "url"),
                title = o.str("title", default = "Story"),
                source = o.str("source", default = "News"),
                category = o.str("category", default = "Top"),
                summary = o.str("summary", "description"),
                body = o.str("body", "content"),
                url = o.str("url"),
                publishedAt = o.str("published_at"),
                saved = o.optBoolean("saved", false),
            )
        }
        return NewsBundle(briefing = briefing, articles = articles)
    }

    fun parseCodingFleet(json: JSONObject): CodingFleetSnapshot {
        val sessions = json.arrayOf("sessions", "agents").objects().map { o ->
            PaseoSession(o.str("id", "agent_id"), o.str("title", "name", default = "Session"), o.str("node", "worker", default = "worker"), o.str("status", "state", default = "idle"), o.str("repo"), o.str("last_output", "summary"))
        }
        val prs = json.arrayOf("pull_requests", "prs").objects().map { o ->
            PullRequestSummary(o.str("id", "number"), o.str("repo"), o.str("title", default = "PR"), o.str("check_status", "status", default = "pending"), o.str("url"))
        }
        return CodingFleetSnapshot(sessions = sessions, pullRequests = prs)
    }

    fun parseAgora(json: JSONObject): AgoraSnapshot {
        val specialists = json.arrayOf("specialists", "workers").objects().map { o ->
            AgoraSpecialist(o.str("id", "name"), o.str("name", default = "Agent"), o.str("role"), o.str("status", default = "idle"))
        }
        val threads = json.arrayOf("threads", "projects", "motions").objects().map { o ->
            val participantsArr = o.arrayOf("participants")
            AgoraThread(
                id = o.str("id", "name"),
                title = o.str("title", "name", default = "Council"),
                topic = o.str("topic", "summary"),
                participants = (0 until participantsArr.length()).mapNotNull { i -> participantsArr.optString(i).takeIf(String::isNotBlank) },
                lastMessage = o.str("last_message"),
                status = o.str("status", default = "active"),
            )
        }
        val tasks = json.arrayOf("tasks", "kanban").objects().map { o ->
            AgoraKanbanTask(o.str("id"), o.str("title", default = "Task"), o.str("column", "status", default = "todo"), o.str("assignee"))
        }
        return AgoraSnapshot(specialists = specialists, threads = threads, tasks = tasks)
    }

    fun parseMemory(json: JSONObject): MemorySnapshot {
        val entries = json.arrayOf("results", "memories", "items").objects().map { o ->
            val tagsArr = o.arrayOf("tags")
            MemoryEntry(
                id = o.str("id", "name"),
                title = o.str("title", "name", default = "Memory"),
                content = o.str("content", "snippet", "text"),
                score = o.optDouble("score", 1.0).toFloat(),
                pinned = o.optBoolean("pinned", false),
                tags = (0 until tagsArr.length()).mapNotNull { i -> tagsArr.optString(i).takeIf(String::isNotBlank) },
            )
        }
        val receipts = json.arrayOf("receipts").objects().map { o ->
            ActionReceipt(o.str("id", "receipt_id"), o.str("action", "title", default = "Action"), o.str("status", default = "done"), o.str("timestamp"), o.optBoolean("reversible", false))
        }
        return MemorySnapshot(entries = entries, receipts = receipts)
    }

    fun parseFinance(json: JSONObject): FinanceSummary {
        val allocations = json.arrayOf("allocations", "xray").objects().map { o ->
            AssetAllocationSlice(o.str("category", "name", default = "Other"), o.optDouble("value_eur", 0.0), o.optDouble("share_percent", 0.0))
        }
        val accounts = json.arrayOf("accounts").objects().map { o ->
            FinanceAccount(o.str("id", "name"), o.str("name", default = "Account"), o.str("type", default = "bank"), o.optDouble("balance_eur", 0.0))
        }
        return FinanceSummary(
            netWorthEur = json.optDouble("net_worth_eur", json.optDouble("net_worth", 0.0)),
            monthlyCashflowEur = json.optDouble("monthly_cashflow_eur", 0.0),
            savingsRatePercent = json.optDouble("savings_rate_percent", 0.0),
            monthlyDeltaPercent = json.optDouble("monthly_delta_percent", 0.0),
            allocations = allocations,
            accounts = accounts,
        )
    }

    fun parseGames(json: JSONObject): List<GameDiscoverItem> =
        json.arrayOf("games", "results", "items").objects().map { o ->
            GameDiscoverItem(o.str("id", "title"), o.str("title", default = "Game"), o.str("platform", default = "pc").lowercase(), o.str("genre"), o.optInt("release_year", 0), o.optDouble("rating", 0.0), o.str("status", default = "available"))
        }

    fun parseShopDrafts(json: JSONObject): List<ShopDraftItem> =
        json.arrayOf("drafts", "items").objects().map { o ->
            ShopDraftItem(o.str("id"), o.str("title", default = "Draft"), o.str("language", default = "EN"), o.optDouble("price_eur", 0.0), o.str("status", default = "draft"), o.optInt("qa_score", 0))
        }

    fun parsePwaApps(json: JSONObject): List<PwaAppEntry> =
        json.arrayOf("apps", "items").objects().map { o ->
            PwaAppEntry(o.str("id"), o.str("title", "name", default = "Web App"), o.str("url"), o.str("category", default = "panel"), o.str("description"), o.optBoolean("pinned", false))
        }
}
