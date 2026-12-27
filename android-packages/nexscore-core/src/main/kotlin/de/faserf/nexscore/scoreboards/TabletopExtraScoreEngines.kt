// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import de.faserf.nexscore.core.UndoRedoStack
import org.json.JSONArray
import org.json.JSONObject

// =========================================================================
// Skyjo Scoreboard (2..8P, lowest score wins, ender-doubling penalty)
// =========================================================================

data class SkyjoRound(
    val roundIndex: Int,
    val rawScores: Map<String, Int>,
    val roundEnderId: String? = null,
) {
    /** If the round ender does not have the strictly lowest score and > 0, double their round score. */
    fun effectiveScores(): Map<String, Int> {
        val result = rawScores.toMutableMap()
        if (roundEnderId != null && roundEnderId in rawScores) {
            val enderScore = rawScores.getValue(roundEnderId)
            val hasStrictlyLower = rawScores.all { (pid, sc) -> pid == roundEnderId || enderScore < sc }
            if (enderScore > 0 && !hasStrictlyLower) {
                result[roundEnderId] = enderScore * 2
            }
        }
        return result
    }
}

data class SkyjoState(
    val playerIds: List<String>,
    val rounds: List<SkyjoRound> = emptyList(),
    val targetLimit: Int = 100,
) {
    fun totalScores(): Map<String, Int> {
        val totals = playerIds.associateWith { 0 }.toMutableMap()
        rounds.forEach { r ->
            r.effectiveScores().forEach { (pid, sc) -> totals[pid] = (totals[pid] ?: 0) + sc }
        }
        return totals
    }

    val isGameOver: Boolean get() = totalScores().values.any { it >= targetLimit }
    val leaderId: String? get() = totalScores().minByOrNull { it.value }?.key

    fun toJson(): JSONObject = JSONObject()
        .put("playerIds", JSONArray(playerIds))
        .put("targetLimit", targetLimit)
        .put("rounds", JSONArray(rounds.map { r ->
            JSONObject()
                .put("roundIndex", r.roundIndex)
                .put("roundEnderId", r.roundEnderId ?: JSONObject.NULL)
                .put("rawScores", JSONObject(r.rawScores))
        }))

    companion object {
        fun fromJson(obj: JSONObject): SkyjoState {
            val pArr = obj.optJSONArray("playerIds") ?: JSONArray()
            val pids = List(pArr.length()) { pArr.optString(it) }
            val rArr = obj.optJSONArray("rounds") ?: JSONArray()
            val rounds = (0 until rArr.length()).mapNotNull { i ->
                val ro = rArr.optJSONObject(i) ?: return@mapNotNull null
                val scObj = ro.optJSONObject("rawScores") ?: JSONObject()
                val scMap = buildMap<String, Int> {
                    scObj.keys().forEach { k -> put(k, scObj.optInt(k, 0)) }
                }
                val ender = if (!ro.has("roundEnderId") || ro.isNull("roundEnderId")) null else ro.optString("roundEnderId")
                SkyjoRound(ro.optInt("roundIndex", i + 1), scMap, ender)
            }
            return SkyjoState(pids, rounds, obj.optInt("targetLimit", 100))
        }
    }
}

class SkyjoScoreEngine(initial: SkyjoState) {
    private var history: UndoRedoStack<SkyjoState> = UndoRedoStack.of(initial)
    val state: SkyjoState get() = history.current
    fun addRound(rawScores: Map<String, Int>, roundEnderId: String? = null) {
        val next = state.copy(rounds = state.rounds + SkyjoRound(state.rounds.size + 1, rawScores, roundEnderId))
        history = history.push(next)
    }
    fun undo(): Boolean {
        if (!history.canUndo) return false
        history = history.undo()
        return true
    }
    fun redo(): Boolean {
        if (!history.canRedo) return false
        history = history.redo()
        return true
    }
}

// =========================================================================
// Doppelkopf Scoreboard (4..5P sit-out, Re/Kontra/Solo, Ansagen, Bock)
// =========================================================================

enum class DoppelkopfGameType { NORMAL, HOCHZEIT, ARMUT, DAMENSOLO, BUBENSOLO, FARBSOLO, FLEISCHLOS }

data class DoppelkopfRound(
    val roundIndex: Int,
    val gameType: DoppelkopfGameType,
    val rePlayerIds: Set<String>,
    val reWon: Boolean,
    val baseGameValue: Int = 1,
    val ansagenCount: Int = 0, // Re, Kontra, Keine 90/60/30, Schwarz
    val sonderpunkteRe: Int = 0,
    val sonderpunkteKontra: Int = 0,
    val isBockRound: Boolean = false,
    val sittingOutPlayerId: String? = null,
) {
    fun calculateDeltas(activeFourIds: List<String>): Map<String, Int> {
        val mult = if (isBockRound) 2 else 1
        val core = (baseGameValue + ansagenCount + (if (reWon) sonderpunkteRe - sonderpunkteKontra else sonderpunkteKontra - sonderpunkteRe)) * mult
        val isSolo = rePlayerIds.size == 1
        val deltas = activeFourIds.associateWith { 0 }.toMutableMap()
        if (isSolo) {
            val soloId = rePlayerIds.first()
            val signed = if (reWon) core else -core
            deltas[soloId] = signed * 3
            activeFourIds.filter { it != soloId }.forEach { deltas[it] = -signed }
        } else {
            val signed = if (reWon) core else -core
            activeFourIds.forEach { pid ->
                deltas[pid] = if (pid in rePlayerIds) signed else -signed
            }
        }
        return deltas
    }
}

