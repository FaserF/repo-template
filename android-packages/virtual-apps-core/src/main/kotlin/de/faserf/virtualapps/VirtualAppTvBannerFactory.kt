// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat
import de.faserf.designsystem.R as DesignR

/**
 * Generates crisp, cached 480×270 (16:9) dark-glass branded Android TV banners for virtual apps
 * using the centralized [VirtualAppAdaptiveDrawableFactory] palette and FaserF Sans Flex typeface.
 */
object VirtualAppTvBannerFactory {
    const val BANNER_WIDTH_PX = 480
    const val BANNER_HEIGHT_PX = 270

    private val cache = LruCache<String, BitmapDrawable>(32)

    fun clearCache() {
        cache.evictAll()
    }

    fun createBanner(
        context: Context,
        app: VirtualAppManifest,
        title: String,
    ): BitmapDrawable {
        val key = "${app.id}:$title:${app.category.name}"
        cache.get(key)?.let { cached ->
            if (cached.bitmap != null && !cached.bitmap.isRecycled) return cached
        }
        val spec = VirtualAppAdaptiveDrawableFactory.specForId(app.id)
        val bitmap = renderBannerBitmap(context, spec, app, title)
        val drawable = BitmapDrawable(context.resources, bitmap)
        cache.put(key, drawable)
        return drawable
    }

    private fun renderBannerBitmap(
        context: Context,
        spec: VirtualAppIconSpec,
        app: VirtualAppManifest,
        title: String,
    ): Bitmap {
        val w = BANNER_WIDTH_PX.toFloat()
        val h = BANNER_HEIGHT_PX.toFloat()
        val bmp = Bitmap.createBitmap(BANNER_WIDTH_PX, BANNER_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        // 1. Deep Obsidian-Glass diagonal gradient base.
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                w,
                h,
                intArrayOf(0xFF0B1220.toInt(), 0xFF10192D.toInt(), 0xFF0A0F1A.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // 2. Soft brand radial glows matching the app's adaptive icon rim palette.
        val primaryGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.22f,
                h * 0.34f,
                w * 0.56f,
                intArrayOf(boostAlpha(spec.glowColor, 145), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w, h, primaryGlow)

        val secondaryGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.88f,
                h * 0.86f,
                w * 0.48f,
                intArrayOf(boostAlpha(spec.accentGlowColor, 110), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w, h, secondaryGlow)

        // 3. Subtle frosted inner highlight border.
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = 0x26FFFFFF
        }
        canvas.drawRoundRect(RectF(1.5f, 1.5f, w - 1.5f, h - 1.5f), 18f, 18f, borderPaint)

        // 4. Crisp translucent icon squircle on the left side.
        val iconSize = 112f
        val iconLeft = 36f
        val iconTop = (h - iconSize) / 2f
        val squircleRect = RectF(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize)
        val squircleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22FFFFFF }
        val squircleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = 0x33FFFFFF
        }
        canvas.drawRoundRect(squircleRect, 26f, 26f, squircleFill)
        canvas.drawRoundRect(squircleRect, 26f, 26f, squircleStroke)

        VirtualAppAdaptiveDrawableFactory.createFromSpec(context, spec)?.let { icon ->
            val pad = 10
            icon.setBounds(
                (iconLeft + pad).toInt(),
                (iconTop + pad).toInt(),
                (iconLeft + iconSize - pad).toInt(),
                (iconTop + iconSize - pad).toInt(),
            )
            icon.draw(canvas)
        }

        // 5. Centralized FaserF Sans Flex title + subtle category caption.
        val baseTypeface = runCatching {
            ResourcesCompat.getFont(context, DesignR.font.faserf_sans_flex)
        }.getOrNull() ?: Typeface.DEFAULT
        val titleTypeface = Typeface.create(baseTypeface, Typeface.BOLD)
        val captionTypeface = Typeface.create(baseTypeface, Typeface.NORMAL)

        val textLeft = iconLeft + iconSize + 28f
        val maxTextWidth = (w - textLeft - 28f).toInt().coerceAtLeast(80)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
            typeface = titleTypeface
        }
        val titleLayout = StaticLayout.Builder
            .obtain(title.trim(), 0, title.trim().length, titlePaint, maxTextWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .setLineSpacing(2f, 1.05f)
            .build()

        val caption = when (app.category) {
            VirtualAppCategory.CORE -> "INTEGRATED"
            VirtualAppCategory.HERMES_ASSISTANT,
            VirtualAppCategory.HERMES_FLEET,
            VirtualAppCategory.HERMES_KNOWLEDGE,
            VirtualAppCategory.HERMES_LIFESTYLE,
            VirtualAppCategory.HERMES_WEB -> "HERMES · ${app.category.displayName.uppercase()}"
        }
        val captionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xB8CBD5E1.toInt()
            textSize = 18f
            letterSpacing = 0.08f
            typeface = captionTypeface
        }
        val blockHeight = titleLayout.height + 10f + 22f
        val blockTop = (h - blockHeight) / 2f

        canvas.save()
        canvas.translate(textLeft, blockTop)
        titleLayout.draw(canvas)
        canvas.restore()

        canvas.drawText(caption, textLeft, blockTop + titleLayout.height + 26f, captionPaint)
        return bmp
    }

    private fun boostAlpha(argb: Int, targetAlpha: Int): Int =
        Color.argb(targetAlpha.coerceIn(0, 255), Color.red(argb), Color.green(argb), Color.blue(argb))
}
