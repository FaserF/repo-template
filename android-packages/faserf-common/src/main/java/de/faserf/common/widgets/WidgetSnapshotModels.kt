// SPDX-License-Identifier: MIT
package de.faserf.common.widgets

/** Shared cross-module identifiers for all 18 Smart Home Launcher native widgets. */
enum class WidgetSnapshotId {
    AT_A_GLANCE,
    WEATHER,
    CALENDAR,
    HOME_CONTROLS,
    MEDIA_NOW_PLAYING,
    QUICK_ACTIONS,
    PRIVATE_DNS,
    TAILSCALE,
    DBF_DEPARTURES,
    FINANCE_HUB,
    OPENWRT,
    SHIELD_DNS,
    AEGIS_BOT,
    PAPERLESS_NGX,
    HERMES_AI,
    JELLYFIN_PICKS,
    LIVE_UPDATES,
    FLEET_STATUS,
    CUSTOM_METRIC,
}

enum class WidgetFreshnessState {
    LIVE,
    CACHED_FRESH,
    CACHED_STALE,
    NEVER_FETCHED,
}

enum class WidgetSizeClass {
    NARROW_COMPACT,
    COMPACT,
    WIDE_COMPACT,
    STANDARD,
    TALL,
    HERO,
}

enum class WidgetHealth {
    OK,
    WARN,
    ERROR,
    OFFLINE,
    UNCONFIGURED,
    LOADING,
}

enum class WidgetSpanHint {
    HERO,
    WIDE,
    COMPACT,
}

enum class WidgetCategory {
    ESSENTIALS,
    HOME_AND_MEDIA,
    AI_AND_FLEET,
    COMMUTE_AND_NETWORK,
    INTEGRATIONS,
}

data class WidgetMetric(
    val label: String,
    val value: String,
    val isAlert: Boolean = false,
) {
    fun displayText(): String = when {
        label.isNotBlank() && value.isNotBlank() -> "$label: $value"
        value.isNotBlank() -> value
        else -> label
    }
}

data class WidgetActionSpec(
    val id: String,
    val label: String,
    val iconKey: String = "",
    val isPrimary: Boolean = false,
)

/**
 * Unified snapshot model feeding TV Bento cards, Phone SmartHome Widgets,
 * Phone Home Grid tiles, and Android OS Glance AppWidgets.
 */
data class WidgetSnapshot(
    val id: WidgetSnapshotId,
    val title: String,
    val headline: String = "",
    val subtitle: String = "",
    val badge: String = "",
    val heroValue: String = "",
    val metrics: List<WidgetMetric> = emptyList(),
    val actions: List<WidgetActionSpec> = emptyList(),
    val health: WidgetHealth = WidgetHealth.OK,
    val updatedAtEpochMs: Long = 0L,
    val isConfigured: Boolean = true,
    val isStale: Boolean = false,
    val errorReason: String = "",
    val cachedFallback: Boolean = false,
    val progressPercent: Int? = null,
    val extraLines: List<String> = emptyList(),
    val category: WidgetCategory = WidgetCategory.INTEGRATIONS,
    val defaultSpan: WidgetSpanHint = WidgetSpanHint.COMPACT,
)

/** Pure-Kotlin responsive layout & compaction rules shared by Phone Grid & TV Bento widgets. */
object WidgetPresentationPolicy {
    /** Marks widgets whose data is already presented permanently by the Phone top SmartSpace header. */
    fun isRedundantOnPhoneHeader(id: WidgetSnapshotId, topHeaderActive: Boolean = true): Boolean =
        topHeaderActive && id == WidgetSnapshotId.AT_A_GLANCE

    /**
     * Computes default `(spanX, spanY)` grid dimensions keeping empty/status widgets slim (`spanY = 1`)
     * instead of oversized empty boxes.
     */
    fun defaultSpanFor(id: WidgetSnapshotId, gridColumns: Int): Pair<Int, Int> {
        val cols = gridColumns.coerceAtLeast(2)
        val half = (cols / 2).coerceAtLeast(2)
        val wide = (cols - 1).coerceAtLeast(half)
        return when (id) {
            WidgetSnapshotId.AT_A_GLANCE,
            WidgetSnapshotId.LIVE_UPDATES,
            WidgetSnapshotId.MEDIA_NOW_PLAYING,
            -> cols to 1

            WidgetSnapshotId.HOME_CONTROLS,
            WidgetSnapshotId.WEATHER,
            WidgetSnapshotId.CALENDAR,
            WidgetSnapshotId.DBF_DEPARTURES,
            WidgetSnapshotId.QUICK_ACTIONS,
            -> half to 1

            WidgetSnapshotId.JELLYFIN_PICKS -> wide.coerceAtMost(cols) to 1
            else -> half to 1
        }
    }

