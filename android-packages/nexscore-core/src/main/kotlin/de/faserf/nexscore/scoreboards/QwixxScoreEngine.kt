// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import de.faserf.nexscore.core.UndoRedoStack

enum class QwixxColor {
    RED,
    YELLOW,
    GREEN,
    BLUE,
}

enum class QwixxVariant {
    ORIGINAL,
    MIXED_COLORS,
    MIXED_NUMBERS,
}

data class QwixxPlayerSheet(
    val crosses: Map<QwixxColor, List<Int>> = emptyMap(),
    val lockedRows: Set<QwixxColor> = emptySet(),
    val misthrows: Int = 0,
) {
    fun crossesInRow(color: QwixxColor): List<Int> = crosses[color].orEmpty()

    fun totalCrossCount(color: QwixxColor): Int =
        crossesInRow(color).size + (if (color in lockedRows) 1 else 0)

    fun rowScore(color: QwixxColor): Int =
        QwixxScoreEngine.calculateTriangularScore(totalCrossCount(color))

    val totalScore: Int
        get() = QwixxColor.entries.sumOf { rowScore(it) } - (misthrows * MISTHROW_PENALTY)

    companion object {
        const val MIN_CROSSES_TO_LOCK = 5
        const val MAX_MISTHROWS = 4
        const val MISTHROW_PENALTY = 5
    }
}

data class QwixxGameState(
    val sheets: Map<String, QwixxPlayerSheet> = emptyMap(),
    val globallyLockedRows: Set<QwixxColor> = emptySet(),
    val variant: QwixxVariant = QwixxVariant.ORIGINAL,
) {
    val isGameOver: Boolean
        get() = globallyLockedRows.size >= 2 ||
            sheets.values.any { it.misthrows >= QwixxPlayerSheet.MAX_MISTHROWS }
}

/**
 * Scoreboard engine for Qwixx with 4 color rows, left-to-right cross validation,
 * row locking after 5+ crosses, 4 misthrows (-5 each), and triangular scoring.
 */
