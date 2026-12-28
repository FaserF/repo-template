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
            if (themed) {
                val synthesized = MonochromeIconSynthesizer.synthesizeMonochromeGlyph(sampleBmp, bgTint, fgTint)
                canvas.drawBitmap(synthesized, 0f, 0f, null)
                synthesized.recycle()
            } else {
                drawable.setBounds(0, 0, sizePx, sizePx)
                drawable.draw(canvas)
            }
            sampleBmp.recycle()
            return
        }

        val useDarkPlate = if (bgTint != 0) Color.luminance(bgTint) < 0.45f else true
        val backingColor = if (themed && bgTint != 0) {
            bgTint
        } else {
            unifiedPlateColor(sampleBmp, preferDark = useDarkPlate)
        }
        val visibleRatio = computeVisibleBoundsRatio(sampleBmp)
        sampleBmp.recycle()
        // Scale padded / pre-rounded icons smoothly so they fill the launcher mask uniformly.
        val insetFraction = when {
            visibleRatio <= 0.68f -> 0.02f
            visibleRatio <= 0.84f -> 0.06f
            else -> 0.09f
        }
        val inset = (sizePx * insetFraction).roundToInt()
        if (themed) {
            val scaled = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val scaledCanvas = Canvas(scaled)
            drawable.setBounds(inset, inset, sizePx - inset, sizePx - inset)
            drawable.draw(scaledCanvas)
            val synthesized = MonochromeIconSynthesizer.synthesizeMonochromeGlyph(scaled, bgTint, fgTint)
            scaled.recycle()
            canvas.drawBitmap(synthesized, 0f, 0f, null)
            synthesized.recycle()
        } else {
            canvas.drawColor(backingColor)
            drawable.setBounds(inset, inset, sizePx - inset, sizePx - inset)
            drawable.draw(canvas)
        }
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

    /**
     * Picks one consistent plate polarity (matching the launcher theme) so icons never form
     * a random dark/white checkerboard. Only flips if average glyph luminance would vanish on it.
     */
    fun unifiedPlateColor(bitmap: Bitmap, preferDark: Boolean): Int {
        val avgLum = sampleAverageLuminance(bitmap)
        val darkPlate = Color.rgb(0x1E, 0x29, 0x3B)
        val lightPlate = Color.rgb(0xF1, 0xF5, 0xF9)
        return if (preferDark) {
            // Very dark glyphs (< 45 lum) need a light plate to stay legible; everything else gets dark plate.
            if (avgLum != null && avgLum < 45.0) lightPlate else darkPlate
        } else {
            // Very bright glyphs (> 220 lum) need a dark plate to stay legible; everything else gets light plate.
            if (avgLum != null && avgLum > 220.0) darkPlate else lightPlate
        }
    }

    /** Legacy helper retained for API compatibility; delegates to [unifiedPlateColor]. */
    fun dominantTonalPlateColor(bitmap: Bitmap): Int = unifiedPlateColor(bitmap, preferDark = true)

    private fun sampleAverageLuminance(bitmap: Bitmap): Double? {
        var lumSum = 0.0
        var count = 0
        val step = (bitmap.width / 8).coerceAtLeast(2)
        for (y in step until bitmap.height step step) {
            for (x in step until bitmap.width step step) {
                val px = bitmap.getPixel(x, y)
                if (Color.alpha(px) < 120) continue
                lumSum += 0.299 * Color.red(px) + 0.587 * Color.green(px) + 0.114 * Color.blue(px)
                count++
            }
        }
        return if (count == 0) null else lumSum / count
    }
}
