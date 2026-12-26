// SPDX-License-Identifier: MIT
package de.faserf.nexscore.sudoku

import org.json.JSONArray
import org.json.JSONObject

enum class SudokuVariant(
    val size: Int,
    val boxRows: Int,
    val boxCols: Int,
    val hasDiagonals: Boolean = false,
    val hasHyperWindows: Boolean = false,
    val shareCode: Char,
) {
    STANDARD_9X9(9, 3, 3, shareCode = 'S'),
    DIAGONAL_X(9, 3, 3, hasDiagonals = true, shareCode = 'D'),
    HYPER_WINDOKU(9, 3, 3, hasHyperWindows = true, shareCode = 'H'),
    MINI_6X6(6, 2, 3, shareCode = 'M');

    val totalCells: Int get() = size * size
    val boxesPerRow: Int get() = size / boxCols
    val numBoxes: Int get() = (size / boxRows) * (size / boxCols)
}

enum class SudokuMode {
    CLASSIC,
    ZEN,
    TIME_ATTACK,
}

enum class SudokuTheme {
    AETHER,
    ZEN,
    MIDNIGHT,
    CYBERPUNK,
}

enum class SudokuDifficulty(val shareCode: Char) {
    EASY('E'),
    MEDIUM('M'),
    HARD('H'),
    EXPERT('X');

    fun cluesToRemove(variant: SudokuVariant): Int =
        if (variant == SudokuVariant.MINI_6X6) {
            when (this) {
                EASY -> 16
                MEDIUM -> 20
                HARD -> 23
                EXPERT -> 26
            }
        } else {
            when (this) {
                EASY -> 38
                MEDIUM -> 46
                HARD -> 54
                EXPERT -> 60
            }
        }
}

enum class SudokuHint {
    NAKED_SINGLE,
    HIDDEN_ROW,
    HIDDEN_COL,
    HIDDEN_BLOCK,
    REVEAL,
}

data class SudokuHintResult(
    val cellIndex: Int,
    val row: Int,
    val col: Int,
    val value: Int,
    val hint: SudokuHint,
    val explanationArgs: List<String>,
)

data class SudokuCell(
    val row: Int,
    val col: Int,
    val value: Int,
    val currentValue: Int = 0,
    val isOriginal: Boolean,
    val notes: Set<Int> = emptySet(),
    val isError: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("row", row)
        put("col", col)
        put("value", value)
        put("currentValue", currentValue)
        put("isOriginal", isOriginal)
        put("notes", JSONArray(notes.sorted()))
        put("isError", isError)
    }

    companion object {
        fun fromJson(obj: JSONObject): SudokuCell {
            val notesArray = obj.optJSONArray("notes") ?: JSONArray()
            val notes = buildSet {
                for (i in 0 until notesArray.length()) {
                    add(notesArray.getInt(i))
                }
            }
            return SudokuCell(
                row = obj.getInt("row"),
                col = obj.getInt("col"),
                value = obj.getInt("value"),
                currentValue = obj.optInt("currentValue", 0),
                isOriginal = obj.optBoolean("isOriginal", false),
                notes = notes,
                isError = obj.optBoolean("isError", false),
            )
        }
    }
}