class QwixxScoreEngine(
    initialState: QwixxGameState = QwixxGameState(),
    maxHistory: Int = UndoRedoStack.DEFAULT_MAX_HISTORY,
) {
    private var history: UndoRedoStack<QwixxGameState> = UndoRedoStack.of(initialState, maxHistory)

    val state: QwixxGameState get() = history.current
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun initPlayers(playerIds: List<String>, variant: QwixxVariant = QwixxVariant.ORIGINAL) {
        require(playerIds.isNotEmpty()) { "Qwixx requires at least 1 player" }
        history = history.reset(
            QwixxGameState(
                sheets = playerIds.associateWith { QwixxPlayerSheet() },
                variant = variant,
            ),
        )
    }

    fun setVariant(variant: QwixxVariant) {
        val playerIds = state.sheets.keys.toList()
        history = history.push(
            QwixxGameState(
                sheets = playerIds.associateWith { QwixxPlayerSheet() },
                variant = variant,
            ),
        )
    }

    /**
     * Crosses [number] in [color] for [playerId].
     * Enforces strictly left-to-right progression and requires at least 5 prior crosses
     * before crossing the rightmost (locking) cell, which locks the row globally.
     */
    fun crossNumber(playerId: String, color: QwixxColor, number: Int): Boolean {
        val sheet = state.sheets[playerId] ?: return false
        if (color in state.globallyLockedRows) return false

        val sequence = rowNumbers(color, state.variant)
        val targetIndex = sequence.indexOf(number)
        if (targetIndex < 0) return false

        val currentCrosses = sheet.crossesInRow(color)
        if (currentCrosses.isNotEmpty()) {
            val lastIndex = sequence.indexOf(currentCrosses.last())
            if (targetIndex <= lastIndex) return false
        }

        val isLockCell = targetIndex == sequence.lastIndex
        if (isLockCell && currentCrosses.size < QwixxPlayerSheet.MIN_CROSSES_TO_LOCK) {
            return false
        }

        val updatedCrosses = sheet.crosses + (color to (currentCrosses + number))
        val updatedLocked = if (isLockCell) sheet.lockedRows + color else sheet.lockedRows
        val updatedGlobal = if (isLockCell) state.globallyLockedRows + color else state.globallyLockedRows
        val updatedSheets = state.sheets + (playerId to sheet.copy(crosses = updatedCrosses, lockedRows = updatedLocked))

        history = history.push(state.copy(sheets = updatedSheets, globallyLockedRows = updatedGlobal))
        return true
    }

    fun addMisthrow(playerId: String): Boolean {
        val sheet = state.sheets[playerId] ?: return false
        if (sheet.misthrows >= QwixxPlayerSheet.MAX_MISTHROWS) return false
        val updatedSheets = state.sheets + (playerId to sheet.copy(misthrows = sheet.misthrows + 1))
        history = history.push(state.copy(sheets = updatedSheets))
        return true
    }

    fun lockRow(color: QwixxColor) {
        if (color in state.globallyLockedRows) return
        history = history.push(state.copy(globallyLockedRows = state.globallyLockedRows + color))
    }

    fun updateSheet(playerId: String, sheet: QwixxPlayerSheet) {
        history = history.push(state.copy(sheets = state.sheets + (playerId to sheet)))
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

    fun reset() {
        val ids = state.sheets.keys.toList()
        history = history.reset(
            QwixxGameState(
                sheets = ids.associateWith { QwixxPlayerSheet() },
                variant = state.variant,
            ),
        )
    }

    fun scores(): Map<String, Int> = state.sheets.mapValues { it.value.totalScore }

    fun leaders(): List<String> {
        val currentScores = scores()
        if (currentScores.isEmpty()) return emptyList()
        val maxScore = currentScores.values.max()
        return currentScores.filterValues { it == maxScore }.keys.toList()
    }

    companion object {
        private val MIXED_NUMBER_ROWS: Map<QwixxColor, List<Int>> = mapOf(
            QwixxColor.RED to listOf(5, 7, 11, 9, 12, 3, 8, 10, 2, 6, 4),
            QwixxColor.YELLOW to listOf(8, 2, 10, 5, 7, 3, 12, 11, 4, 9, 6),
            QwixxColor.GREEN to listOf(11, 5, 9, 12, 3, 4, 8, 7, 2, 10, 6),
            QwixxColor.BLUE to listOf(6, 10, 3, 11, 4, 5, 8, 12, 9, 2, 7),
        )

        fun rowNumbers(color: QwixxColor, variant: QwixxVariant = QwixxVariant.ORIGINAL): List<Int> {
            if (variant == QwixxVariant.MIXED_NUMBERS) {
                return MIXED_NUMBER_ROWS.getValue(color)
            }
            return when (color) {
                QwixxColor.RED, QwixxColor.YELLOW -> (2..12).toList()
                QwixxColor.GREEN, QwixxColor.BLUE -> (12 downTo 2).toList()
            }
        }

        fun calculateTriangularScore(crossCount: Int): Int {
            if (crossCount <= 0) return 0
            return (crossCount * (crossCount + 1)) / 2
        }

        fun getCellColor(row: QwixxColor, number: Int, variant: QwixxVariant): QwixxColor {
            if (variant != QwixxVariant.MIXED_COLORS) return row
            return when (row) {
                QwixxColor.RED -> when (number) {
                    2, 3, 10, 11 -> QwixxColor.RED
                    4, 5, 12 -> QwixxColor.YELLOW
                    6, 7 -> QwixxColor.GREEN
                    else -> QwixxColor.BLUE
                }
                QwixxColor.YELLOW -> when (number) {
                    2, 3, 10, 11 -> QwixxColor.YELLOW
                    4, 5, 12 -> QwixxColor.RED
                    6, 7 -> QwixxColor.BLUE
                    else -> QwixxColor.GREEN
                }
                QwixxColor.GREEN -> when (number) {
                    12, 11, 4, 3 -> QwixxColor.GREEN
                    10, 9, 2 -> QwixxColor.BLUE
                    8, 7 -> QwixxColor.RED
                    else -> QwixxColor.YELLOW
                }
                QwixxColor.BLUE -> when (number) {
                    12, 11, 4, 3 -> QwixxColor.BLUE
                    10, 9, 2 -> QwixxColor.GREEN
                    8, 7 -> QwixxColor.YELLOW
                    else -> QwixxColor.RED
                }
            }
        }
    }
}