data class DoppelkopfState(
    val playerIds: List<String>,
    val rounds: List<DoppelkopfRound> = emptyList(),
    val bockRoundsRemaining: Int = 0,
) {
    fun totalScores(): Map<String, Int> {
        val totals = playerIds.associateWith { 0 }.toMutableMap()
        rounds.forEach { r ->
            val active = if (playerIds.size == 5 && r.sittingOutPlayerId != null) {
                playerIds.filterNot { it == r.sittingOutPlayerId }
            } else playerIds.take(4)
            r.calculateDeltas(active).forEach { (pid, d) -> totals[pid] = (totals[pid] ?: 0) + d }
        }
        return totals
    }

    fun toJson(): JSONObject = JSONObject()
        .put("playerIds", JSONArray(playerIds))
        .put("bockRoundsRemaining", bockRoundsRemaining)
        .put("rounds", JSONArray(rounds.map { r ->
            JSONObject()
                .put("roundIndex", r.roundIndex)
                .put("gameType", r.gameType.name)
                .put("rePlayerIds", JSONArray(r.rePlayerIds.toList()))
                .put("reWon", r.reWon)
                .put("baseGameValue", r.baseGameValue)
                .put("ansagenCount", r.ansagenCount)
                .put("sonderpunkteRe", r.sonderpunkteRe)
                .put("sonderpunkteKontra", r.sonderpunkteKontra)
                .put("isBockRound", r.isBockRound)
                .put("sittingOutPlayerId", r.sittingOutPlayerId ?: JSONObject.NULL)
        }))

    companion object {
        fun fromJson(obj: JSONObject): DoppelkopfState {
            val pArr = obj.optJSONArray("playerIds") ?: JSONArray()
            val pids = List(pArr.length()) { pArr.optString(it) }
            val rArr = obj.optJSONArray("rounds") ?: JSONArray()
            val rounds = (0 until rArr.length()).mapNotNull { i ->
                val ro = rArr.optJSONObject(i) ?: return@mapNotNull null
                val reArr = ro.optJSONArray("rePlayerIds") ?: JSONArray()
                val reIds = (0 until reArr.length()).map { reArr.optString(it) }.toSet()
                val gt = runCatching { DoppelkopfGameType.valueOf(ro.optString("gameType")) }.getOrDefault(DoppelkopfGameType.NORMAL)
                val sit = if (!ro.has("sittingOutPlayerId") || ro.isNull("sittingOutPlayerId")) null else ro.optString("sittingOutPlayerId")
                DoppelkopfRound(
                    roundIndex = ro.optInt("roundIndex", i + 1),
                    gameType = gt, rePlayerIds = reIds, reWon = ro.optBoolean("reWon", true),
                    baseGameValue = ro.optInt("baseGameValue", 1),
                    ansagenCount = ro.optInt("ansagenCount", 0),
                    sonderpunkteRe = ro.optInt("sonderpunkteRe", 0),
                    sonderpunkteKontra = ro.optInt("sonderpunkteKontra", 0),
                    isBockRound = ro.optBoolean("isBockRound", false),
                    sittingOutPlayerId = sit,
                )
            }
            return DoppelkopfState(pids, rounds, obj.optInt("bockRoundsRemaining", 0))
        }
    }
}

class DoppelkopfScoreEngine(initial: DoppelkopfState) {
    private var history: UndoRedoStack<DoppelkopfState> = UndoRedoStack.of(initial)
    val state: DoppelkopfState get() = history.current
    fun addRound(round: DoppelkopfRound) {
        val nextBock = if (state.bockRoundsRemaining > 0) state.bockRoundsRemaining - 1 else 0
        val effective = if (state.bockRoundsRemaining > 0) round.copy(isBockRound = true) else round
        history = history.push(state.copy(rounds = state.rounds + effective.copy(roundIndex = state.rounds.size + 1), bockRoundsRemaining = nextBock))
    }
    fun queueBockRounds(count: Int) {
        history = history.push(state.copy(bockRoundsRemaining = (state.bockRoundsRemaining + count).coerceAtLeast(0)))
    }
    fun undo(): Boolean {
        if (!history.canUndo) return false
        history = history.undo()
        return true
    }
    fun redo(): Boolean {
        if (!history.canRedo) return false
        history = history.redo()
        return true
    }
}
