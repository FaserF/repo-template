// SPDX-License-Identifier: MIT
package de.faserf.common.widgets

import org.json.JSONArray
import org.json.JSONObject

/** Visual container styles supported uniformly across Phone Grid, SmartSpace, Cevlon Hub, TV Bento & Glance. */
enum class WidgetSurfaceStyle {
    AUTO_BESPOKE,
    LIQUID_GLASS,
    FROSTED,
    TONAL,
    SOLID,
    CLEAR,
}

/** Domain-native visual archetype allowing each widget category to render its own UI idiom. */
enum class WidgetDomainArchetype {
    HERO_AMBIENT,
    WEATHER_ATMOSPHERE,
    TRANSIT_BOARD,
    MEDIA_ARTWORK,
    SMART_HOME_MATRIX,
    AI_PROMPT,
    INFRA_TELEMETRY,
    CALENDAR_EDITORIAL,
    QUIET_STRIP,
}

/** M3 Expressive shape geometry presets for launcher widgets. */
enum class WidgetShapePreset {
    EXPRESSIVE_ROUNDED,
    SQUIRCLE,
    SOFT_RECT,
    PILL,
    AUTO,
}

/** Content density affecting line counts, spacing, and quick-action visibility. */
enum class WidgetDensity {
    COMPACT,
    BALANCED,
    RICH,
}

/** Color accent resolution strategy for widget chrome and indicators. */
enum class WidgetAccentMode {
    AUTO_HEALTH,
    WALLPAPER_DYNAMIC,
    CUSTOM_HEX,
    MONOCHROME,
}

/** Tap behavior configurable per individual widget tile. */
enum class WidgetTapBehavior {
    OPEN_DEFAULT,
    REFRESH_INLINE,
    OPEN_STUDIO,
    RUN_PRIMARY_ACTION,
    LAUNCH_APP,
}

/** Curated 1-tap global theme presets in Widget Studio. */
enum class GlobalWidgetThemePreset {
    DOMAIN_BESPOKE,
    LIQUID_GLASS_MODERN,
    M3_EXPRESSIVE,
    MINIMAL_PIXEL,
    HIGH_CONTRAST_PRO,
}

/** Global default widget styling applied to every tile unless overridden per tile. */
data class GlobalWidgetThemeConfig(
    val preset: GlobalWidgetThemePreset = GlobalWidgetThemePreset.LIQUID_GLASS_MODERN,
    val surfaceStyle: WidgetSurfaceStyle = WidgetSurfaceStyle.LIQUID_GLASS,
    val shapePreset: WidgetShapePreset = WidgetShapePreset.EXPRESSIVE_ROUNDED,
    val density: WidgetDensity = WidgetDensity.BALANCED,
    val accentMode: WidgetAccentMode = WidgetAccentMode.AUTO_HEALTH,
    val customAccentHex: String = "#38BDF8",
    val containerAlpha: Float = 0.56f,
    val showHeader: Boolean = true,
    val showQuickActions: Boolean = true,
    val showFreshnessBadge: Boolean = true,
    val smartQuietEnabled: Boolean = true,
) {
    companion object {
        fun forPreset(preset: GlobalWidgetThemePreset): GlobalWidgetThemeConfig = when (preset) {
            GlobalWidgetThemePreset.DOMAIN_BESPOKE -> GlobalWidgetThemeConfig(
                preset = preset,
                surfaceStyle = WidgetSurfaceStyle.AUTO_BESPOKE,
                shapePreset = WidgetShapePreset.EXPRESSIVE_ROUNDED,
                density = WidgetDensity.BALANCED,
                accentMode = WidgetAccentMode.AUTO_HEALTH,
                containerAlpha = 0.68f,
            )
            GlobalWidgetThemePreset.LIQUID_GLASS_MODERN -> GlobalWidgetThemeConfig(
                preset = preset,
                surfaceStyle = WidgetSurfaceStyle.LIQUID_GLASS,
                shapePreset = WidgetShapePreset.EXPRESSIVE_ROUNDED,
                density = WidgetDensity.BALANCED,
                accentMode = WidgetAccentMode.AUTO_HEALTH,
                containerAlpha = 0.56f,
            )
            GlobalWidgetThemePreset.M3_EXPRESSIVE -> GlobalWidgetThemeConfig(
                preset = preset,
                surfaceStyle = WidgetSurfaceStyle.TONAL,
                shapePreset = WidgetShapePreset.SQUIRCLE,
                density = WidgetDensity.RICH,
                accentMode = WidgetAccentMode.WALLPAPER_DYNAMIC,
                containerAlpha = 0.86f,
            )
            GlobalWidgetThemePreset.MINIMAL_PIXEL -> GlobalWidgetThemeConfig(
                preset = preset,
                surfaceStyle = WidgetSurfaceStyle.CLEAR,
                shapePreset = WidgetShapePreset.PILL,
                density = WidgetDensity.COMPACT,
                accentMode = WidgetAccentMode.MONOCHROME,
                containerAlpha = 0.28f,
                showQuickActions = false,
            )
            GlobalWidgetThemePreset.HIGH_CONTRAST_PRO -> GlobalWidgetThemeConfig(
                preset = preset,
                surfaceStyle = WidgetSurfaceStyle.SOLID,
                shapePreset = WidgetShapePreset.SOFT_RECT,
                density = WidgetDensity.BALANCED,
                accentMode = WidgetAccentMode.AUTO_HEALTH,
                containerAlpha = 0.96f,
            )
        }
    }
}

