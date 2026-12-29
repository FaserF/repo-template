// SPDX-License-Identifier: MIT
package de.faserf.common

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Lightweight Bitmap-to-zone RGB sampler feeding [DirectPaletteBus] (~1-2 ms on a background pool).
 */
object DirectPaletteSampler {
    private const val SAMPLE_W = 32
    private const val SAMPLE_H = 18

    fun sample(bitmap: Bitmap, source: String, brightnessScale: Float = 1.0f, transitionSeconds: Double = 5.0): DirectAmbilightPalette? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val scaled = if (bitmap.width > SAMPLE_W || bitmap.height > SAMPLE_H) {
            runCatching { Bitmap.createScaledBitmap(bitmap, SAMPLE_W, SAMPLE_H, true) }.getOrNull() ?: return null
        } else bitmap
        val ownsScaled = scaled !== bitmap
        return try {
            val w = scaled.width
            val h = scaled.height
            val px = IntArray(w * h)
            scaled.getPixels(px, 0, w, 0, 0, w, h)
            val dom = avgBox(px, w, 0, 0, w, h)
            val left = avgBox(px, w, 0, 0, (w / 4).coerceAtLeast(1), h)
            val right = avgBox(px, w, (w * 3 / 4).coerceAtMost(w - 1), 0, w, h)
            val top = avgBox(px, w, 0, 0, w, (h / 3).coerceAtLeast(1))
            DirectAmbilightPalette(source, dom, left, right, top, brightnessScale, transitionSeconds)
        } finally {
            if (ownsScaled) runCatching { scaled.recycle() }
        }
    }

    fun computeProgressiveScale(
        elapsedMs: Long,
        enabled: Boolean,
        startDelayMinutes: Int,
        rampDurationMinutes: Int,
        minBrightnessPercent: Int,
        initialBoost: Float = 1.0f,
    ): Float {
        if (!enabled) return initialBoost
        val startMs = startDelayMinutes.coerceAtLeast(1) * 60_000L
        if (elapsedMs <= startMs) return initialBoost
        val rampMs = rampDurationMinutes.coerceAtLeast(1) * 60_000L
        val progress = ((elapsedMs - startMs).toFloat() / rampMs.toFloat()).coerceIn(0f, 1f)
        val floor = IdleDimPolicy.effectiveMinFactor(minBrightnessPercent)
        return initialBoost + (floor - initialBoost) * progress
    }

    private fun avgBox(px: IntArray, w: Int, x0: Int, y0: Int, x1: Int, y1: Int): Int {
        var r = 0L; var g = 0L; var b = 0L; var count = 0L
        for (y in y0 until y1) {
            val row = y * w
            for (x in x0 until x1) {
                val c = px[row + x]
                r += Color.red(c); g += Color.green(c); b += Color.blue(c)
                count++
            }
        }
        if (count == 0L) return Color.rgb(255, 175, 110)
        return Color.rgb((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
    }
}
