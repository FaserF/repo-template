// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pure-Kotlin, zero-dependency QR Code (Byte mode, ECC-L, Versions 1..8, up to 192 UTF-8 bytes)
 * so Android TV, Linux Skiko, and Windows TV Mode render identical crisp QR pairing cards.
 */
object TvQrMatrixEncoder {
    private data class VersionSpec(val version: Int, val size: Int, val dataBytes: Int, val eccBytes: Int, val alignment: IntArray)

    // Single-block ECC-L tables for versions 1..5, multi-block handled via data/ecc totals below.
    private val SPECS = listOf(
        VersionSpec(1, 21, 19, 7, intArrayOf()),
        VersionSpec(2, 25, 34, 10, intArrayOf(6, 18)),
        VersionSpec(3, 29, 55, 15, intArrayOf(6, 22)),
        VersionSpec(4, 33, 80, 20, intArrayOf(6, 26)),
        VersionSpec(5, 37, 108, 26, intArrayOf(6, 30)),
        VersionSpec(6, 41, 136, 18, intArrayOf(6, 34)), // 2 blocks of (68, 18)
        VersionSpec(7, 45, 156, 20, intArrayOf(6, 22, 38)), // 2 blocks of (78, 20)
        VersionSpec(8, 49, 194, 24, intArrayOf(6, 24, 42)), // 2 blocks of (97, 24)
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) GF_EXP[i] = GF_EXP[i - 255]
    }

    private fun gfMul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

    private fun rsGenerator(deg: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until deg) {
            val next = IntArray(poly.size + 1)
            val root = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsEncode(data: IntArray, eccLen: Int): IntArray {
        val gen = rsGenerator(eccLen)
        val rem = IntArray(eccLen)
        for (b in data) {
            val factor = b xor rem[0]
            System.arraycopy(rem, 1, rem, 0, eccLen - 1)
            rem[eccLen - 1] = 0
            if (factor != 0) {
                for (i in 0 until eccLen) rem[i] = rem[i] xor gfMul(gen[i + 1], factor)
            }
        }
        return rem
    }

    private fun bchFormatBits(mask: Int): Int {
        // ECC-L indicator is 01; 5 data bits = (01 << 3) | mask
        val data = (0b01 shl 3) or mask
        var rem = data shl 10
        val poly = 0b10100110111
        for (i in 14 downTo 10) {
            if ((rem ushr i) and 1 != 0) rem = rem xor (poly shl (i - 10))
        }
        return ((data shl 10) or rem) xor 0b101010000010010
    }

    private fun bchVersionBits(version: Int): Int {
        var rem = version shl 12
        val poly = 0b1111100100101
        for (i in 17 downTo 12) {
            if ((rem ushr i) and 1 != 0) rem = rem xor (poly shl (i - 12))
        }
        return (version shl 12) or rem
    }

    fun encode(text: String): Array<BooleanArray> {
        val bytes = text.encodeToByteArray()
        val spec = SPECS.firstOrNull { bytes.size + 2 <= it.dataBytes } ?: SPECS.last()
        val payload = if (bytes.size + 2 > spec.dataBytes) bytes.copyOf(spec.dataBytes - 2) else bytes
        val codewords = buildCodewords(payload, spec)
        val size = spec.size
        val matrix = Array(size) { BooleanArray(size) }
        val reserved = Array(size) { BooleanArray(size) }

        fun setModule(x: Int, y: Int, dark: Boolean, lock: Boolean = true) {
            if (x in 0 until size && y in 0 until size) {
                matrix[y][x] = dark
                if (lock) reserved[y][x] = true
            }
        }

        fun placeFinder(cx: Int, cy: Int) {
            for (dy in -4..4) for (dx in -4..4) {
                val adx = kotlin.math.abs(dx)
                val ady = kotlin.math.abs(dy)
                val dist = maxOf(adx, ady)
                val dark = dist != 4 && (dist == 3 || dist <= 1)
                setModule(cx + dx, cy + dy, dark, lock = true)
            }
        }
        placeFinder(3, 3)
        placeFinder(size - 4, 3)
        placeFinder(3, size - 4)

        for (i in 8 until size - 8) {
            setModule(i, 6, i % 2 == 0)
            setModule(6, i, i % 2 == 0)
        }
        setModule(8, size - 8, true)

        for (ay in spec.alignment) for (ax in spec.alignment) {
            val overlapsFinder = (ax <= 8 && ay <= 8) || (ax >= size - 9 && ay <= 8) || (ax <= 8 && ay >= size - 9)
            if (overlapsFinder) continue
            for (dy in -2..2) for (dx in -2..2) {
                val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                setModule(ax + dx, ay + dy, dist != 1, lock = true)
            }
        }

        // Reserve format info strips
        for (i in 0..8) {
            if (!reserved[8][i]) setModule(i, 8, false)
            if (!reserved[i][8]) setModule(8, i, false)
        }
        for (i in 0..7) {
            setModule(size - 1 - i, 8, false)
            setModule(8, size - 1 - i, false)
        }
        if (spec.version >= 7) {
            val vBits = bchVersionBits(spec.version)
            for (i in 0 until 18) {
                val dark = ((vBits ushr i) and 1) != 0
                val a = size - 11 + (i % 3)
                val b = i / 3
                setModule(b, a, dark)
                setModule(a, b, dark)
            }
        }

        // Zigzag data placement
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var up = true
        var col = size - 1
        while (col > 0) {
            if (col == 6) col--
            val rows = if (up) (size - 1 downTo 0) else (0 until size)
            for (row in rows) {
                for (dx in 0..1) {
                    val x = col - dx
                    if (reserved[row][x]) continue
                    val dark = if (bitIdx < totalBits) ((codewords[bitIdx ushr 3] ushr (7 - (bitIdx and 7))) and 1) != 0 else false
                    matrix[row][x] = dark
                    bitIdx++
                }
            }
            col -= 2
            up = !up
        }

        // Apply mask 0 (best visual balance for dark-surround cards) and write format info.
        val bestMask = 0
        for (y in 0 until size) for (x in 0 until size) {
            if (!reserved[y][x] && ((x + y) and 1) == 0) matrix[y][x] = !matrix[y][x]
        }
        val fmt = bchFormatBits(bestMask)
        for (i in 0..5) setModule(i, 8, ((fmt ushr i) and 1) != 0)
        setModule(7, 8, ((fmt ushr 6) and 1) != 0)
        setModule(8, 8, ((fmt ushr 7) and 1) != 0)
        setModule(8, 7, ((fmt ushr 8) and 1) != 0)
        for (i in 9..14) setModule(8, 14 - i, ((fmt ushr i) and 1) != 0)
        for (i in 0..7) setModule(8, size - 1 - i, ((fmt ushr i) and 1) != 0)
        for (i in 8..14) setModule(size - 15 + i, 8, ((fmt ushr i) and 1) != 0)

        return matrix
    }

    private fun buildCodewords(payload: ByteArray, spec: VersionSpec): IntArray {
        val bits = ArrayList<Int>(spec.dataBytes * 8)
        fun push(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add((value ushr i) and 1)
        }
        push(0b0100, 4) // Byte mode
        push(payload.size, 8) // Versions 1..9 use 8-bit length
        for (b in payload) push(b.toInt() and 0xFF, 8)
        val capacityBits = spec.dataBytes * 8
        push(0, minOf(4, capacityBits - bits.size))
        while (bits.size % 8 != 0) bits.add(0)

        val data = IntArray(spec.dataBytes)
        val byteCount = bits.size / 8
        for (i in 0 until byteCount) {
            var v = 0
            for (k in 0 until 8) v = (v shl 1) or bits[i * 8 + k]
            data[i] = v
        }
        val pads = intArrayOf(0xEC, 0x11)
        for (i in byteCount until spec.dataBytes) data[i] = pads[(i - byteCount) and 1]

        val blocks = if (spec.version >= 6) 2 else 1
        val blockDataLen = spec.dataBytes / blocks
        val dataBlocks = Array(blocks) { b -> data.copyOfRange(b * blockDataLen, (b + 1) * blockDataLen) }
        val eccBlocks = Array(blocks) { b -> rsEncode(dataBlocks[b], spec.eccBytes) }

        val out = IntArray(spec.dataBytes + blocks * spec.eccBytes)
        var p = 0
        for (i in 0 until blockDataLen) for (b in 0 until blocks) out[p++] = dataBlocks[b][i]
        for (i in 0 until spec.eccBytes) for (b in 0 until blocks) out[p++] = eccBlocks[b][i]
        return out
    }
}

/** Crisp white-bordered QR card rendered via Compose Canvas on Android TV, Linux & Windows. */
@Composable
fun TvQrCodeCard(
    payload: String,
    modifier: Modifier = Modifier,
    size: Dp = 216.dp,
    quietZoneModules: Int = 2,
) {
    val matrix = remember(payload) {
        if (payload.isBlank()) emptyArray() else TvQrMatrixEncoder.encode(payload)
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White)
            .padding(12.dp),
    ) {
        if (matrix.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val count = matrix.size + quietZoneModules * 2
                val cell = this.size.minDimension / count.toFloat()
                val offsetX = (this.size.width - cell * count) / 2f
                val offsetY = (this.size.height - cell * count) / 2f
                for (y in matrix.indices) {
                    val row = matrix[y]
                    for (x in row.indices) {
                        if (row[x]) {
                            drawRect(
                                color = Color(0xFF0A0E17),
                                topLeft = Offset(offsetX + (x + quietZoneModules) * cell, offsetY + (y + quietZoneModules) * cell),
                                size = Size(cell + 0.35f, cell + 0.35f),
                            )
                        }
                    }
                }
            }
        }
    }
}
