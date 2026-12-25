// SPDX-License-Identifier: MIT
package de.faserf.designsystem.tv

import android.content.Context
import android.os.Build
import android.view.Display
import android.view.WindowManager
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.roundToInt

/** Supported HDR formats parsed from `Display.HdrCapabilities` (API 24+). */
enum class TvHdrFormat {
    DOLBY_VISION,
    HDR10_PLUS,
    HDR10,
    HLG,
}

/** Pure-JVM display mode descriptor for refresh-rate matching and unit tests. */
data class TvDisplayModeInfo(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRateHz: Float,
    val supportsSeamless: Boolean = false,
)

/** Snapshot of probed display quality and HDR capabilities on Google TV 11–16+. */
data class TvDisplayQualityCapabilities(
    val sdkInt: Int,
    val mediaQualityServiceAvailable: Boolean,
    val supportedHdrFormats: Set<TvHdrFormat>,
    val availableModes: List<TvDisplayModeInfo>,
    val activeModeId: Int = -1,
)

const val TV_MEDIA_QUALITY_MIN_SDK: Int = 36
private const val MEDIA_QUALITY_SERVICE_NAME = "media_quality"
private const val MEDIA_QUALITY_MANAGER_CLASS = "android.media.quality.MediaQualityManager"

// Matches Display.HdrCapabilities constants without requiring Android runtime in pure-JVM tests.
private const val HDR_TYPE_DOLBY_VISION = 1
private const val HDR_TYPE_HDR10 = 2
private const val HDR_TYPE_HLG = 3
private const val HDR_TYPE_HDR10_PLUS = 4

/** Pure-JVM check for Google TV 16 `MediaQualityManager` availability. */
fun isMediaQualityApiAvailable(sdkInt: Int, hasSystemService: Boolean): Boolean =
    sdkInt >= TV_MEDIA_QUALITY_MIN_SDK && hasSystemService

/** Parses raw `Display.HdrCapabilities.supportedHdrTypes` ints into typed [TvHdrFormat] values. */
fun parseHdrTypes(rawHdrTypes: IntArray): Set<TvHdrFormat> = buildSet {
    for (type in rawHdrTypes) {
        when (type) {
            HDR_TYPE_DOLBY_VISION -> add(TvHdrFormat.DOLBY_VISION)
            HDR_TYPE_HDR10 -> add(TvHdrFormat.HDR10)
            HDR_TYPE_HLG -> add(TvHdrFormat.HLG)
            HDR_TYPE_HDR10_PLUS -> add(TvHdrFormat.HDR10_PLUS)
        }
    }
}

private data class ModeScore(
    val matchTier: Int, // 0 = exact rate, 1 = clean integer multiple (pulldown-free), 2 = near fractional match, 3 = fallback
    val seamlessPenalty: Int, // 0 if seamless or preference off, 1 if non-seamless
    val errorHz: Float,
    val pixels: Long,
) : Comparable<ModeScore> {
    override fun compareTo(other: ModeScore): Int {
        if (matchTier != other.matchTier) return matchTier.compareTo(other.matchTier)
        if (seamlessPenalty != other.seamlessPenalty) return seamlessPenalty.compareTo(other.seamlessPenalty)
        val errCmp = errorHz.compareTo(other.errorHz)
        if (errCmp != 0) return errCmp
        return other.pixels.compareTo(pixels) // prefer higher resolution on tie
    }
}

/**
 * Pure-JVM selector matching cinema and broadcast frame rates
 * (`23.976`, `24`, `25`, `29.97`, `50`, `59.94`, `60` Hz) and integer multiples (`48`/`50`/`59.94`/`60`/`120` Hz).
 * When [preferSeamless] is `true`, seamless-switching modes win ties and equal match tiers.
 */