data class SudokuStats(
    val gamesPlayed: Int = 0,
    val gamesWon: Int = 0,
    val bestTimeSeconds: Int = 0,
    val averageTimeSeconds: Int = 0,
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
) {
    fun recordGame(won: Boolean, timeSeconds: Int): SudokuStats {
        val newPlayed = gamesPlayed + 1
        val newWon = gamesWon + if (won) 1 else 0
        val newBest = if (won && (bestTimeSeconds == 0 || timeSeconds < bestTimeSeconds)) {
            timeSeconds
        } else {
            bestTimeSeconds
        }
        val newAvg = if (won) {
            if (gamesWon == 0) timeSeconds else ((averageTimeSeconds * gamesWon) + timeSeconds) / newWon
        } else {
            averageTimeSeconds
        }
        val newStreak = if (won) currentStreak + 1 else 0
        val newLongest = maxOf(newStreak, longestStreak)
        return SudokuStats(
            gamesPlayed = newPlayed,
            gamesWon = newWon,
            bestTimeSeconds = newBest,
            averageTimeSeconds = newAvg,
            currentStreak = newStreak,
            longestStreak = newLongest,
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("gamesPlayed", gamesPlayed)
        put("gamesWon", gamesWon)
        put("bestTimeSeconds", bestTimeSeconds)
        put("averageTimeSeconds", averageTimeSeconds)
        put("currentStreak", currentStreak)
        put("longestStreak", longestStreak)
    }

    companion object {
        fun fromJson(obj: JSONObject): SudokuStats = SudokuStats(
            gamesPlayed = obj.optInt("gamesPlayed", 0),
            gamesWon = obj.optInt("gamesWon", 0),
            bestTimeSeconds = obj.optInt("bestTimeSeconds", 0),
            averageTimeSeconds = obj.optInt("averageTimeSeconds", 0),
            currentStreak = obj.optInt("currentStreak", 0),
            longestStreak = obj.optInt("longestStreak", 0),
        )
    }
}

data class SudokuBoardState(
    val grid: List<SudokuCell>,
    val variant: SudokuVariant,
    val difficulty: SudokuDifficulty,
    val mode: SudokuMode = SudokuMode.CLASSIC,
    val theme: SudokuTheme = SudokuTheme.AETHER,
    val mistakes: Int = 0,
    val maxMistakes: Int = 3,
    val timeSeconds: Int = 0,
    val isFinished: Boolean = false,
    val selectedRow: Int? = null,
    val selectedCol: Int? = null,
    val notesMode: Boolean = false,
    val isDailyChallenge: Boolean = false,
    val dailyDate: String? = null,
    val hasUsedHint: Boolean = false,
    val campaignLevelId: Int? = null,
    val highlightedHintCell: Int? = null,
    val lastHint: SudokuHint? = null,
) {
    fun givensArray(): IntArray = IntArray(grid.size) { idx ->
        if (grid[idx].isOriginal) grid[idx].currentValue.takeIf { it > 0 } ?: grid[idx].value else 0
    }

    fun currentValuesArray(): IntArray = IntArray(grid.size) { idx -> grid[idx].currentValue }

    fun solutionValuesArray(): IntArray = IntArray(grid.size) { idx -> grid[idx].value }

    fun clearHint(): SudokuBoardState = copy(highlightedHintCell = null, lastHint = null)

    fun placeValue(row: Int, col: Int, value: Int): SudokuBoardState {
        require(row in 0 until variant.size && col in 0 until variant.size) {
            "Cell ($row, $col) out of bounds for ${variant.name}"
        }
        require(value in 0..variant.size) {
            "Value $value out of bounds for ${variant.name}"
        }
        val idx = row * variant.size + col
        val target = grid[idx]
        if (target.isOriginal) return this

        val updatedGrid = grid.toMutableList()
        if (notesMode && value > 0) {
            val nextNotes = target.notes.toMutableSet()
            if (!nextNotes.add(value)) nextNotes.remove(value)
            updatedGrid[idx] = target.copy(notes = nextNotes)
            return copy(grid = updatedGrid, selectedRow = row, selectedCol = col)
        }

        updatedGrid[idx] = target.copy(currentValue = value, notes = emptySet())
        val validated = SudokuSolverAndAnalyzer.validateCells(updatedGrid, variant)
        val isMistake = value > 0 && value != target.value
        val nextMistakes = mistakes + if (isMistake) 1 else 0
        val solved = validated.all { it.currentValue == it.value && !it.isError }
        return copy(
            grid = validated,
            mistakes = nextMistakes,
            isFinished = solved,
            selectedRow = row,
            selectedCol = col,
            highlightedHintCell = null,
            lastHint = null,
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("grid", JSONArray(grid.map { it.toJson() }))
        put("variant", variant.name)
        put("difficulty", difficulty.name)
        put("mode", mode.name)
        put("theme", theme.name)
        put("mistakes", mistakes)
        put("maxMistakes", maxMistakes)
        put("timeSeconds", timeSeconds)
        put("isFinished", isFinished)
        put("selectedRow", selectedRow ?: JSONObject.NULL)
        put("selectedCol", selectedCol ?: JSONObject.NULL)
        put("notesMode", notesMode)
        put("isDailyChallenge", isDailyChallenge)
        put("dailyDate", dailyDate ?: JSONObject.NULL)
        put("hasUsedHint", hasUsedHint)
        put("campaignLevelId", campaignLevelId ?: JSONObject.NULL)
        put("highlightedHintCell", highlightedHintCell ?: JSONObject.NULL)
        put("lastHint", lastHint?.name ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(obj: JSONObject): SudokuBoardState {
            val gridArray = obj.getJSONArray("grid")
            val cells = List(gridArray.length()) { SudokuCell.fromJson(gridArray.getJSONObject(it)) }
            return SudokuBoardState(
                grid = cells,
                variant = SudokuVariant.valueOf(obj.optString("variant", SudokuVariant.STANDARD_9X9.name)),
                difficulty = SudokuDifficulty.valueOf(obj.optString("difficulty", SudokuDifficulty.MEDIUM.name)),
                mode = SudokuMode.valueOf(obj.optString("mode", SudokuMode.CLASSIC.name)),
                theme = SudokuTheme.valueOf(obj.optString("theme", SudokuTheme.AETHER.name)),
                mistakes = obj.optInt("mistakes", 0),
                maxMistakes = obj.optInt("maxMistakes", 3),
                timeSeconds = obj.optInt("timeSeconds", 0),
                isFinished = obj.optBoolean("isFinished", false),
                selectedRow = obj.optInt("selectedRow").takeUnless { obj.isNull("selectedRow") },
                selectedCol = obj.optInt("selectedCol").takeUnless { obj.isNull("selectedCol") },
                notesMode = obj.optBoolean("notesMode", false),
                isDailyChallenge = obj.optBoolean("isDailyChallenge", false),
                dailyDate = obj.optString("dailyDate").takeUnless { obj.isNull("dailyDate") || it.isEmpty() },
                hasUsedHint = obj.optBoolean("hasUsedHint", false),
                campaignLevelId = obj.optInt("campaignLevelId").takeUnless { obj.isNull("campaignLevelId") },
                highlightedHintCell = obj.optInt("highlightedHintCell").takeUnless { obj.isNull("highlightedHintCell") },
                lastHint = obj.optString("lastHint")
                    .takeUnless { obj.isNull("lastHint") || it.isEmpty() }
                    ?.let { SudokuHint.valueOf(it) },
            )
        }
    }
}
