// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.UserHandle
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.graphics.Shape
import kotlin.math.roundToInt

/**
 * Supported adaptive icon mask geometries for launcher grids and dock tiles.
 */
enum class LauncherIconShape {
    SQUIRCLE,
    CIRCLE,
    ROUNDED_SQUARE,
    TEARDROP,
}

/**
 * Composite cache key ensuring icons never collide across users, shapes, themes, or sizes.
 */
data class IconCacheKey(
    val packageName: String,
    val componentName: String,
    val userSerial: Long,
    val shape: LauncherIconShape,
    val themed: Boolean,
    val bgTint: Int,
    val fgTint: Int,
    val quantizedPx: Int,
    val hasProvidedDrawable: Boolean,
) {
    companion object {
        fun quantizePx(sizePx: Int): Int {
            val clamped = sizePx.coerceIn(32, 512)
            return ((clamped + 15) / 16) * 16
        }

        fun create(
            packageName: String,
            componentName: String? = null,
            userSerial: Long = 0L,
            shape: LauncherIconShape = LauncherIconShape.SQUIRCLE,
            themed: Boolean = false,
            bgTint: Int = 0,
            fgTint: Int = 0,
            targetPx: Int = 144,
            hasProvidedDrawable: Boolean = false,
        ): IconCacheKey = IconCacheKey(
            packageName = packageName.trim(),
            componentName = componentName?.trim().orEmpty(),
            userSerial = userSerial,
            shape = shape,
            themed = themed,
            bgTint = bgTint,
            fgTint = fgTint,
            quantizedPx = quantizePx(targetPx),
            hasProvidedDrawable = hasProvidedDrawable,
        )
    }
}

/**
 * Resolved drawable plus archive and work-profile state (API 35+ archived apps).
 */
data class ResolvedAppIcon(
    val drawable: Drawable,
    val isArchived: Boolean = false,
    val isWorkProfile: Boolean = false,
)

/**
 * Thread-safe bounded LRU cache that strictly refuses to cache `null` results,
 * preventing transient package-resolution misses from poisoning future lookups.
 */
class AdaptiveIconBitmapCache<V : Any>(
    private val maxEntries: Int = 192,
) {
    private val map = object : LinkedHashMap<IconCacheKey, V>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<IconCacheKey, V>?): Boolean =
            size > maxEntries.coerceAtLeast(1)
    }

    @Synchronized
    fun get(key: IconCacheKey): V? = map[key]

    @Synchronized
    fun putIfNotNull(key: IconCacheKey, value: V?) {
        if (value == null) return
        map[key] = value
    }

    @Synchronized
    fun getOrLoad(key: IconCacheKey, loader: () -> V?): V? {
        map[key]?.let { return it }
        val loaded = loader() ?: return null
        map[key] = loaded
        return loaded
    }

    @Synchronized
    fun evictPackage(packageName: String) {
        val iter = map.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().key.packageName == packageName) iter.remove()
        }
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size
}

@RequiresApi(Build.VERSION_CODES.O)
private object Api26AdaptiveIconOps {
    fun isAdaptive(drawable: Drawable): Boolean = drawable is AdaptiveIconDrawable

    fun drawAdaptive(canvas: Canvas, drawable: Drawable, sizePx: Int, themed: Boolean, fgTint: Int, bgTint: Int) {
        val adaptive = drawable as AdaptiveIconDrawable
        // Standard Android AdaptiveIconDrawable viewport inset (18dp around 72dp safe box -> 0.25f bleed).
        val pad = (sizePx * 0.25f).roundToInt()
        val boundsLeft = -pad
        val boundsTop = -pad
        val boundsRight = sizePx + pad
        val boundsBottom = sizePx + pad

        val monochrome = if (themed && Build.VERSION.SDK_INT >= 33) {
            Api33MonochromeOps.getMonochrome(adaptive)
        } else {
            null
        }
        if (monochrome != null) {
            val monoBmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val monoCanvas = Canvas(monoBmp)
            monochrome.setBounds(boundsLeft, boundsTop, boundsRight, boundsBottom)
            if (fgTint != 0) monochrome.setTint(fgTint)
            monochrome.draw(monoCanvas)
            val hasPixels = hasVisibleAlphaPixels(monoBmp)
            if (hasPixels) {
                canvas.drawColor(if (bgTint != 0) bgTint else Color.rgb(0x1E, 0x29, 0x3B))
                canvas.drawBitmap(monoBmp, 0f, 0f, null)
                monoBmp.recycle()
                return
            }
            monoBmp.recycle()
        }

        if (themed) {
            // Synthesize a clean Android 18-style monochrome glyph from foreground (or full adaptive).
            val offscreen = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val offCanvas = Canvas(offscreen)
            val fg = adaptive.foreground
            if (fg != null) {
                fg.setBounds(boundsLeft, boundsTop, boundsRight, boundsBottom)
                fg.draw(offCanvas)
            } else {
                adaptive.background?.let { bg ->
                    bg.setBounds(boundsLeft, boundsTop, boundsRight, boundsBottom)
                    bg.draw(offCanvas)
                }
            }
            val synthesized = MonochromeIconSynthesizer.synthesizeMonochromeGlyph(offscreen, bgTint, fgTint)
            offscreen.recycle()
            canvas.drawBitmap(synthesized, 0f, 0f, null)
            synthesized.recycle()
            return
        }

        // Full-bleed background + foreground with zero backing circle behind adaptive icons.
        adaptive.background?.let { bg ->
            bg.setBounds(boundsLeft, boundsTop, boundsRight, boundsBottom)
            bg.draw(canvas)
        }
        adaptive.foreground?.let { fg ->
            fg.setBounds(boundsLeft, boundsTop, boundsRight, boundsBottom)
            fg.draw(canvas)
        }
    }

