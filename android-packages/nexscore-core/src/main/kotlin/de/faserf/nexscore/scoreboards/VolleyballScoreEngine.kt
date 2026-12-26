// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import de.faserf.nexscore.core.UndoRedoStack
import kotlin.math.abs

enum class VolleyballType { INDOOR, BEACH }

enum class VolleyballRuleSet { DVV, BVV, BEACH }

enum class VolleyballSide {
    LEFT,
    RIGHT;

    fun flip(): VolleyballSide = if (this == LEFT) RIGHT else LEFT
}

data class VolleyballRules(
    val setsToWin: Int,
    val pointsPerSet: Int,
    val decidingSetPoints: Int,
    val switchSidesEvery: Int,
    val timeoutsPerSet: Int,
    val playAllSets: Boolean = false,
) {
    val maxSets: Int get() = setsToWin * 2 - 1

    val decidingSwitchSidesEvery: Int
        get() = if (switchSidesEvery > 0 && decidingSetPoints <= 15) 5 else switchSidesEvery

    val midSetSideSwitchPoints: Int
        get() = if (decidingSetPoints <= 15) 8 else 13

    companion object {
        /** DVV indoor: Best-of-5, 25 pts (deciding set 5 to 15), 2 timeouts per set. */
        fun dvv(setsToWin: Int = 3): VolleyballRules = VolleyballRules(
            setsToWin = setsToWin,
            pointsPerSet = 25,
            decidingSetPoints = 15,
            switchSidesEvery = 0,
            timeoutsPerSet = 2,
            playAllSets = false,
        )

        /** BVV Freizeitliga: fixed 3 sets all to 25 pts, 2 timeouts per set. */
        fun bvv(): VolleyballRules = VolleyballRules(
            setsToWin = 2,
            pointsPerSet = 25,
            decidingSetPoints = 25,
            switchSidesEvery = 0,
            timeoutsPerSet = 2,
            playAllSets = true,
        )

        /** Beach: Best-of-3, 21 pts (switch every 7), deciding set 15 (switch every 5), 1 timeout per set. */
        fun beach(setsToWin: Int = 2): VolleyballRules = VolleyballRules(
            setsToWin = setsToWin,
            pointsPerSet = 21,
            decidingSetPoints = 15,
            switchSidesEvery = 7,
            timeoutsPerSet = 1,
            playAllSets = false,
        )
    }
}

data class VolleyballPoint(
    val scorer: String,
    val server: String,
    val scoreA: Int,
    val scoreB: Int,
    val timestampIso: String = "",
)

data class VolleyballTimeout(
    val team: String,
    val scoreA: Int,
    val scoreB: Int,
    val timestampIso: String = "",
)

data class SignaturePoint(
    val x: Float,
    val y: Float,
    val isStrokeStart: Boolean = false,
)

data class SignaturePath(
    val signerRole: String,
    val signerName: String,
    val points: List<SignaturePoint> = emptyList(),
) {
    val isSigned: Boolean get() = points.isNotEmpty()
}

data class VolleyballHandSignal(
    val id: String,
    val title: String,
    val emoji: String,
    val description: String,
)

data class VolleyballSet(
    val scoreA: Int = 0,
    val scoreB: Int = 0,
    val timeoutsTakenA: Int = 0,
    val timeoutsTakenB: Int = 0,
    val isFinished: Boolean = false,
    val sideSwitches: Int = 0,
    val midSetSideSwitchDone: Boolean = false,
    val startedAtIso: String? = null,
    val endedAtIso: String? = null,
    val pointHistory: List<VolleyballPoint> = emptyList(),
    val timeouts: List<VolleyballTimeout> = emptyList(),
)

