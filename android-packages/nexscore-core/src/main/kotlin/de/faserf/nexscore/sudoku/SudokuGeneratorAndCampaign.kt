// SPDX-License-Identifier: MIT
package de.faserf.nexscore.sudoku

import kotlin.random.Random

data class SudokuCampaignLevel(
    val levelId: Int,
    val title: String,
    val description: String,
    val variant: SudokuVariant,
    val difficulty: SudokuDifficulty,
    val targetTimeSeconds: Int,
    val seed: String,
    val maxMistakes: Int = 3,
)

object SudokuGeneratorAndCampaign {
    val CAMPAIGN_LEVELS: List<SudokuCampaignLevel> = listOf(
        // Beginner Zone (Level 1-4): 10 mistakes
        SudokuCampaignLevel(1, "First Steps", "A quick 6x6 board to warm up your brain cells.", SudokuVariant.MINI_6X6, SudokuDifficulty.EASY, 180, "academy_level_1_seed_val", 10),
        SudokuCampaignLevel(2, "Standard Basics", "Introduction to standard 9x9 Sudoku.", SudokuVariant.STANDARD_9X9, SudokuDifficulty.EASY, 420, "academy_level_2_seed_val", 10),
        SudokuCampaignLevel(3, "X Factor", "Try out the Diagonal rules on this easy grid.", SudokuVariant.DIAGONAL_X, SudokuDifficulty.EASY, 480, "academy_level_3_seed_val", 10),
        SudokuCampaignLevel(4, "Windoku Windup", "Get familiar with four shaded hyper regions.", SudokuVariant.HYPER_WINDOKU, SudokuDifficulty.EASY, 540, "academy_level_4_seed_val", 10),
        // Intermediate Zone (Level 5-9): 6 mistakes
        SudokuCampaignLevel(5, "Speedy Six", "Complete this 6x6 board in under 2 minutes!", SudokuVariant.MINI_6X6, SudokuDifficulty.MEDIUM, 120, "academy_level_5_seed_val", 6),
        SudokuCampaignLevel(6, "Medium Standard", "Standard rules with slightly fewer clues.", SudokuVariant.STANDARD_9X9, SudokuDifficulty.MEDIUM, 480, "academy_level_6_seed_val", 6),
        SudokuCampaignLevel(7, "Double Diagonal", "Sudoku X with a medium difficulty layout.", SudokuVariant.DIAGONAL_X, SudokuDifficulty.MEDIUM, 600, "academy_level_7_seed_val", 6),
        SudokuCampaignLevel(8, "Hyper Challenge", "Windoku grids with medium difficulty clues.", SudokuVariant.HYPER_WINDOKU, SudokuDifficulty.MEDIUM, 660, "academy_level_8_seed_val", 6),
        SudokuCampaignLevel(9, "Rapid Solver", "Solve this easy standard board under pressure.", SudokuVariant.STANDARD_9X9, SudokuDifficulty.EASY, 240, "academy_level_9_seed_val", 6),
        // Advanced Zone (Level 10-20): 3 mistakes
        SudokuCampaignLevel(10, "Six Expert", "An expert 6x6 board requiring advanced logic.", SudokuVariant.MINI_6X6, SudokuDifficulty.EXPERT, 180, "academy_level_10_seed_val"),
        SudokuCampaignLevel(11, "Standard Hard", "Solve a challenging standard 9x9 grid.", SudokuVariant.STANDARD_9X9, SudokuDifficulty.HARD, 720, "academy_level_11_seed_val"),
        SudokuCampaignLevel(12, "Diagonal Heat", "Diagonal X rules on a hard board.", SudokuVariant.DIAGONAL_X, SudokuDifficulty.HARD, 780, "academy_level_12_seed_val"),
        SudokuCampaignLevel(13, "Hyper Heavy", "Windoku hyper rules on a hard board.", SudokuVariant.HYPER_WINDOKU, SudokuDifficulty.HARD, 840, "academy_level_13_seed_val"),
        SudokuCampaignLevel(14, "Sprint Master", "Solve a medium standard grid in under 5 minutes.", SudokuVariant.STANDARD_9X9, SudokuDifficulty.MEDIUM, 300, "academy_level_14_seed_val"),
        SudokuCampaignLevel(15, "Standard Expert", "The ultimate standard grid challenge.", SudokuVariant.STANDARD_9X9, SudokuDifficulty.EXPERT, 900, "academy_level_15_seed_val"),
        SudokuCampaignLevel(16, "Expert X", "An expert-level Sudoku X board.", SudokuVariant.DIAGONAL_X, SudokuDifficulty.EXPERT, 1020, "academy_level_16_seed_val"),
        SudokuCampaignLevel(17, "Hyper Expert", "Hyper Sudoku rules on an expert board.", SudokuVariant.HYPER_WINDOKU, SudokuDifficulty.EXPERT, 1080, "academy_level_17_seed_val"),
        SudokuCampaignLevel(18, "Double Trouble", "Solve this expert diagonal grid under 12 minutes.", SudokuVariant.DIAGONAL_X, SudokuDifficulty.EXPERT, 720, "academy_level_18_seed_val"),
        SudokuCampaignLevel(19, "The Storm", "An expert hyper grid under 12 minutes.", SudokuVariant.HYPER_WINDOKU, SudokuDifficulty.EXPERT, 720, "academy_level_19_seed_val"),
        SudokuCampaignLevel(20, "Sudoku Grandmaster", "The final, ultimate test of logic and speed.", SudokuVariant.STANDARD_9X9, SudokuDifficulty.EXPERT, 600, "academy_level_20_seed_val"),
    )