/** Fully resolved visual config after merging a per-tile override over global defaults. */
data class ResolvedWidgetVisualConfig(
    val surfaceStyle: WidgetSurfaceStyle,
    val shapePreset: WidgetShapePreset,
    val density: WidgetDensity,
    val accentMode: WidgetAccentMode,
    val customAccentHex: String,
    val containerAlpha: Float,
    val showHeader: Boolean,
    val showQuickActions: Boolean,
    val showFreshnessBadge: Boolean,
    val smartQuietEnabled: Boolean,
)

/** Nullable per-tile visual overrides (null = inherit from [GlobalWidgetThemeConfig]). */
data class WidgetVisualOverride(
    val surfaceStyle: WidgetSurfaceStyle? = null,
    val shapePreset: WidgetShapePreset? = null,
    val density: WidgetDensity? = null,
    val accentMode: WidgetAccentMode? = null,
    val customAccentHex: String? = null,
    val containerAlpha: Float? = null,
    val showHeader: Boolean? = null,
    val showQuickActions: Boolean? = null,
    val showFreshnessBadge: Boolean? = null,
    val smartQuietEnabled: Boolean? = null,
) {
    fun resolve(global: GlobalWidgetThemeConfig): ResolvedWidgetVisualConfig = ResolvedWidgetVisualConfig(
        surfaceStyle = surfaceStyle ?: global.surfaceStyle,
        shapePreset = shapePreset ?: global.shapePreset,
        density = density ?: global.density,
        accentMode = accentMode ?: global.accentMode,
        customAccentHex = customAccentHex?.takeIf { it.isNotBlank() } ?: global.customAccentHex,
        containerAlpha = (containerAlpha ?: global.containerAlpha).coerceIn(0.15f, 1.0f),
        showHeader = showHeader ?: global.showHeader,
        showQuickActions = showQuickActions ?: global.showQuickActions,
        showFreshnessBadge = showFreshnessBadge ?: global.showFreshnessBadge,
        smartQuietEnabled = smartQuietEnabled ?: global.smartQuietEnabled,
    )

    fun isEmpty(): Boolean = surfaceStyle == null &&
        shapePreset == null &&
        density == null &&
        accentMode == null &&
        customAccentHex.isNullOrBlank() &&
        containerAlpha == null &&
        showHeader == null &&
        showQuickActions == null &&
        showFreshnessBadge == null &&
        smartQuietEnabled == null
}

/** Multi-instance data source binding & tap action stored per widget tile. */
data class WidgetDataBinding(
    val weatherLocationName: String = "",
    val weatherLat: Double? = null,
    val weatherLon: Double? = null,
    val weatherFahrenheit: Boolean = false,
    val transitStation: String = "",
    val transitWalkMinutes: Int? = null,
    val haEntityIds: List<String> = emptyList(),
    val customApiUrl: String = "",
    val customApiJsonPath: String = "",
    val customApiLabel: String = "",
    val customApiUnit: String = "",
    val refreshIntervalMinutes: Int = 15,
    val tapBehavior: WidgetTapBehavior = WidgetTapBehavior.OPEN_DEFAULT,
    val tapTargetPackage: String = "",
)

/** Single card entry inside a swipeable multi-widget stack. */
data class WidgetStackEntry(
    val widgetId: String,
    val titleOverride: String = "",
    val dataBinding: WidgetDataBinding = WidgetDataBinding(),
)

/** Swipeable stack configuration (2–5 widgets in a single grid slot). */
data class WidgetStackConfig(
    val entries: List<WidgetStackEntry> = emptyList(),
    val smartRotate: Boolean = true,
    val activeIndex: Int = 0,
) {
    val isStack: Boolean get() = entries.size > 1
}

/** Root per-tile configuration persisted inside `SmartWidgetTile.configJson`. */
data class WidgetTileConfig(
    val visual: WidgetVisualOverride = WidgetVisualOverride(),
    val data: WidgetDataBinding = WidgetDataBinding(),
    val stack: WidgetStackConfig = WidgetStackConfig(),
)