data class VolleyballGameState(
    val type: VolleyballType = VolleyballType.INDOOR,
    val ruleSet: VolleyballRuleSet = VolleyballRuleSet.DVV,
    val rules: VolleyballRules = VolleyballRules.dvv(),
    val teamAName: String = "Team A",
    val teamBName: String = "Team B",
    val teamAPlayers: List<String> = emptyList(),
    val teamBPlayers: List<String> = emptyList(),
    val sets: List<VolleyballSet> = listOf(VolleyballSet()),
    val currentSetIndex: Int = 0,
    val matchFinished: Boolean = false,
    val earlyFinished: Boolean = false,
    val pendingContinue: Boolean = false,
    val pendingSideSwitch: Boolean = false,
    val server: String? = null,
    val teamASide: VolleyballSide = VolleyballSide.LEFT,
    val matchStartedAtIso: String? = null,
    val matchEndedAtIso: String? = null,
) {
    val currentSet: VolleyballSet get() = sets[currentSetIndex]
    val setsWonA: Int get() = sets.count { it.isFinished && it.scoreA > it.scoreB }
    val setsWonB: Int get() = sets.count { it.isFinished && it.scoreB > it.scoreA }
    val totalPointsA: Int get() = sets.sumOf { it.scoreA }
    val totalPointsB: Int get() = sets.sumOf { it.scoreB }

    val leaguePoints: Pair<Int, Int>
        get() {
            if (!matchFinished && !earlyFinished) return 0 to 0
            val sA = setsWonA
            val sB = setsWonB
            if (ruleSet == VolleyballRuleSet.BVV) {
                return when {
                    sA > sB && sB == 0 -> 3 to 0
                    sA > sB -> 2 to 1
                    sB > sA && sA == 0 -> 0 to 3
                    sB > sA -> 1 to 2
                    else -> 0 to 0
                }
            }
            if (rules.setsToWin == 3) {
                if (sA == 3) return if (sB <= 1) 3 to 0 else 2 to 1
                if (sB == 3) return if (sA <= 1) 0 to 3 else 1 to 2
            }
            return when {
                sA > sB -> 3 to 0
                sB > sA -> 0 to 3
                else -> 0 to 0
            }
        }
}

data class VolleyballMatchReport(
    val teamAName: String,
    val teamBName: String,
    val ruleSet: VolleyballRuleSet,
    val setsScore: String,
    val setScores: List<String>,
    val leaguePointsA: Int,
    val leaguePointsB: Int,
    val totalPointsA: Int,
    val totalPointsB: Int,
    val totalTimeoutsA: Int,
    val totalTimeoutsB: Int,
    val totalSideSwitches: Int,
    val signatures: List<SignaturePath>,
    val summaryText: String,
)

/**
 * Full-featured Volleyball scoreboard engine supporting:
 * - DVV indoor Bo5 (25/15, 2 TO, mid-set switch at 8 in deciding set)
 * - BVV Freizeitliga fixed 3x25 (2 TO)
 * - Beach Bo3 (21/15, 1 TO, auto side-switch every 7/5 pts)
 * - Serve/timeout timeline, referee hand signals, signature paths, and match report builder.
 */
