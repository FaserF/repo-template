// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import kotlin.math.roundToInt

/**
 * Normalizes non-adaptive legacy icons so full-bleed square artwork fills the adaptive mask
 * edge-to-edge (zero dark frame) and transparent symbols sit on a soft tonal plate.
 */
internal object LegacyIconNormalizer {
    fun drawNormalized(
        canvas: Canvas,
        drawable: Drawable,
        sizePx: Int,
        themed: Boolean,
        fgTint: Int,
        bgTint: Int,
    ) {
        val sampleBmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val sampleCanvas = Canvas(sampleBmp)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(sampleCanvas)

        if (isOpaqueFullBleedBitmap(sampleBmp)) {
            if (themed) drawable.colorFilter = AdaptiveAppIconRenderer.highContrastMonoFilter(fgTint)
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
            if (themed) drawable.colorFilter = null
            sampleBmp.recycle()
            return
        }

        val backingColor = if (themed && bgTint != 0) bgTint else dominantTonalPlateColor(sampleBmp)
        val visibleRatio = computeVisibleBoundsRatio(sampleBmp)
        sampleBmp.recycle()
        canvas.drawColor(backingColor)
        // Compact/padded transparent symbols get less inset so their visual footprint matches adaptive icons.
        val insetFraction = when {
            visibleRatio <= 0.72f -> 0.04f
            visibleRatio <= 0.86f -> 0.08f
            else -> 0.11f
        }
        val inset = (sizePx * insetFraction).roundToInt()
        drawable.setBounds(inset, inset, sizePx - inset, sizePx - inset)
        if (themed) drawable.colorFilter = AdaptiveAppIconRenderer.highContrastMonoFilter(fgTint)
        drawable.draw(canvas)
        if (themed) drawable.colorFilter = null
    }

    /** Returns the max fraction of width/height occupied by non-transparent pixels. */
    fun computeVisibleBoundsRatio(bitmap: Bitmap): Float {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return 1f
        val step = (minOf(w, h) / 24).coerceAtLeast(1)
        var minX = w
        var maxX = -1
        var minY = h
        var maxY = -1
        for (y in 0 until h step step) {
            for (x in 0 until w step step) {
                if (Color.alpha(bitmap.getPixel(x, y)) >= 24) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return 1f
        val ratioW = (maxX - minX + step).toFloat() / w.toFloat()
        val ratioH = (maxY - minY + step).toFloat() / h.toFloat()
        return maxOf(ratioW, ratioH).coerceIn(0f, 1f)
    }

    /** Returns true when border samples around all 4 edges are predominantly opaque. */
    fun isOpaqueFullBleedBitmap(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return false
        val stepX = (w / 6).coerceAtLeast(1)
        val stepY = (h / 6).coerceAtLeast(1)
        val padX = (w * 0.06f).roundToInt().coerceAtLeast(1)
        val padY = (h * 0.06f).roundToInt().coerceAtLeast(1)
        var opaque = 0
        var total = 0
        for (x in padX until (w - padX) step stepX) {
            total += 2
            if (Color.alpha(bitmap.getPixel(x, padY)) >= 220) opaque++
            if (Color.alpha(bitmap.getPixel(x, h - 1 - padY)) >= 220) opaque++
        }
        for (y in padY until (h - padY) step stepY) {
            total += 2
            if (Color.alpha(bitmap.getPixel(padX, y)) >= 220) opaque++
            if (Color.alpha(bitmap.getPixel(w - 1 - padX, y)) >= 220) opaque++
        }
        return total > 0 && opaque.toFloat() / total.toFloat() >= 0.78f
    }

    /** Computes a clean high-contrast plate color for transparent-background legacy symbols. */
    fun dominantTonalPlateColor(bitmap: Bitmap): Int {
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var count = 0
        val step = (bitmap.width / 8).coerceAtLeast(2)
        for (y in step until bitmap.height step step) {
            for (x in step until bitmap.width step step) {
                val px = bitmap.getPixel(x, y)
                if (Color.alpha(px) < 120) continue
                rSum += Color.red(px)
                gSum += Color.green(px)
                bSum += Color.blue(px)
                count++
            }
        }
        if (count == 0) return Color.rgb(0xF1, 0xF5, 0xF9)
        val avgLum = 0.299 * (rSum / count) + 0.587 * (gSum / count) + 0.114 * (bSum / count)
        return if (avgLum > 185.0) {
            Color.rgb(0x1E, 0x29, 0x3B)
        } else {
            val tintR = ((rSum / count) * 0.12 + 246 * 0.88).roundToInt().coerceIn(0, 255)
            val tintG = ((gSum / count) * 0.12 + 248 * 0.88).roundToInt().coerceIn(0, 255)
            val tintB = ((bSum / count) * 0.12 + 252 * 0.88).roundToInt().coerceIn(0, 255)
            Color.rgb(tintR, tintG, tintB)
        }
    }
}