/** Safe UTF-8 JSON codec for [WidgetTileConfig] and [GlobalWidgetThemeConfig]. */
object WidgetTileConfigCodec {
    fun decode(raw: String?): WidgetTileConfig {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "{}") return WidgetTileConfig()
        return runCatching {
            val o = JSONObject(text)
            WidgetTileConfig(
                visual = decodeVisual(o.optJSONObject("visual")),
                data = decodeData(o.optJSONObject("data")),
                stack = decodeStack(o.optJSONObject("stack")),
            )
        }.getOrDefault(WidgetTileConfig())
    }

    fun encode(config: WidgetTileConfig): String {
        val root = JSONObject()
        if (!config.visual.isEmpty()) root.put("visual", encodeVisual(config.visual))
        val dataJson = encodeData(config.data)
        if (dataJson.length() > 0) root.put("data", dataJson)
        if (config.stack.entries.isNotEmpty()) root.put("stack", encodeStack(config.stack))
        return root.toString()
    }

    fun decodeGlobalTheme(raw: String?): GlobalWidgetThemeConfig {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "{}") return GlobalWidgetThemeConfig()
        return runCatching {
            val o = JSONObject(text)
            GlobalWidgetThemeConfig(
                preset = parseEnum(o.optString("preset"), GlobalWidgetThemePreset.LIQUID_GLASS_MODERN),
                surfaceStyle = parseEnum(o.optString("surface"), WidgetSurfaceStyle.LIQUID_GLASS),
                shapePreset = parseEnum(o.optString("shape"), WidgetShapePreset.EXPRESSIVE_ROUNDED),
                density = parseEnum(o.optString("density"), WidgetDensity.BALANCED),
                accentMode = parseEnum(o.optString("accentMode"), WidgetAccentMode.AUTO_HEALTH),
                customAccentHex = o.optString("accentHex").ifBlank { "#38BDF8" },
                containerAlpha = o.optDouble("alpha", 0.56).toFloat().coerceIn(0.15f, 1.0f),
                showHeader = o.optBoolean("showHeader", true),
                showQuickActions = o.optBoolean("showQuickActions", true),
                showFreshnessBadge = o.optBoolean("showFreshness", true),
                smartQuietEnabled = o.optBoolean("smartQuiet", true),
            )
        }.getOrDefault(GlobalWidgetThemeConfig())
    }

    fun encodeGlobalTheme(cfg: GlobalWidgetThemeConfig): String = JSONObject()
        .put("preset", cfg.preset.name)
        .put("surface", cfg.surfaceStyle.name)
        .put("shape", cfg.shapePreset.name)
        .put("density", cfg.density.name)
        .put("accentMode", cfg.accentMode.name)
        .put("accentHex", cfg.customAccentHex)
        .put("alpha", cfg.containerAlpha.coerceIn(0.15f, 1.0f).toDouble())
        .put("showHeader", cfg.showHeader)
        .put("showQuickActions", cfg.showQuickActions)
        .put("showFreshness", cfg.showFreshnessBadge)
        .put("smartQuiet", cfg.smartQuietEnabled)
        .toString()

    private fun decodeVisual(o: JSONObject?): WidgetVisualOverride {
        if (o == null) return WidgetVisualOverride()
        return WidgetVisualOverride(
            surfaceStyle = optEnumOrNull(o, "surface"),
            shapePreset = optEnumOrNull(o, "shape"),
            density = optEnumOrNull(o, "density"),
            accentMode = optEnumOrNull(o, "accentMode"),
            customAccentHex = o.optString("accentHex").takeIf { it.isNotBlank() },
            containerAlpha = if (o.has("alpha")) o.optDouble("alpha").toFloat().coerceIn(0.15f, 1.0f) else null,
            showHeader = if (o.has("showHeader")) o.optBoolean("showHeader") else null,
            showQuickActions = if (o.has("showQuickActions")) o.optBoolean("showQuickActions") else null,
            showFreshnessBadge = if (o.has("showFreshness")) o.optBoolean("showFreshness") else null,
            smartQuietEnabled = if (o.has("smartQuiet")) o.optBoolean("smartQuiet") else null,
        )
    }

    private fun encodeVisual(v: WidgetVisualOverride): JSONObject = JSONObject().apply {
        v.surfaceStyle?.let { put("surface", it.name) }
        v.shapePreset?.let { put("shape", it.name) }
        v.density?.let { put("density", it.name) }
        v.accentMode?.let { put("accentMode", it.name) }
        v.customAccentHex?.takeIf { it.isNotBlank() }?.let { put("accentHex", it) }
        v.containerAlpha?.let { put("alpha", it.coerceIn(0.15f, 1.0f).toDouble()) }
        v.showHeader?.let { put("showHeader", it) }
        v.showQuickActions?.let { put("showQuickActions", it) }
        v.showFreshnessBadge?.let { put("showFreshness", it) }
        v.smartQuietEnabled?.let { put("smartQuiet", it) }
    }

    private fun decodeData(o: JSONObject?): WidgetDataBinding {
        if (o == null) return WidgetDataBinding()
        val entities = buildList {
            val arr = o.optJSONArray("haEntities") ?: return@buildList
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
        }
        return WidgetDataBinding(
            weatherLocationName = o.optString("wName"),
            weatherLat = if (o.has("wLat")) o.optDouble("wLat") else null,
            weatherLon = if (o.has("wLon")) o.optDouble("wLon") else null,
            weatherFahrenheit = o.optBoolean("wF", false),
            transitStation = o.optString("station"),
            transitWalkMinutes = if (o.has("walkMin")) o.optInt("walkMin").coerceIn(1, 60) else null,
            haEntityIds = entities,
            customApiUrl = o.optString("apiUrl"),
            customApiJsonPath = o.optString("apiPath"),
            customApiLabel = o.optString("apiLabel"),
            customApiUnit = o.optString("apiUnit"),
            refreshIntervalMinutes = o.optInt("refreshMin", 15).coerceIn(1, 240),
            tapBehavior = parseEnum(o.optString("tap"), WidgetTapBehavior.OPEN_DEFAULT),
            tapTargetPackage = o.optString("tapPkg"),
        )
    }

    private fun encodeData(d: WidgetDataBinding): JSONObject = JSONObject().apply {
        if (d.weatherLocationName.isNotBlank()) put("wName", d.weatherLocationName)
        d.weatherLat?.let { put("wLat", it) }
        d.weatherLon?.let { put("wLon", it) }
        if (d.weatherFahrenheit) put("wF", true)
        if (d.transitStation.isNotBlank()) put("station", d.transitStation)
        d.transitWalkMinutes?.let { put("walkMin", it.coerceIn(1, 60)) }
        if (d.haEntityIds.isNotEmpty()) put("haEntities", JSONArray(d.haEntityIds))
        if (d.customApiUrl.isNotBlank()) put("apiUrl", d.customApiUrl)
        if (d.customApiJsonPath.isNotBlank()) put("apiPath", d.customApiJsonPath)
        if (d.customApiLabel.isNotBlank()) put("apiLabel", d.customApiLabel)
        if (d.customApiUnit.isNotBlank()) put("apiUnit", d.customApiUnit)
        if (d.refreshIntervalMinutes != 15) put("refreshMin", d.refreshIntervalMinutes.coerceIn(1, 240))
        if (d.tapBehavior != WidgetTapBehavior.OPEN_DEFAULT) put("tap", d.tapBehavior.name)
        if (d.tapTargetPackage.isNotBlank()) put("tapPkg", d.tapTargetPackage)
    }

    private fun decodeStack(o: JSONObject?): WidgetStackConfig {
        if (o == null) return WidgetStackConfig()
        val entries = buildList {
            val arr = o.optJSONArray("entries") ?: return@buildList
            for (i in 0 until minOf(arr.length(), 5)) {
                val item = arr.optJSONObject(i) ?: continue
                val wid = item.optString("id").trim()
                if (wid.isNotEmpty()) {
                    add(WidgetStackEntry(wid, item.optString("title"), decodeData(item.optJSONObject("data"))))
                }
            }
        }
        return WidgetStackConfig(
            entries = entries,
            smartRotate = o.optBoolean("smartRotate", true),
            activeIndex = o.optInt("active", 0).coerceAtLeast(0),
        )
    }

    private fun encodeStack(s: WidgetStackConfig): JSONObject = JSONObject().apply {
        put("smartRotate", s.smartRotate)
        put("active", s.activeIndex.coerceAtLeast(0))
        put(
            "entries",
            JSONArray().apply {
                s.entries.take(5).forEach { entry ->
                    put(
                        JSONObject()
                            .put("id", entry.widgetId)
                            .apply {
                                if (entry.titleOverride.isNotBlank()) put("title", entry.titleOverride)
                                val d = encodeData(entry.dataBinding)
                                if (d.length() > 0) put("data", d)
                            },
                    )
                }
            },
        )
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, default: T): T {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return default
        return enumValues<T>().firstOrNull { it.name.equals(clean, ignoreCase = true) } ?: default
    }

    private inline fun <reified T : Enum<T>> optEnumOrNull(o: JSONObject, key: String): T? {
        if (!o.has(key)) return null
        val clean = o.optString(key).trim()
        return enumValues<T>().firstOrNull { it.name.equals(clean, ignoreCase = true) }
    }
}
