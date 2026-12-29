// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Android 18-style Auto-Monochrome Icon Synthesizer:
 * Converts adaptive icons lacking `<monochrome>` and legacy icons (e.g., WhatsApp, Calendar, DB Navigator)
 * into crisp, uniform monochrome glyphs painted onto unified `bgTint` / `fgTint`.
 */
object MonochromeIconSynthesizer {
    fun synthesizeMonochromeGlyph(
        source: Bitmap,
        bgTint: Int,
        fgTint: Int,
    ): Bitmap {
        val w = source.width
        val h = source.height
        val safeBg = if (bgTint != 0) bgTint else Color.rgb(0x2D, 0x26, 0x38)
        val safeFg = if (fgTint != 0) fgTint else Color.rgb(0xF1, 0xEC, 0xF9)
        if (w <= 0 || h <= 0) return source

        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val mask = computeForegroundMask(pixels, w, h)

        val outPixels = IntArray(w * h)
        val bgR = chRed(safeBg)
        val bgG = chGreen(safeBg)
        val bgB = chBlue(safeBg)
        val fgR = chRed(safeFg)
        val fgG = chGreen(safeFg)
        val fgB = chBlue(safeFg)

        for (i in pixels.indices) {
            val a = mask[i].coerceIn(0f, 1f)
            val inv = 1f - a
            val r = (bgR * inv + fgR * a).toInt().coerceIn(0, 255)
            val g = (bgG * inv + fgG * a).toInt().coerceIn(0, 255)
            val b = (bgB * inv + fgB * a).toInt().coerceIn(0, 255)
            outPixels[i] = packArgb(255, r, g, b)
        }
        return Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Computes a normalized `[0..1]` glyph alpha mask using border backdrop detection. */
    internal fun computeForegroundMask(pixels: IntArray, w: Int, h: Int): FloatArray {
        val total = pixels.size
        val borderColors = sampleBorderOpaqueColors(pixels, w, h)
        val mask = FloatArray(total)

        val isTransparentForeground = borderColors.size < (perimeterSampleCount(w, h) * 0.45f)
        if (isTransparentForeground) {
            var opaqueCount = 0
            var lumMin = 1f
            var lumMax = 0f
            val opaqueColors = ArrayList<Int>(128)
            val sampleStep = (total / 256).coerceAtLeast(1)
            for (i in pixels.indices) {
                val px = pixels[i]
                val a = chAlpha(px) / 255f
                mask[i] = a
                if (a > 0.2f) {
                    opaqueCount++
                    if (i % sampleStep == 0) {
                        opaqueColors.add(px)
                        val l = luminance(px)
                        if (l < lumMin) lumMin = l
                        if (l > lumMax) lumMax = l
                    }
                }
            }
            val coverage = opaqueCount.toFloat() / total
            val hasInternalContrast = (lumMax - lumMin) >= 0.35f && opaqueColors.size >= 8
            // Only use raw alpha silhouette when the opaque region is a genuine flat glyph
            // (not a full colored badge/circle containing a contrasting inner symbol like WhatsApp).
            if (coverage <= 0.72f && coverage >= 0.03f && !hasInternalContrast) {
                return mask
            }
        }

        val bg = if (borderColors.isNotEmpty()) medianColor(borderColors) else estimateDominantColor(pixels, w, h)
        val distances = FloatArray(total)
        var maxDist = 0f
        var sumDist = 0.0
        var active = 0
        for (i in pixels.indices) {
            val px = pixels[i]
            val alpha = chAlpha(px) / 255f
            if (alpha < 0.08f) {
                distances[i] = 0f
                continue
            }
            val d = colorDistance(px, bg) * alpha
            distances[i] = d
            if (d > maxDist) maxDist = d
            sumDist += d
            active++
        }

        if (maxDist < 0.06f || active == 0) {
            // Nearly uniform plate: fall back to raw alpha difference so icon stays visible.
            for (i in pixels.indices) mask[i] = chAlpha(pixels[i]) / 255f
            return mask
        }

        val meanDist = (sumDist / active).toFloat()
        val threshold = (meanDist * 0.85f).coerceIn(0.08f, 0.38f)
        val edge = 0.10f
        var fgCount = 0
        for (i in pixels.indices) {
            val raw = ((distances[i] - (threshold - edge * 0.5f)) / edge).coerceIn(0f, 1f)
            mask[i] = raw
            if (raw > 0.5f) fgCount++
        }

        val fgRatio = fgCount.toFloat() / total
        // Invert only if background dominated as foreground (>88% lit) while still keeping a readable silhouette.
        if (fgRatio > 0.88f) {
            for (i in mask.indices) mask[i] = 1f - mask[i]
        } else if (fgRatio < 0.03f) {
            // Lower threshold aggressively for subtle low-contrast logos.
            val lowT = (maxDist * 0.28f).coerceAtLeast(0.03f)
            for (i in pixels.indices) {
                mask[i] = ((distances[i] - lowT * 0.5f) / lowT).coerceIn(0f, 1f)
            }
        }
        return mask
    }

    internal fun colorDistance(c1: Int, c2: Int): Float {
        val dr = (chRed(c1) - chRed(c2)) / 255f
        val dg = (chGreen(c1) - chGreen(c2)) / 255f
        val db = (chBlue(c1) - chBlue(c2)) / 255f
        val dl = abs(luminance(c1) - luminance(c2))
        val rgbDist = sqrt(0.299f * dr * dr + 0.587f * dg * dg + 0.114f * db * db)
        return (rgbDist * 0.72f + dl * 0.45f).coerceIn(0f, 1f)
    }

    private fun luminance(c: Int): Float =
        (0.2126f * chRed(c) + 0.7152f * chGreen(c) + 0.0722f * chBlue(c)) / 255f

    private fun perimeterSampleCount(w: Int, h: Int): Int {
        val step = (minOf(w, h) / 16).coerceAtLeast(1)
        val horiz = ((w - 2) / step).coerceAtLeast(1) * 2
        val vert = ((h - 2) / step).coerceAtLeast(1) * 2
        return horiz + vert
    }

    private fun sampleBorderOpaqueColors(pixels: IntArray, w: Int, h: Int): List<Int> {
        val out = ArrayList<Int>(64)
        val step = (minOf(w, h) / 16).coerceAtLeast(1)
        val inset = (minOf(w, h) * 0.08f).toInt().coerceIn(0, maxOf(0, minOf(w, h) / 4))
        for (x in inset until (w - inset) step step) {
            val top = pixels[inset * w + x]
            val bot = pixels[(h - 1 - inset) * w + x]
            if (chAlpha(top) >= 200) out.add(top)
            if (chAlpha(bot) >= 200) out.add(bot)
        }
        for (y in inset until (h - inset) step step) {
            val left = pixels[y * w + inset]
            val right = pixels[y * w + (w - 1 - inset)]
            if (chAlpha(left) >= 200) out.add(left)
            if (chAlpha(right) >= 200) out.add(right)
        }
        return out
    }

    private fun estimateDominantColor(pixels: IntArray, w: Int, h: Int): Int {
        val step = (minOf(w, h) / 12).coerceAtLeast(1)
        val opaque = ArrayList<Int>(144)
        for (y in 0 until h step step) {
            for (x in 0 until w step step) {
                val px = pixels[y * w + x]
                if (chAlpha(px) >= 180) opaque.add(px)
            }
        }
        return if (opaque.isEmpty()) packArgb(255, 255, 255, 255) else medianColor(opaque)
    }

    private fun medianColor(colors: List<Int>): Int {
        val rs = colors.map(::chRed).sorted()
        val gs = colors.map(::chGreen).sorted()
        val bs = colors.map(::chBlue).sorted()
        val mid = colors.size / 2
        return packArgb(255, rs[mid], gs[mid], bs[mid])
    }

    private fun chAlpha(c: Int): Int = (c ushr 24) and 0xFF
    private fun chRed(c: Int): Int = (c ushr 16) and 0xFF
    private fun chGreen(c: Int): Int = (c ushr 8) and 0xFF
    private fun chBlue(c: Int): Int = c and 0xFF
    private fun packArgb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}