    private fun hasVisibleAlphaPixels(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        val step = (minOf(w, h) / 10).coerceAtLeast(1)
        var visible = 0
        for (y in step until h step step) {
            for (x in step until w step step) {
                if (Color.alpha(bitmap.getPixel(x, y)) >= 24) {
                    visible++
                    if (visible >= 3) return true
                }
            }
        }
        return false
    }
}

@RequiresApi(33)
private object Api33MonochromeOps {
    fun getMonochrome(adaptive: AdaptiveIconDrawable): Drawable? = adaptive.monochrome
}

@RequiresApi(35)
private object Api35ArchiveOps {
    fun isArchived(info: ApplicationInfo?): Boolean = info?.isArchived == true

    fun isPackageArchived(context: Context, packageName: String): Boolean {
        val info = runCatching {
            context.packageManager.getApplicationInfo(
                packageName,
                PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_ARCHIVED_PACKAGES),
            )
        }.getOrNull()
        return info?.isArchived == true
    }
}

/**
 * Renders adaptive, legacy, monochrome-themed, and API 35 archived app icons
 * clipped cleanly to [LauncherIconShape] without dark backing plates behind adaptive icons.
 */
object AdaptiveAppIconRenderer {
    val bitmapCache: AdaptiveIconBitmapCache<Bitmap> = AdaptiveIconBitmapCache()

    fun resolveAppDrawable(
        context: Context,
        packageName: String,
        componentName: String? = null,
        userHandle: UserHandle? = null,
        providedDrawable: Drawable? = null,
    ): ResolvedAppIcon? {
        if (providedDrawable != null) {
            return ResolvedAppIcon(drawable = providedDrawable, isArchived = detectArchived(context, packageName))
        }
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) return null

        val targetUser = userHandle ?: Process.myUserHandle()
        val isWork = targetUser != Process.myUserHandle()
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        if (launcherApps != null) {
            val match = runCatching {
                val list = launcherApps.getActivityList(cleanPkg, targetUser)
                val targetComp = componentName?.let { ComponentName.unflattenFromString(it) }
                list.firstOrNull { targetComp == null || it.componentName == targetComp } ?: list.firstOrNull()
            }.getOrNull()
            if (match != null) {
                // Always prefer unbadged getIcon(0) so Work Profile apps preserve AdaptiveIconDrawable.
                val drawable = runCatching { match.getIcon(0) }.getOrNull()
                    ?: runCatching { match.getBadgedIcon(0) }.getOrNull()
                if (drawable != null) {
                    val archived = Build.VERSION.SDK_INT >= 35 &&
                        Api35ArchiveOps.isArchived(match.applicationInfo)
                    return ResolvedAppIcon(drawable = drawable, isArchived = archived, isWorkProfile = isWork)
                }
            }
        }

        val pmIcon = runCatching {
            context.packageManager.getApplicationIcon(cleanPkg)
        }.getOrNull() ?: return null

