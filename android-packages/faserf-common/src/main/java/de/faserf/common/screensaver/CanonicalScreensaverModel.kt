// SPDX-License-Identifier: MIT
package de.faserf.common.screensaver

/**
 * Shared pure-JVM/Android data model & formatting basis for BOTH:
 * - Android TV Dashboard Screensaver (full layout identical online & offline using `"-"`)
 * - Phone Charging Ambient Dream (keeps its own dedicated OLED layout, reuses helpers!)
 *
 * Layouts remain strictly separated per device goal while sharing code here.
 */
object CanonicalScreensaverFormat {
    const val PLACEHOLDER = "-"

    fun valueOrPlaceholder(raw: String?, unit: String = ""): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty() || clean.equals("unknown", true) || clean.equals("unavailable", true) || clean == "null") {
            return PLACEHOLDER
        }
        return if (unit.isNotBlank() && !clean.endsWith(unit)) "$clean$unit" else clean
    }

    /** Computes deterministic OLED burn-in pixel shift offsets within ±[maxPx]. */
    fun burnInShiftPx(tickIndex: Long, maxPx: Float = 10f): Pair<Float, Float> {
        val pattern = listOf(
            0f to 0f,
            0.7f to -0.5f,
            -0.6f to 0.8f,
            0.5f to 0.6f,
            -0.8f to -0.4f,
            0.3f to -0.9f,
        )
        val (dx, dy) = pattern[((tickIndex % pattern.size) + pattern.size).toInt() % pattern.size]
        return (dx * maxPx) to (dy * maxPx)
    }

    /** Normalizes ambient brightness/dimming factor safely across TV and OLED phone screens. */
    fun computeDimFactor(elapsedMs: Long, dimAfterMs: Long, minFactor: Float = 0.28f): Float {
        if (dimAfterMs <= 0L || elapsedMs < dimAfterMs) return 1.0f
        val rampMs = 30_000L
        val over = (elapsedMs - dimAfterMs).coerceIn(0L, rampMs)
        val t = over.toFloat() / rampMs.toFloat()
        return (1.0f - (1.0f - minFactor.coerceIn(0.08f, 1.0f)) * t).coerceIn(minFactor, 1.0f)
    }
}

data class ScreensaverHourlySlot(
    val hourLabel: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val tempLabel: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val iconLabel: String = CanonicalScreensaverFormat.PLACEHOLDER,
)

data class ScreensaverKpiSlot(
    val key: String,
    val label: String,
    val value: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val detail: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val accentHex: String = "#38BDF8",
)

data class ScreensaverTileSlot(
    val key: String,
    val title: String,
    val value: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val subtitle: String = CanonicalScreensaverFormat.PLACEHOLDER,
)

data class CanonicalScreensaverSnapshot(
    val timeText: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val secondsText: String = "",
    val dateText: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val scenarioBadge: String = "AMBIENT",
    val haConnected: Boolean = false,
    val statusLabel: String = "OFFLINE",
    val weatherTemp: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val weatherCondition: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val weatherHighLow: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val warningText: String = "",
    val hourlySlots: List<ScreensaverHourlySlot> = emptyList(),
    val homeTiles: List<ScreensaverTileSlot> = emptyList(),
    val kpis: List<ScreensaverKpiSlot> = emptyList(),
    val mediaTitle: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val mediaSubtitle: String = CanonicalScreensaverFormat.PLACEHOLDER,
    val mediaActive: Boolean = false,
    val wallpaperCredit: String = "",
)

/**
 * Guarantees fixed canonical slot counts for the TV Dashboard Screensaver so online HA mode
 * and offline fallback mode NEVER differ in layout geometry — missing data renders as `"-"`.
 */
object CanonicalScreensaverModel {
    private val P = CanonicalScreensaverFormat.PLACEHOLDER

