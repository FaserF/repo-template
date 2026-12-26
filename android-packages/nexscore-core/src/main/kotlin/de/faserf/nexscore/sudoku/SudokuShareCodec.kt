// SPDX-License-Identifier: MIT
package de.faserf.nexscore.sudoku

/**
 * URL-safe compact share codec encoding (variant, difficulty, givens) into [A-Za-z0-9_-].
 * Byte 0 packs `(variant.ordinal << 2) | difficulty.ordinal`; remaining bytes pack two digit nibbles each.
 */
object SudokuShareCodec {
    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val B64_DECODE = IntArray(128) { -1 }.apply {
        for (i in B64_ALPHABET.indices) {
            this[B64_ALPHABET[i].code] = i
        }
    }

    fun encode(state: SudokuBoardState): String =
        encode(state.variant, state.difficulty, state.givensArray())

    fun encode(variant: SudokuVariant, difficulty: SudokuDifficulty, givens: IntArray): String {
        require(givens.size == variant.totalCells) {
            "Expected ${variant.totalCells} givens for ${variant.name}, got ${givens.size}"
        }
        val packedLen = 1 + (givens.size + 1) / 2
        val bytes = ByteArray(packedLen)
        bytes[0] = ((variant.ordinal shl 2) or difficulty.ordinal).toByte()
        for (i in givens.indices) {
            val d = givens[i]
            require(d in 0..variant.size) { "Given $d out of bounds for ${variant.name}" }
            val byteIdx = 1 + (i / 2)
            bytes[byteIdx] = if (i % 2 == 0) {
                (d shl 4).toByte()
            } else {
                ((bytes[byteIdx].toInt() and 0xF0) or d).toByte()
            }
        }
        return encodeBase64Url(bytes)
    }

    fun decode(code: String): SudokuBoardState? {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return null
        val bytes = decodeBase64Url(trimmed) ?: return null
        if (bytes.isEmpty()) return null

        val header = bytes[0].toInt() and 0xFF
        val variantOrd = header ushr 2
        val difficultyOrd = header and 0x03
        val variant = SudokuVariant.entries.getOrNull(variantOrd) ?: return null
        val difficulty = SudokuDifficulty.entries.getOrNull(difficultyOrd) ?: return null

        val expectedLen = 1 + (variant.totalCells + 1) / 2
        if (bytes.size != expectedLen) return null

        val givens = IntArray(variant.totalCells)
        for (i in givens.indices) {
            val b = bytes[1 + (i / 2)].toInt() and 0xFF
            val d = if (i % 2 == 0) b ushr 4 else b and 0x0F
            if (d !in 0..variant.size) return null
            givens[i] = d
        }
        // Reject dangling odd nibble if non-zero
        if (variant.totalCells % 2 == 1 && (bytes.last().toInt() and 0x0F) != 0) return null

        val solution = SudokuSolverAndAnalyzer.solve(givens, variant) ?: return null
        val size = variant.size
        val cells = List(variant.totalCells) { idx ->
            val r = idx / size
            val c = idx % size
            SudokuCell(
                row = r,
                col = c,
                value = solution[idx],
                currentValue = givens[idx],
                isOriginal = givens[idx] > 0,
            )
        }
        return SudokuBoardState(
            grid = cells,
            variant = variant,
            difficulty = difficulty,
        )
    }

    private fun encodeBase64Url(data: ByteArray): String {
        val sb = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val hasB1 = i + 1 < data.size
            val hasB2 = i + 2 < data.size
            val b1 = if (hasB1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) data[i + 2].toInt() and 0xFF else 0

            sb.append(B64_ALPHABET[b0 ushr 2])
            sb.append(B64_ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            if (hasB1) sb.append(B64_ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            if (hasB2) sb.append(B64_ALPHABET[b2 and 0x3F])
            i += 3
        }
        return sb.toString()
    }

    private fun decodeBase64Url(input: String): ByteArray? {
        if (input.length % 4 == 1) return null
        val out = ByteArray((input.length * 3) / 4)
        var outIdx = 0
        var i = 0
        while (i < input.length) {
            val c0 = decodeChar(input[i]) ?: return null
            val c1 = if (i + 1 < input.length) decodeChar(input[i + 1]) ?: return null else return null
            val hasC2 = i + 2 < input.length
            val hasC3 = i + 3 < input.length
            val c2 = if (hasC2) decodeChar(input[i + 2]) ?: return null else 0
            val c3 = if (hasC3) decodeChar(input[i + 3]) ?: return null else 0

            out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
            if (hasC2) out[outIdx++] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
            if (hasC3) out[outIdx++] = (((c2 and 0x03) shl 6) or c3).toByte()
            i += 4
        }
        return out.copyOf(outIdx)
    }

    private fun decodeChar(ch: Char): Int? {
        val code = ch.code
        if (code !in 0..127) return null
        return B64_DECODE[code].takeIf { it >= 0 }
    }
}
