// SPDX-License-Identifier: MIT
package de.faserf.designsystem.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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

/** Zero-dependency pure-JVM Byte-mode ISO/IEC 18004 QR encoder (Versions 1..6, ECC L). */
object QrMatrixEncoder {
    private val exp = IntArray(512)
    private val log = IntArray(256)

    private data class Spec(val version: Int, val dataCw: Int, val ecCw: Int, val blocks: Int, val align: IntArray)

    private val specs = arrayOf(
        Spec(1, 19, 7, 1, intArrayOf()),
        Spec(2, 34, 10, 1, intArrayOf(6, 18)),
        Spec(3, 55, 15, 1, intArrayOf(6, 22)),
        Spec(4, 80, 20, 1, intArrayOf(6, 26)),
        Spec(5, 108, 26, 1, intArrayOf(6, 30)),
        Spec(6, 136, 18, 2, intArrayOf(6, 34)),
    )

    private val formatBitsL = intArrayOf(0x77c4, 0x72f3, 0x7daa, 0x789d, 0x662f, 0x6318, 0x6c41, 0x6976)

    init {
        var x = 1
        for (i in 0 until 255) {
            exp[i] = x
            log[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11d
        }
        for (i in 255 until 512) exp[i] = exp[i - 255]
    }

    private fun gfMul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]