    /** Stable FNV-1a 64-bit string hash for cross-run deterministic seeding. */
    fun stableSeed(seedText: String): Long {
        var hash = -3750763034362895579L
        for (byte in seedText.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (byte.toLong() and 0xFFL)
            hash *= 1099511628211L
        }
        return hash
    }

    fun generate(
        variant: SudokuVariant,
        difficulty: SudokuDifficulty,
        seed: String,
    ): List<SudokuCell> = generate(variant, difficulty, stableSeed(seed))

    fun generate(
        variant: SudokuVariant,
        difficulty: SudokuDifficulty,
        seed: Long = Random.nextLong(),
    ): List<SudokuCell> {
        val random = Random(seed)
        val size = variant.size
        val totalCells = variant.totalCells

        val solution = IntArray(totalCells)
        fillGrid(solution, variant, random)

        val puzzle = solution.copyOf()
        val cluesToRemove = difficulty.cluesToRemove(variant)
        val indices = IntArray(totalCells) { it }
        shuffleInPlace(indices, random)

        var removed = 0
        for (idx in indices) {
            if (removed >= cluesToRemove) break
            val backup = puzzle[idx]
            puzzle[idx] = 0
            if (SudokuSolverAndAnalyzer.hasUniqueSolution(puzzle, variant)) {
                removed++
            } else {
                puzzle[idx] = backup
            }
        }

        return List(totalCells) { idx ->
            val r = idx / size
            val c = idx % size
            SudokuCell(
                row = r,
                col = c,
                value = solution[idx],
                currentValue = puzzle[idx],
                isOriginal = puzzle[idx] != 0,
            )
        }
    }

    fun generateBoard(
        variant: SudokuVariant,
        difficulty: SudokuDifficulty,
        seed: String,
        mode: SudokuMode = SudokuMode.CLASSIC,
        theme: SudokuTheme = SudokuTheme.AETHER,
        maxMistakes: Int = 3,
    ): SudokuBoardState = SudokuBoardState(
        grid = generate(variant, difficulty, seed),
        variant = variant,
        difficulty = difficulty,
        mode = mode,
        theme = theme,
        maxMistakes = maxMistakes,
    )

    fun generateDaily(
        dateStr: String,
        variant: SudokuVariant,
        difficulty: SudokuDifficulty,
    ): SudokuBoardState = SudokuBoardState(
        grid = generate(variant, difficulty, "daily:$dateStr:${variant.name}:${difficulty.name}"),
        variant = variant,
        difficulty = difficulty,
        isDailyChallenge = true,
        dailyDate = dateStr,
    )

    fun generateCampaignLevel(levelId: Int): SudokuBoardState {
        val level = CAMPAIGN_LEVELS.firstOrNull { it.levelId == levelId }
            ?: throw IllegalArgumentException("Unknown campaign level: $levelId")
        return SudokuBoardState(
            grid = generate(level.variant, level.difficulty, level.seed),
            variant = level.variant,
            difficulty = level.difficulty,
            maxMistakes = level.maxMistakes,
            campaignLevelId = level.levelId,
        )
    }

    private fun fillGrid(board: IntArray, variant: SudokuVariant, random: Random): Boolean {
        val size = variant.size
        // Pick the empty cell with fewest candidates (MRV) for fast valid generation across all variants.
        var bestIdx = -1
        var bestCount = size + 1
        val bestBuf = IntArray(size)
        val tmpBuf = IntArray(size)

        for (i in board.indices) {
            if (board[i] != 0) continue
            var count = 0
            for (v in 1..size) {
                if (SudokuSolverAndAnalyzer.isValid(board, v, i, variant)) {
                    tmpBuf[count++] = v
                }
            }
            if (count == 0) return false
            if (count < bestCount) {
                bestIdx = i
                bestCount = count
                tmpBuf.copyInto(bestBuf, endIndex = count)
                if (count == 1) break
            }
        }
        if (bestIdx == -1) return true

        val candidates = bestBuf.copyOf(bestCount)
        shuffleInPlace(candidates, random)
        for (v in candidates) {
            board[bestIdx] = v
            if (fillGrid(board, variant, random)) return true
            board[bestIdx] = 0
        }
        return false
    }

    private fun shuffleInPlace(array: IntArray, random: Random) {
        for (i in array.size - 1 downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = array[i]
            array[i] = array[j]
            array[j] = tmp
        }
    }
}