fun selectBestDisplayMode(
    modes: List<TvDisplayModeInfo>,
    targetFps: Float,
    preferSeamless: Boolean = true,
): TvDisplayModeInfo? {
    if (modes.isEmpty()) return null
    if (targetFps <= 0f || targetFps.isNaN()) return modes.first()

    val exactToleranceHz = 0.05f
    val multipleToleranceHz = 0.08f
    val fractionalToleranceHz = 0.15f

    return modes.minByOrNull { mode ->
        val rate = mode.refreshRateHz
        val directDelta = abs(rate - targetFps)
        val ratio = if (rate >= targetFps) rate / targetFps else 0f
        val nearestMultiple = ratio.roundToInt().coerceAtLeast(1)
        val multipleDelta = if (rate >= targetFps) abs(rate - targetFps * nearestMultiple) else Float.MAX_VALUE

        val (tier, error) = when {
            directDelta <= exactToleranceHz -> 0 to directDelta
            multipleDelta <= multipleToleranceHz && nearestMultiple <= 5 -> 1 to multipleDelta
            directDelta <= fractionalToleranceHz -> 2 to directDelta
            else -> 3 to directDelta
        }
        val seamlessPenalty = if (preferSeamless && !mode.supportsSeamless) 1 else 0
        ModeScore(
            matchTier = tier,
            seamlessPenalty = seamlessPenalty,
            errorHz = error,
            pixels = mode.width.toLong() * mode.height.toLong(),
        )
    }
}

@RequiresApi(31)
private object Api31DisplayModeOps {
    fun hasAlternativeSeamlessRates(mode: Display.Mode): Boolean =
        runCatching { mode.alternativeRefreshRates.isNotEmpty() }.getOrDefault(false)
}

/**
 * Display quality bridge supporting:
 * - Google TV 16 (API 36+): safe reflective probe & profile selection on `MediaQualityManager`
 * - Google TV 11–15 (API 30–35): `Display.HdrCapabilities` parsing + seamless refresh-rate matching
 */
object TvDisplayQualityBridge {
    fun probeMediaQualityService(context: Context): Any? {
        if (Build.VERSION.SDK_INT < TV_MEDIA_QUALITY_MIN_SDK) return null
        return runCatching {
            val mgrClass = Class.forName(MEDIA_QUALITY_MANAGER_CLASS)
            context.getSystemService(MEDIA_QUALITY_SERVICE_NAME)
                ?.takeIf { mgrClass.isInstance(it) }
        }.getOrNull()
    }

    /**
     * Safely selects a named picture profile on Google TV 16+ `MediaQualityManager` via reflection.
     * Returns `false` cleanly on API 26–35 or OEMs without the service.
     */
    fun selectMediaQualityProfile(context: Context, profileName: String): Boolean {
        if (profileName.isBlank()) return false
        val service = probeMediaQualityService(context) ?: return false
        return runCatching {
            val setMethod = service.javaClass.methods.firstOrNull { method ->
                method.name == "setPictureProfile" && method.parameterTypes.size == 1 &&
                    method.parameterTypes[0] == String::class.java
            } ?: return@runCatching false
            setMethod.invoke(service, profileName)
            true
        }.getOrDefault(false)
    }

    /** Probes active HDR capabilities and supported display modes for [display] (or the default display). */
    @Suppress("DEPRECATION")
    fun probe(context: Context, display: Display? = null): TvDisplayQualityCapabilities {
        val resolvedDisplay = display ?: runCatching {
            (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay
        }.getOrNull()

        val hdrFormats = runCatching {
            val raw = resolvedDisplay?.hdrCapabilities?.supportedHdrTypes ?: IntArray(0)
            parseHdrTypes(raw)
        }.getOrDefault(emptySet())

        val modes = runCatching {
            resolvedDisplay?.supportedModes?.map { mode ->
                val seamless = Build.VERSION.SDK_INT >= 31 && Api31DisplayModeOps.hasAlternativeSeamlessRates(mode)
                TvDisplayModeInfo(
                    modeId = mode.modeId,
                    width = mode.physicalWidth,
                    height = mode.physicalHeight,
                    refreshRateHz = mode.refreshRate,
                    supportsSeamless = seamless,
                )
            }.orEmpty()
        }.getOrDefault(emptyList())

        val activeModeId = runCatching { resolvedDisplay?.mode?.modeId ?: -1 }.getOrDefault(-1)
        val hasMq = probeMediaQualityService(context) != null

        return TvDisplayQualityCapabilities(
            sdkInt = Build.VERSION.SDK_INT,
            mediaQualityServiceAvailable = isMediaQualityApiAvailable(Build.VERSION.SDK_INT, hasMq),
            supportedHdrFormats = hdrFormats,
            availableModes = modes,
            activeModeId = activeModeId,
        )
    }
}
