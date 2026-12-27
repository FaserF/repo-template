// SPDX-License-Identifier: MIT
package de.faserf.nexscore.boards

enum class BoardDifficulty(val wire: String, val aiElo: Int) {
    EASY("easy", 1000),
    MEDIUM("medium", 1200),
    HARD("hard", 1450),
    ;

    companion object {
        fun fromWire(raw: String?): BoardDifficulty =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: MEDIUM
    }
}

data class BoardCoord(val row: Int, val col: Int)

enum class BoardResult(val wire: String) {
    IN_PROGRESS("in_progress"),
    P1_WIN("p1_win"),
    P2_WIN("p2_win"),
    DRAW("draw"),
}
