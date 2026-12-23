package de.faserf.designsystem.lyrics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import java.io.ByteArrayOutputStream

enum class LyricShareAspect(val widthPx: Int, val heightPx: Int, val label: String) {
    SQUARE_1_1(1080, 1080, "1:1"),
    STORY_9_16(1080, 1920, "9:16"),
    WIDE_16_9(1920, 1080, "16:9"),
}

data class LyricShareCardSpec(
    val trackTitle: String,
    val artistName: String,
    val lines: List<String>,
    val aspect: LyricShareAspect = LyricShareAspect.STORY_9_16,
    val startColorArgb: Int = 0xFF1D4ED8.toInt(),
    val endColorArgb: Int = 0xFF090A0D.toInt(),
    val textColorArgb: Int = 0xFFF8FAFC.toInt(),
    val watermark: String = "FaserF Media Hub",
) {
    fun clampedLines(): List<String> = lines.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_LINES)

    companion object {
        const val MAX_LINES = 6
    }
}

/**
 * Renders shareable high-DPI lyric card PNG bytes directly on Android Canvas.
 */
object LyricShareCardRenderer {
    fun renderPngBytes(spec: LyricShareCardSpec): ByteArray {
        val w = spec.aspect.widthPx
        val h = spec.aspect.heightPx
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                spec.startColorArgb, spec.endColorArgb, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        val pad = w * 0.08f
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = spec.textColorArgb
            textSize = if (spec.aspect == LyricShareAspect.WIDE_16_9) 56f else 64f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        var y = h * 0.30f
        for (line in spec.clampedLines()) {
            canvas.drawText(line.take(42), pad, y, linePaint)
            y += linePaint.textSize * 1.45f
        }

        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = spec.textColorArgb
            alpha = 215
            textSize = 38f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        canvas.drawText(spec.trackTitle.take(40), pad, h - pad - 54f, metaPaint)
        metaPaint.alpha = 160
        metaPaint.textSize = 30f
        canvas.drawText("${spec.artistName.take(36)}  •  ${spec.watermark}", pad, h - pad, metaPaint)

        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
            bmp.recycle()
            out.toByteArray()
        }
    }
}