    /** True when the widget should render as a slim 1-row status/empty card instead of a tall grid box. */
    fun shouldRenderCompactStatus(snapshot: WidgetSnapshot): Boolean =
        !snapshot.isConfigured ||
            snapshot.health == WidgetHealth.UNCONFIGURED ||
            (snapshot.metrics.isEmpty() && snapshot.extraLines.isEmpty() &&
                snapshot.health in setOf(WidgetHealth.OFFLINE, WidgetHealth.ERROR, WidgetHealth.LOADING))

    /** True when secondary text badge pills should collapse to a compact dot to protect short titles. */
    fun shouldCollapseBadgeToDot(cellWidthDp: Int): Boolean = cellWidthDp in 1 until 185

    /** Maximum number of poster cards to show side-by-side without crushing titles. */
    fun maxMediaPosterCount(cellWidthDp: Int): Int = when {
        cellWidthDp in 1 until 200 -> 1
        cellWidthDp in 200 until 320 -> 2
        else -> 3
    }

    /** Classifies any rendered widget container into responsive layout buckets. */
    fun resolveSizeClass(widthDp: Int, heightDp: Int): WidgetSizeClass = when {
        widthDp >= 300 && heightDp >= 140 -> WidgetSizeClass.HERO
        widthDp >= 240 && heightDp < 110 -> WidgetSizeClass.WIDE_COMPACT
        widthDp < 165 && heightDp < 120 -> WidgetSizeClass.NARROW_COMPACT
        heightDp >= 170 -> WidgetSizeClass.TALL
        widthDp >= 220 -> WidgetSizeClass.STANDARD
        else -> WidgetSizeClass.COMPACT
    }

    /** Maps timestamp + staleness flags into a crisp indicator state. */
    fun freshnessState(
        updatedAtEpochMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        isStale: Boolean = false,
        cachedFallback: Boolean = false,
    ): WidgetFreshnessState = when {
        updatedAtEpochMs <= 0L -> WidgetFreshnessState.NEVER_FETCHED
        isStale || (nowMs - updatedAtEpochMs) > WidgetDesignSpec.STALE_THRESHOLD_MS -> WidgetFreshnessState.CACHED_STALE
        cachedFallback -> WidgetFreshnessState.CACHED_FRESH
        else -> WidgetFreshnessState.LIVE
    }

    /** Strips verbose qualifiers (e.g. `" via ..."`, `", Bahnhof"`) on narrow 2-column cards. */
    fun compactTitleForWidth(title: String, widthDp: Int): String {
        val clean = title.trim()
        if (widthDp <= 0 || widthDp >= 185) return clean
        return clean
            .substringBefore(" via ")
            .substringBefore(" · ")
            .substringBefore(",")
            .removeSuffix(" S-Bahn")
            .removeSuffix(" Bahnhof")
            .trim()
            .ifEmpty { clean }
    }

    /** Calculates body line budget from container size and density preference. */
    fun maxBodyLines(sizeClass: WidgetSizeClass, density: WidgetDensity): Int {
        val base = when (sizeClass) {
            WidgetSizeClass.NARROW_COMPACT, WidgetSizeClass.COMPACT -> 1
            WidgetSizeClass.WIDE_COMPACT -> 2
            WidgetSizeClass.STANDARD -> 2
            WidgetSizeClass.TALL, WidgetSizeClass.HERO -> 4
        }
        return when (density) {
            WidgetDensity.COMPACT -> maxOf(1, base - 1)
            WidgetDensity.BALANCED -> base
            WidgetDensity.RICH -> base + 1
        }
    }
}

/** Shared pure-Kotlin design tokens for consistent Bento & Glance widget geometry. */
object WidgetDesignSpec {
    const val CORNER_HERO_DP = 28
    const val CORNER_CARD_DP = 22
    const val CORNER_GLANCE_DP = 22
    const val CORNER_PILL_DP = 999
    const val MIN_TOUCH_TARGET_DP = 48
    const val STALE_THRESHOLD_MS = 10L * 60L * 1_000L
    const val AUTO_REFRESH_INTERVAL_MS = 2L * 60L * 1_000L
}