    fun withPlaceholders(
        live: CanonicalScreensaverSnapshot?,
        german: Boolean = true,
    ): CanonicalScreensaverSnapshot {
        val base = live ?: CanonicalScreensaverSnapshot()
        val hourly = (0 until 4).map { idx ->
            val src = base.hourlySlots.getOrNull(idx)
            ScreensaverHourlySlot(
                hourLabel = CanonicalScreensaverFormat.valueOrPlaceholder(src?.hourLabel),
                tempLabel = CanonicalScreensaverFormat.valueOrPlaceholder(src?.tempLabel),
                iconLabel = CanonicalScreensaverFormat.valueOrPlaceholder(src?.iconLabel),
            )
        }
        val tileDefaults = listOf(
            ScreensaverTileSlot("energy", if (german) "Energie" else "Energy", P, P),
            ScreensaverTileSlot("lights", if (german) "Lichter" else "Lights", P, P),
            ScreensaverTileSlot("climate", if (german) "Klima" else "Climate", P, P),
            ScreensaverTileSlot("calendar", if (german) "Nächster Termin" else "Next Event", P, P),
        )
        val tilesByKey = base.homeTiles.associateBy { it.key.lowercase() }
        val homeTiles = tileDefaults.map { def ->
            val src = tilesByKey[def.key]
            ScreensaverTileSlot(
                key = def.key,
                title = src?.title?.takeIf { it.isNotBlank() } ?: def.title,
                value = CanonicalScreensaverFormat.valueOrPlaceholder(src?.value),
                subtitle = CanonicalScreensaverFormat.valueOrPlaceholder(src?.subtitle),
            )
        }
        val kpiDefaults = listOf(
            ScreensaverKpiSlot("power", if (german) "Leistung" else "Power", P, P, "#34D399"),
            ScreensaverKpiSlot("indoor_temp", if (german) "Innen" else "Indoor", P, P, "#38BDF8"),
            ScreensaverKpiSlot("active_lights", if (german) "Lichter" else "Lights", P, P, "#FBBF24"),
            ScreensaverKpiSlot("status", if (german) "System" else "Status", P, P, "#A78BFA"),
        )
        val kpisByKey = base.kpis.associateBy { it.key.lowercase() }
        val kpis = kpiDefaults.mapIndexed { idx, def ->
            val src = kpisByKey[def.key] ?: base.kpis.getOrNull(idx)
            ScreensaverKpiSlot(
                key = def.key,
                label = src?.label?.takeIf { it.isNotBlank() } ?: def.label,
                value = CanonicalScreensaverFormat.valueOrPlaceholder(src?.value),
                detail = CanonicalScreensaverFormat.valueOrPlaceholder(src?.detail),
                accentHex = src?.accentHex?.takeIf { it.isNotBlank() } ?: def.accentHex,
            )
        }
        return CanonicalScreensaverSnapshot(
            timeText = CanonicalScreensaverFormat.valueOrPlaceholder(base.timeText),
            secondsText = base.secondsText.trim(),
            dateText = CanonicalScreensaverFormat.valueOrPlaceholder(base.dateText),
            scenarioBadge = base.scenarioBadge.ifBlank { "AMBIENT" },
            haConnected = base.haConnected,
            statusLabel = base.statusLabel.ifBlank { if (base.haConnected) "LIVE" else "OFFLINE" },
            weatherTemp = CanonicalScreensaverFormat.valueOrPlaceholder(base.weatherTemp),
            weatherCondition = CanonicalScreensaverFormat.valueOrPlaceholder(base.weatherCondition),
            weatherHighLow = CanonicalScreensaverFormat.valueOrPlaceholder(base.weatherHighLow),
            warningText = base.warningText.trim(),
            hourlySlots = hourly,
            homeTiles = homeTiles,
            kpis = kpis,
            mediaTitle = CanonicalScreensaverFormat.valueOrPlaceholder(base.mediaTitle),
            mediaSubtitle = CanonicalScreensaverFormat.valueOrPlaceholder(base.mediaSubtitle),
            mediaActive = base.mediaActive,
            wallpaperCredit = base.wallpaperCredit.trim(),
        )
    }
}