        return ResolvedAppIcon(drawable = pmIcon, isArchived = detectArchived(context, cleanPkg), isWorkProfile = isWork)
    }

    fun renderBitmap(
        context: Context,
        packageName: String,
        componentName: String? = null,
        userHandle: UserHandle? = null,
        userSerial: Long = 0L,
        shape: LauncherIconShape = LauncherIconShape.SQUIRCLE,
        themed: Boolean = false,
        bgTint: Int = 0,
        fgTint: Int = 0,
        targetPx: Int = 144,
        providedDrawable: Drawable? = null,
    ): Bitmap? {
        val key = IconCacheKey.create(
            packageName = packageName,
            componentName = componentName,
            userSerial = userSerial,
            shape = shape,
            themed = themed,
            bgTint = bgTint,
            fgTint = fgTint,
            targetPx = targetPx,
            hasProvidedDrawable = providedDrawable != null,
        )
        return bitmapCache.getOrLoad(key) {
            val resolved = resolveAppDrawable(
                context = context,
                packageName = packageName,
                componentName = componentName,
                userHandle = userHandle,
                providedDrawable = providedDrawable,
            ) ?: return@getOrLoad null
            rasterize(resolved, shape, themed, bgTint, fgTint, key.quantizedPx)
        }
    }

    private fun rasterize(
        resolved: ResolvedAppIcon,
        shape: LauncherIconShape,
        themed: Boolean,
        bgTint: Int,
        fgTint: Int,
        sizePx: Int,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val clipPath = buildShapePath(shape, sizePx.toFloat())
        val save = canvas.save()
        canvas.clipPath(clipPath)

        val isAdaptive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            Api26AdaptiveIconOps.isAdaptive(resolved.drawable)
        if (isAdaptive) {
            Api26AdaptiveIconOps.drawAdaptive(canvas, resolved.drawable, sizePx, themed, fgTint, bgTint)
        } else {
            LegacyIconNormalizer.drawNormalized(canvas, resolved.drawable, sizePx, themed, fgTint, bgTint)
        }
        canvas.restoreToCount(save)

        if (resolved.isArchived) {
            drawArchivedCloudBadge(canvas, sizePx.toFloat())
        }
        return bitmap
    }

    fun buildShapePath(shape: LauncherIconShape, sizePx: Float): Path = Path().apply {
        val rect = RectF(0f, 0f, sizePx, sizePx)
        when (shape) {
            LauncherIconShape.CIRCLE -> addOval(rect, Path.Direction.CW)
            LauncherIconShape.ROUNDED_SQUARE -> addRoundRect(rect, sizePx * 0.22f, sizePx * 0.22f, Path.Direction.CW)
            LauncherIconShape.TEARDROP -> {
                val r = sizePx * 0.5f
                val corner = sizePx * 0.14f
                addRoundRect(rect, floatArrayOf(r, r, r, r, corner, corner, r, r), Path.Direction.CW)
            }
            LauncherIconShape.SQUIRCLE -> {
                val r = sizePx * 0.5f
                val k = sizePx * 0.08f
                moveTo(r, 0f)
                cubicTo(sizePx - k, 0f, sizePx, k, sizePx, r)
                cubicTo(sizePx, sizePx - k, sizePx - k, sizePx, r, sizePx)
                cubicTo(k, sizePx, 0f, sizePx - k, 0f, r)
                cubicTo(0f, k, k, 0f, r, 0f)
                close()
            }
        }
    }

    fun toComposeShape(shape: LauncherIconShape): Shape = GenericShape { size, _ ->
        val w = size.width
        val h = size.height
        val s = minOf(w, h)
        when (shape) {
            LauncherIconShape.CIRCLE -> addOval(androidx.compose.ui.geometry.Rect(0f, 0f, w, h))
            LauncherIconShape.ROUNDED_SQUARE -> addRoundRect(
                androidx.compose.ui.geometry.RoundRect(0f, 0f, w, h, s * 0.22f, s * 0.22f),
            )
            LauncherIconShape.TEARDROP -> {
                val r = s * 0.5f
                val c = s * 0.14f
                addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        left = 0f,
                        top = 0f,
                        right = w,
                        bottom = h,
                        topLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
                        topRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
                        bottomRightCornerRadius = androidx.compose.ui.geometry.CornerRadius(c, c),
                        bottomLeftCornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
                    ),
                )
            }
            LauncherIconShape.SQUIRCLE -> {
                val rx = w * 0.5f
                val ry = h * 0.5f
                val kx = w * 0.08f
                val ky = h * 0.08f
                moveTo(rx, 0f)
                cubicTo(w - kx, 0f, w, ky, w, ry)
                cubicTo(w, h - ky, w - kx, h, rx, h)
                cubicTo(kx, h, 0f, h - ky, 0f, ry)
                cubicTo(0f, ky, kx, 0f, rx, 0f)
                close()
            }
        }
    }

    internal fun desaturatedFilter(): ColorMatrixColorFilter =
        ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.18f) })

    internal fun highContrastMonoFilter(fgTint: Int): ColorMatrixColorFilter {
        val m = ColorMatrix().apply { setSaturation(0f) }
        if (fgTint != 0) {
            val r = Color.red(fgTint) / 255f
            val g = Color.green(fgTint) / 255f
            val b = Color.blue(fgTint) / 255f
            m.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        0.4f + r * 0.6f, 0f, 0f, 0f, r * 30f,
                        0f, 0.4f + g * 0.6f, 0f, 0f, g * 30f,
                        0f, 0f, 0.4f + b * 0.6f, 0f, b * 30f,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
        }
        return ColorMatrixColorFilter(m)
    }

    private fun drawArchivedCloudBadge(canvas: Canvas, sizePx: Float) {
        val radius = sizePx * 0.16f
        val cx = sizePx - radius * 1.1f
        val cy = sizePx - radius * 1.1f
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(0xDD, 0x0F, 0x17, 0x2A) }
        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = (sizePx * 0.025f).coerceAtLeast(1.5f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawCircle(cx, cy, radius, bgPaint)
        val a = radius * 0.42f
        canvas.drawLine(cx, cy - a, cx, cy + a * 0.7f, fgPaint)
        canvas.drawLine(cx - a * 0.6f, cy + a * 0.15f, cx, cy + a * 0.75f, fgPaint)
        canvas.drawLine(cx + a * 0.6f, cy + a * 0.15f, cx, cy + a * 0.75f, fgPaint)
    }

    private fun detectArchived(context: Context, packageName: String): Boolean {
        if (Build.VERSION.SDK_INT < 35) return false
        return Api35ArchiveOps.isPackageArchived(context, packageName)
    }
}