    private fun rsGen(ecLen: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until ecLen) {
            val next = IntArray(poly.size + 1)
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], exp[i])
            }
            poly = next
        }
        return poly
    }

    private fun rsEncode(data: IntArray, ecLen: Int): IntArray {
        val gen = rsGen(ecLen)
        val buf = IntArray(data.size + ecLen)
        data.copyInto(buf)
        for (i in data.indices) {
            val coef = buf[i]
            if (coef == 0) continue
            for (j in 1 until gen.size) buf[i + j] = buf[i + j] xor gfMul(gen[j], coef)
        }
        return buf.copyOfRange(data.size, buf.size)
    }

    private fun chooseSpec(byteLen: Int): Spec =
        specs.firstOrNull { byteLen + 2 <= it.dataCw } ?: specs.last()

    private fun buildCodewords(rawBytes: ByteArray, spec: Spec): IntArray {
        val clipped = rawBytes.copyOf(minOf(rawBytes.size, spec.dataCw - 2))
        val bits = ArrayList<Int>(spec.dataCw * 8)
        fun push(value: Int, len: Int) {
            for (i in len - 1 downTo 0) bits.add((value shr i) and 1)
        }
        push(0b0100, 4)
        push(clipped.size, 8)
        clipped.forEach { push(it.toInt() and 0xFF, 8) }
        val target = spec.dataCw * 8
        push(0, minOf(4, target - bits.size))
        while (bits.size % 8 != 0) bits.add(0)
        val data = ArrayList<Int>(spec.dataCw)
        var bi = 0
        while (bi < bits.size) {
            var v = 0
            for (k in 0 until 8) v = (v shl 1) or bits[bi + k]
            data.add(v)
            bi += 8
        }
        val pads = intArrayOf(0xEC, 0x11)
        var pi = 0
        while (data.size < spec.dataCw) {
            data.add(pads[pi % 2])
            pi++
        }
        val blkSize = data.size / spec.blocks
        val dataBlks = Array(spec.blocks) { b -> IntArray(blkSize) { i -> data[b * blkSize + i] } }
        val ecBlks = Array(spec.blocks) { b -> rsEncode(dataBlks[b], spec.ecCw) }
        val out = IntArray(data.size + spec.blocks * spec.ecCw)
        var oi = 0
        for (i in 0 until blkSize) for (b in 0 until spec.blocks) out[oi++] = dataBlks[b][i]
        for (i in 0 until spec.ecCw) for (b in 0 until spec.blocks) out[oi++] = ecBlks[b][i]
        return out
    }

    private fun placeFinder(mat: Array<BooleanArray>, used: Array<BooleanArray>, row: Int, col: Int) {
        val size = mat.size
        for (dr in -1..7) {
            for (dc in -1..7) {
                val r = row + dr
                val c = col + dc
                if (r !in 0 until size || c !in 0 until size) continue
                val inside = dr in 0..6 && dc in 0..6
                val border = dr == 0 || dr == 6 || dc == 0 || dc == 6
                val center = dr in 2..4 && dc in 2..4
                mat[r][c] = inside && (border || center)
                used[r][c] = true
            }
        }
    }

    private fun placeAlignment(mat: Array<BooleanArray>, used: Array<BooleanArray>, cy: Int, cx: Int) {
        if (used[cy][cx]) return
        for (dr in -2..2) {
            for (dc in -2..2) {
                mat[cy + dr][cx + dc] = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc)) != 1
                used[cy + dr][cx + dc] = true
            }
        }
    }

    private fun placeFormat(mat: Array<BooleanArray>, used: Array<BooleanArray>, mask: Int) {
        val size = mat.size
        val bits = formatBitsL[mask]
        fun bitAt(i: Int): Boolean = ((bits shr i) and 1) == 1
        for (i in 0..5) { mat[8][i] = bitAt(i); used[8][i] = true }
        mat[8][7] = bitAt(6); used[8][7] = true
        mat[8][8] = bitAt(7); used[8][8] = true
        mat[7][8] = bitAt(8); used[7][8] = true
        for (i in 9..14) { mat[14 - i][8] = bitAt(i); used[14 - i][8] = true }
        for (i in 0..7) { mat[8][size - 1 - i] = bitAt(i); used[8][size - 1 - i] = true }
        for (i in 8..14) { mat[size - 15 + i][8] = bitAt(i); used[size - 15 + i][8] = true }
        mat[size - 8][8] = true; used[size - 8][8] = true
    }

    fun encode(text: String): Array<BooleanArray> {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val spec = chooseSpec(bytes.size)
        val size = spec.version * 4 + 17
        val mat = Array(size) { BooleanArray(size) }
        val used = Array(size) { BooleanArray(size) }
        placeFinder(mat, used, 0, 0)
        placeFinder(mat, used, 0, size - 7)
        placeFinder(mat, used, size - 7, 0)
        for (r in spec.align) for (c in spec.align) placeAlignment(mat, used, r, c)
        for (i in 8 until size - 8) {
            mat[6][i] = i % 2 == 0; used[6][i] = true
            mat[i][6] = i % 2 == 0; used[i][6] = true
        }
        placeFormat(mat, used, 0)
        val cws = buildCodewords(bytes, spec)
        val stream = BooleanArray(cws.size * 8) { idx -> ((cws[idx / 8] shr (7 - (idx % 8))) and 1) == 1 }
        var si = 0
        var upward = true
        var col = size - 1
        while (col >= 1) {
            if (col == 6) col--
            for (step in 0 until size) {
                val r = if (upward) size - 1 - step else step
                for (dc in 0..1) {
                    val c = col - dc
                    if (used[r][c]) continue
                    val bit = if (si < stream.size) stream[si++] else false
                    mat[r][c] = if ((r + c) % 2 == 0) !bit else bit
                }
            }
            upward = !upward
            col -= 2
        }
        return mat
    }
}

@Composable
fun FaserfQrCodeCanvas(
    payload: String,
    modifier: Modifier = Modifier,
    size: Dp = 180.dp,
    darkColor: Color = Color(0xFF0F172A),
    lightColor: Color = Color.White,
    quietModules: Int = 2,
) {
    val matrix = remember(payload) { QrMatrixEncoder.encode(payload) }
    val totalModules = matrix.size + quietModules * 2
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(lightColor)
            .padding(6.dp),
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val cell = this.size.width / totalModules.toFloat()
            drawRect(color = lightColor)
            for (r in matrix.indices) {
                for (c in matrix[r].indices) {
                    if (matrix[r][c]) {
                        drawRect(
                            color = darkColor,
                            topLeft = Offset((c + quietModules) * cell, (r + quietModules) * cell),
                            size = Size(cell + 0.5f, cell + 0.5f),
                        )
                    }
                }
            }
        }
    }
}
