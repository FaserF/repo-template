// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import java.io.File
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

object PwaMediaBus {
    private val _activeMedia = MutableStateFlow<PwaMediaState?>(null)
    val activeMedia: StateFlow<PwaMediaState?> = _activeMedia.asStateFlow()

    fun publish(state: PwaMediaState) {
        _activeMedia.value = state
    }

    fun clearFor(pwaId: String) {
        if (_activeMedia.value?.pwaId == pwaId) {
            _activeMedia.value = null
        }
    }

    fun clear() {
        _activeMedia.value = null
    }
}

object PwaNotificationCounts {
    private val _counts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val counts: StateFlow<Map<String, Int>> = _counts.asStateFlow()

    fun increment(pwaId: String): Int {
        val updated = _counts.value.toMutableMap()
        val next = (updated[pwaId] ?: 0) + 1
        updated[pwaId] = next
        _counts.value = updated
        return next
    }

    fun clear(pwaId: String) {
        if (_counts.value.containsKey(pwaId)) {
            _counts.value = _counts.value.toMutableMap().apply { remove(pwaId) }
        }
    }

    fun getCount(pwaId: String): Int = _counts.value[pwaId] ?: 0
}

object PwaRegistryStore {
    private const val TAG = "PwaRegistryStore"
    private const val REGISTRY_FILE = "pwa_registry.json"

    private val lock = Any()
    @Volatile
    private var loaded = false

    private val _apps = MutableStateFlow<List<InstalledPwa>>(emptyList())
    val apps: StateFlow<List<InstalledPwa>> = _apps.asStateFlow()

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val file = registryFile(context)
            val parsed = if (file.exists()) {
                runCatching {
                    val content = file.readText(StandardCharsets.UTF_8)
                    val array = JSONArray(content)
                    buildList {
                        for (i in 0 until array.length()) {
                            array.optJSONObject(i)?.let { add(InstalledPwa.fromJson(it)) }
                        }
                    }
                }.onFailure { ex ->
                    Log.w(TAG, "Failed to read PWA registry: ${ex.message}")
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            _apps.value = parsed.sortedBy { it.name.lowercase() }
            loaded = true
        }
    }

    fun getById(context: Context, id: String): InstalledPwa? {
        ensureLoaded(context)
        return _apps.value.firstOrNull { it.id == id }
    }

    fun install(context: Context, pwa: InstalledPwa): InstalledPwa {
        ensureLoaded(context)
        synchronized(lock) {
            val next = _apps.value.filterNot { it.id == pwa.id } + pwa
            persistLocked(context, next)
        }
        return pwa
    }

    fun update(context: Context, pwa: InstalledPwa): InstalledPwa {
        ensureLoaded(context)
        synchronized(lock) {
            val existing = _apps.value.firstOrNull { it.id == pwa.id }
            val merged = if (existing != null) pwa.copy(installedAtMs = existing.installedAtMs) else pwa
            val next = _apps.value.filterNot { it.id == merged.id } + merged
            persistLocked(context, next)
            return merged
        }
    }

    suspend fun checkForUpdate(context: Context, id: String): InstalledPwa? {
        val current = getById(context, id) ?: return null
        return PwaManifestFetcher.refreshInstalled(context, current)
    }

    fun uninstall(context: Context, id: String): Boolean {
        ensureLoaded(context)
        val removed = synchronized(lock) {
            val target = _apps.value.firstOrNull { it.id == id } ?: return false
            target.iconPath?.let { path ->
                runCatching { File(path).takeIf(File::exists)?.delete() }
                    .onFailure { ex -> Log.w(TAG, "Failed to delete icon $path: ${ex.message}") }
            }
            val next = _apps.value.filterNot { it.id == id }
            persistLocked(context, next)
            true
        }
        if (removed) {
            PwaMediaBus.clearFor(id)
            PwaNotificationCounts.clear(id)
        }
        return removed
    }

    fun clearPwaData(context: Context, pwa: InstalledPwa) {
        runCatching {
            val origin = originOf(pwa.startUrl)
            if (origin != null) {
                WebStorage.getInstance().deleteOrigin(origin)
            }
            CookieManager.getInstance().flush()
        }.onFailure { ex ->
            Log.w(TAG, "Failed clearing web storage for ${pwa.id}: ${ex.message}")
        }
        PwaNotificationCounts.clear(pwa.id)
        PwaMediaBus.clearFor(pwa.id)
    }

    fun buildLaunchIntent(context: Context, pwa: InstalledPwa): Intent =
        Intent(context, PwaHostActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("${PwaHostActivity.DEEP_LINK_SCHEME}://${PwaHostActivity.DEEP_LINK_HOST}?id=${Uri.encode(pwa.id)}")
            putExtra(PwaHostActivity.EXTRA_PWA_ID, pwa.id)
            putExtra(PwaHostActivity.EXTRA_START_URL, pwa.startUrl)
            addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }

    fun requestPinShortcut(context: Context, pwa: InstalledPwa): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val iconBitmap = loadIconBitmap(pwa) ?: createFallbackIcon(pwa)
        val shortcut = ShortcutInfoCompat.Builder(context, "pwa_${pwa.id}")
            .setShortLabel(pwa.shortName.ifBlank { pwa.name })
            .setLongLabel(pwa.name)
            .setIcon(IconCompat.createWithBitmap(iconBitmap))
            .setIntent(buildLaunchIntent(context, pwa))
            .build()
        return runCatching {
            ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
        }.onFailure { ex ->
            Log.w(TAG, "Failed to request pin shortcut for ${pwa.id}: ${ex.message}")
        }.getOrDefault(false)
    }

    internal fun loadIconBitmap(pwa: InstalledPwa): Bitmap? {
        val path = pwa.iconPath ?: return null
        val file = File(path)
        if (!file.exists()) return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    internal fun createFallbackIcon(pwa: InstalledPwa, sizePx: Int = 192): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val bgColor = runCatching {
            pwa.themeColorHex?.let(Color::parseColor) ?: Color.parseColor("#1D4ED8")
        }.getOrDefault(Color.parseColor("#1D4ED8"))
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        canvas.drawRoundRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), sizePx * 0.24f, sizePx * 0.24f, bgPaint)
        val label = (pwa.shortName.ifBlank { pwa.name }).trim().take(1).uppercase()
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isLightColor(bgColor)) Color.BLACK else Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = sizePx * 0.46f
            isFakeBoldText = true
        }
        val yOffset = sizePx / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, sizePx / 2f, yOffset, textPaint)
        return bitmap
    }

    private fun isLightColor(color: Int): Boolean {
        val luminance = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0
        return luminance > 0.62
    }

    private fun persistLocked(context: Context, items: List<InstalledPwa>) {
        val sorted = items.sortedBy { it.name.lowercase() }
        val array = JSONArray()
        sorted.forEach { array.put(it.toJson()) }
        val target = registryFile(context)
        val temp = File(target.parentFile, "${target.name}.tmp")
        runCatching {
            temp.writeText(array.toString(2), StandardCharsets.UTF_8)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                target.writeText(array.toString(2), StandardCharsets.UTF_8)
                temp.delete()
            }
        }.onFailure { ex ->
            Log.w(TAG, "Failed persisting PWA registry: ${ex.message}")
        }
        _apps.value = sorted
    }

    private fun registryFile(context: Context): File = File(context.filesDir, REGISTRY_FILE)

    private fun originOf(url: String): String? =
        runCatching {
            val uri = Uri.parse(url)
            val scheme = uri.scheme ?: return null
            val authority = uri.authority ?: return null
            "$scheme://$authority"
        }.getOrNull()
}
