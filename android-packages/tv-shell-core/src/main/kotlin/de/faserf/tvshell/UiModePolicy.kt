// SPDX-License-Identifier: MIT
package de.faserf.tvshell

/**
 * User-selected adaptive UI mode across Android dual APKs, Linux TV OS, Windows Desktop, and Web PWA.
 * TV-only builds (such as `armv7-tv`) pass `isLockedTvOnly = true` in [DeviceCapabilities].
 */
enum class AdaptiveUiMode(val wire: String, val label: String) {
    AUTO("auto", "Auto"),
    TV("tv", "TV Mode"),
    DESKTOP("desktop", "Desktop"),
    MOBILE("mobile", "Mobile"),
    ;

    companion object {
        fun fromWire(raw: String?): AdaptiveUiMode = when (raw?.trim()?.lowercase()) {
            "tv", "television", "couch" -> TV
            "desktop", "pc" -> DESKTOP
            "mobile", "phone" -> MOBILE
            else -> AUTO
        }
    }
}

/** Concrete rendered layout surface resolved from [AdaptiveUiMode] and hardware capabilities. */
enum class ResolvedSurfaceMode(val wire: String) {
    TV("tv"),
    DESKTOP("desktop"),
    MOBILE("mobile"),
}

/** Snapshot of runtime device/session capabilities used for deterministic UI mode resolution. */
data class DeviceCapabilities(
    val isLockedTvOnly: Boolean = false,
    val isTvHardware: Boolean = false,
    val isTvOsSession: Boolean = false,
    val isHdmiKiosk: Boolean = false,
    val hasTouch: Boolean = false,
    val hasGamepadFocus: Boolean = false,
    val isDesktopOs: Boolean = false,
    val viewportWidthDp: Int = 1280,
)

/**
 * Single source of truth for Auto/TV/Desktop/Mobile resolution shared across
 * Android, Linux TV OS, Windows Couch TV Mode, and Web PWA.
 */
object UiModePolicy {
    const val MOBILE_MAX_WIDTH_DP = 768
    const val TV_MIN_WIDTH_DP = 960

    fun resolve(requested: AdaptiveUiMode, caps: DeviceCapabilities): ResolvedSurfaceMode {
        if (caps.isLockedTvOnly) return ResolvedSurfaceMode.TV
        return when (requested) {
            AdaptiveUiMode.TV -> ResolvedSurfaceMode.TV
            AdaptiveUiMode.DESKTOP -> ResolvedSurfaceMode.DESKTOP
            AdaptiveUiMode.MOBILE -> ResolvedSurfaceMode.MOBILE
            AdaptiveUiMode.AUTO -> resolveAuto(caps)
        }
    }

    private fun resolveAuto(caps: DeviceCapabilities): ResolvedSurfaceMode = when {
        caps.isTvHardware || caps.isTvOsSession || caps.isHdmiKiosk -> ResolvedSurfaceMode.TV
        caps.hasGamepadFocus && caps.viewportWidthDp >= TV_MIN_WIDTH_DP -> ResolvedSurfaceMode.TV
        caps.isDesktopOs -> ResolvedSurfaceMode.DESKTOP
        caps.hasTouch && caps.viewportWidthDp < MOBILE_MAX_WIDTH_DP -> ResolvedSurfaceMode.MOBILE
        caps.viewportWidthDp < MOBILE_MAX_WIDTH_DP -> ResolvedSurfaceMode.MOBILE
        else -> ResolvedSurfaceMode.DESKTOP
    }

    /** Returns allowed manual selector modes for a given surface (omitting irrelevant choices). */
    fun availableModes(caps: DeviceCapabilities): List<AdaptiveUiMode> = when {
        caps.isLockedTvOnly -> listOf(AdaptiveUiMode.TV)
        caps.isDesktopOs -> listOf(AdaptiveUiMode.AUTO, AdaptiveUiMode.TV, AdaptiveUiMode.DESKTOP)
        caps.hasTouch && !caps.isDesktopOs -> listOf(AdaptiveUiMode.AUTO, AdaptiveUiMode.MOBILE, AdaptiveUiMode.TV)
        else -> listOf(AdaptiveUiMode.AUTO, AdaptiveUiMode.TV, AdaptiveUiMode.DESKTOP, AdaptiveUiMode.MOBILE)
    }

    /** Converts legacy boolean forceTvMode flags cleanly into [AdaptiveUiMode]. */
    fun fromLegacyForceTvMode(forceTvMode: Boolean, storedUiMode: String? = null): AdaptiveUiMode {
        if (!storedUiMode.isNullOrBlank()) return AdaptiveUiMode.fromWire(storedUiMode)
        return if (forceTvMode) AdaptiveUiMode.TV else AdaptiveUiMode.AUTO
    }
}