class VolleyballScoreEngine(
    initialState: VolleyballGameState = VolleyballGameState(),
    maxHistory: Int = UndoRedoStack.DEFAULT_MAX_HISTORY,
) {
    private var history: UndoRedoStack<VolleyballGameState> = UndoRedoStack.of(initialState, maxHistory)

    val state: VolleyballGameState get() = history.current
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun setupMatch(
        ruleSet: VolleyballRuleSet,
        teamAName: String,
        teamBName: String,
        teamAPlayers: List<String> = emptyList(),
        teamBPlayers: List<String> = emptyList(),
        initialSide: VolleyballSide = VolleyballSide.LEFT,
        initialServer: String? = null,
        startedAtIso: String? = null,
    ) {
        val type = if (ruleSet == VolleyballRuleSet.BEACH) VolleyballType.BEACH else VolleyballType.INDOOR
        val rules = when (ruleSet) {
            VolleyballRuleSet.DVV -> VolleyballRules.dvv()
            VolleyballRuleSet.BVV -> VolleyballRules.bvv()
            VolleyballRuleSet.BEACH -> VolleyballRules.beach()
        }
        history = history.reset(
            VolleyballGameState(
                type = type,
                ruleSet = ruleSet,
                rules = rules,
                teamAName = teamAName,
                teamBName = teamBName,
                teamAPlayers = teamAPlayers,
                teamBPlayers = teamBPlayers,
                sets = listOf(VolleyballSet(startedAtIso = startedAtIso)),
                teamASide = initialSide,
                server = initialServer,
                matchStartedAtIso = startedAtIso,
            ),
        )
    }

    fun setServer(team: String?) {
        require(team == null || team == TEAM_A || team == TEAM_B) { "Server must be A, B, or null" }
        history = history.push(state.copy(server = team))
    }

    fun addPoint(team: String, timestampIso: String = ""): Boolean {
        require(team == TEAM_A || team == TEAM_B) { "Team must be A or B" }
        if (state.matchFinished) return false

        val currentSet = state.currentSet
        val nextScoreA = currentSet.scoreA + if (team == TEAM_A) 1 else 0
        val nextScoreB = currentSet.scoreB + if (team == TEAM_B) 1 else 0
        val point = VolleyballPoint(
            scorer = team,
            server = state.server ?: team,
            scoreA = nextScoreA,
            scoreB = nextScoreB,
            timestampIso = timestampIso,
        )

        val isDecidingSet = state.currentSetIndex == state.rules.maxSets - 1
        val targetPoints = if (isDecidingSet) state.rules.decidingSetPoints else state.rules.pointsPerSet
        val setFinished = (nextScoreA >= targetPoints || nextScoreB >= targetPoints) &&
            abs(nextScoreA - nextScoreB) >= 2

        var sideSwitches = currentSet.sideSwitches
        var midSetDone = currentSet.midSetSideSwitchDone
        var pendingSideSwitch = state.pendingSideSwitch
        var nextSide = state.teamASide

        if (!setFinished) {
            if (state.type == VolleyballType.BEACH) {
                val interval = if (isDecidingSet) state.rules.decidingSwitchSidesEvery else state.rules.switchSidesEvery
                val totalPoints = nextScoreA + nextScoreB
                if (interval > 0 && totalPoints > 0 && totalPoints % interval == 0) {
                    sideSwitches += 1
                    nextSide = nextSide.flip()
                    pendingSideSwitch = true
                }
            } else if (isDecidingSet && !midSetDone) {
                val lead = maxOf(nextScoreA, nextScoreB)
                if (lead >= state.rules.midSetSideSwitchPoints) {
                    midSetDone = true
                    sideSwitches += 1
                    nextSide = nextSide.flip()
                    pendingSideSwitch = true
                }
            }
        }

        val updatedSet = currentSet.copy(
            scoreA = nextScoreA,
            scoreB = nextScoreB,
            isFinished = setFinished,
            sideSwitches = sideSwitches,
            midSetSideSwitchDone = midSetDone,
            endedAtIso = if (setFinished) timestampIso.ifEmpty { null } else null,
            pointHistory = currentSet.pointHistory + point,
        )
        val updatedSets = state.sets.toMutableList().apply { set(state.currentSetIndex, updatedSet) }
        var nextState = state.copy(
            sets = updatedSets,
            server = team,
            teamASide = nextSide,
            pendingSideSwitch = pendingSideSwitch,
        )

        if (setFinished) {
            val setsWonA = nextState.setsWonA
            val setsWonB = nextState.setsWonB
            val finishedCount = nextState.sets.count { it.isFinished }
            val hasReachedWin = setsWonA >= state.rules.setsToWin || setsWonB >= state.rules.setsToWin
            val allSetsPlayed = finishedCount >= state.rules.maxSets

            if (state.rules.playAllSets) {
                if (allSetsPlayed) {
                    nextState = nextState.copy(matchFinished = true, matchEndedAtIso = timestampIso.ifEmpty { null })
                } else {
                    nextState = advanceToNextSet(nextState, timestampIso)
                }
            } else if (hasReachedWin) {
                nextState = nextState.copy(
                    matchFinished = true,
                    pendingContinue = !allSetsPlayed,
                    matchEndedAtIso = timestampIso.ifEmpty { null },
                )
            } else {
                nextState = advanceToNextSet(nextState, timestampIso)
            }
        }

        history = history.push(nextState)
        return true
    }

    fun removePoint(team: String): Boolean {
        require(team == TEAM_A || team == TEAM_B) { "Team must be A or B" }
        if (state.matchFinished) return false
        val currentSet = state.currentSet
        if (team == TEAM_A && currentSet.scoreA == 0) return false
        if (team == TEAM_B && currentSet.scoreB == 0) return false

        val trimmedHistory = currentSet.pointHistory.dropLast(1)
        val prevServer = trimmedHistory.lastOrNull()?.scorer
        val updatedSet = currentSet.copy(
            scoreA = if (team == TEAM_A) currentSet.scoreA - 1 else currentSet.scoreA,
            scoreB = if (team == TEAM_B) currentSet.scoreB - 1 else currentSet.scoreB,
            pointHistory = trimmedHistory,
        )
        val updatedSets = state.sets.toMutableList().apply { set(state.currentSetIndex, updatedSet) }
        history = history.push(state.copy(sets = updatedSets, server = prevServer))
        return true
    }

    fun takeTimeout(team: String, timestampIso: String = ""): Boolean {
        require(team == TEAM_A || team == TEAM_B) { "Team must be A or B" }
        if (state.matchFinished || state.currentSet.isFinished) return false
        val currentSet = state.currentSet
        val taken = if (team == TEAM_A) currentSet.timeoutsTakenA else currentSet.timeoutsTakenB
        if (taken >= state.rules.timeoutsPerSet) return false

        val timeout = VolleyballTimeout(team, currentSet.scoreA, currentSet.scoreB, timestampIso)
        val updatedSet = currentSet.copy(
            timeoutsTakenA = if (team == TEAM_A) currentSet.timeoutsTakenA + 1 else currentSet.timeoutsTakenA,
            timeoutsTakenB = if (team == TEAM_B) currentSet.timeoutsTakenB + 1 else currentSet.timeoutsTakenB,
            timeouts = currentSet.timeouts + timeout,
        )
        val updatedSets = state.sets.toMutableList().apply { set(state.currentSetIndex, updatedSet) }
        history = history.push(state.copy(sets = updatedSets))
        return true
    }

    fun confirmSideSwitch() {
        history = history.push(state.copy(pendingSideSwitch = false))
    }

    fun continuePlayingRemainingSets(timestampIso: String = ""): Boolean {
        if (!state.pendingContinue) return false
        val resumed = state.copy(matchFinished = false, pendingContinue = false, matchEndedAtIso = null)
        history = history.push(advanceToNextSet(resumed, timestampIso))
        return true
    }

    fun confirmMatchFinished() {
        history = history.push(state.copy(pendingContinue = false))
    }

    fun finishMatchEarly(endedAtIso: String = "") {
        if (state.matchFinished) return
        history = history.push(
            state.copy(matchFinished = true, earlyFinished = true, matchEndedAtIso = endedAtIso.ifEmpty { null }),
        )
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

    private fun advanceToNextSet(current: VolleyballGameState, timestampIso: String): VolleyballGameState {
        val nextSet = VolleyballSet(startedAtIso = timestampIso.ifEmpty { null })
        return current.copy(
            sets = current.sets + nextSet,
            currentSetIndex = current.currentSetIndex + 1,
            teamASide = current.teamASide.flip(),
            pendingSideSwitch = false,
        )
    }

    companion object {
        const val TEAM_A = "A"
        const val TEAM_B = "B"

        val HAND_SIGNALS: List<VolleyballHandSignal> = listOf(
            VolleyballHandSignal("serve", "Authorization to Serve", "🏐➡️", "Move hand to indicate direction of service."),
            VolleyballHandSignal("team_to_serve", "Team to Serve", "🙋‍♂️", "Extend arm to the side of the serving team."),
            VolleyballHandSignal("change_sides", "Change of Courts", "🔄", "Raise forearms front and back and twist around body."),
            VolleyballHandSignal("timeout", "Time-out", "⏱️", "Form a T shape with palm over fingers of the other hand."),
            VolleyballHandSignal("substitution", "Substitution", "🔁", "Circular motion of forearms around each other."),
            VolleyballHandSignal("ball_in", "Ball In", "⬇️⭕", "Point arm and fingers toward the floor inside court."),
            VolleyballHandSignal("ball_out", "Ball Out", "⬆️❌", "Raise forearms vertically with open palms facing body."),
            VolleyballHandSignal("touch", "Ball Touched", "🖐️", "Brush palm of one hand over vertical fingers of the other."),
            VolleyballHandSignal("net_touch", "Net Touch", "🕸️", "Indicate the relevant side of the net."),
            VolleyballHandSignal("over_net", "Reaching Beyond Net", "✋⬆️", "Place a hand above the net with palm facing downward."),
            VolleyballHandSignal("four_hits", "Four Hits", "4️⃣", "Raise four fingers spread open."),
            VolleyballHandSignal("double_hit", "Double Contact", "2️⃣", "Raise two fingers spread open."),
            VolleyballHandSignal("rotation_fault", "Positional / Rotational Fault", "🔄⚠️", "Make a circular motion with the index finger."),
            VolleyballHandSignal("held_ball", "Catch / Held Ball", "🤲", "Slowly lift forearm with palm facing upward."),
        )

        fun buildMatchReportSummary(
            state: VolleyballGameState,
            signatures: List<SignaturePath> = emptyList(),
        ): VolleyballMatchReport {
            val (lpA, lpB) = state.leaguePoints
            val setScores = state.sets.map { "${it.scoreA}:${it.scoreB}" }
            val setsScore = "${state.setsWonA}:${state.setsWonB}"
            val totalTimeoutsA = state.sets.sumOf { it.timeoutsTakenA }
            val totalTimeoutsB = state.sets.sumOf { it.timeoutsTakenB }
            val totalSideSwitches = state.sets.sumOf { it.sideSwitches }
            val summaryText = buildString {
                appendLine("${state.teamAName} vs ${state.teamBName} (${state.ruleSet.name})")
                appendLine("Sets: $setsScore (${setScores.joinToString(", ")})")
                appendLine("Total points: ${state.totalPointsA}:${state.totalPointsB}")
                appendLine("League points: $lpA:$lpB")
                appendLine("Timeouts: $totalTimeoutsA:$totalTimeoutsB | Side switches: $totalSideSwitches")
                if (signatures.isNotEmpty()) {
                    val signedRoles = signatures.filter { it.isSigned }.joinToString(", ") { "${it.signerRole}:${it.signerName}" }
                    append("Signatures: $signedRoles")
                }
            }.trimEnd()

            return VolleyballMatchReport(
                teamAName = state.teamAName,
                teamBName = state.teamBName,
                ruleSet = state.ruleSet,
                setsScore = setsScore,
                setScores = setScores,
                leaguePointsA = lpA,
                leaguePointsB = lpB,
                totalPointsA = state.totalPointsA,
                totalPointsB = state.totalPointsB,
                totalTimeoutsA = totalTimeoutsA,
                totalTimeoutsB = totalTimeoutsB,
                totalSideSwitches = totalSideSwitches,
                signatures = signatures,
                summaryText = summaryText,
            )
        }
    }
}
