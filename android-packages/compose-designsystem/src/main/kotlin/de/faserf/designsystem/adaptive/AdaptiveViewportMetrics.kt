package de.faserf.designsystem.adaptive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Unified viewport classification separating real Leanback/TV hardware from
 * smartphones using aggressive custom DPI (`smallestScreenWidthDp >= 600`) or foldables.
 */
enum class ViewportFormFactor {
    TV_10FT,
    PHONE_PORTRAIT,
    PHONE_LANDSCAPE,
    HIGH_DPI_PHONE_OR_FOLDABLE,
}

/** Android 17 / 18 mandatory WindowSizeClass width breakpoints. */
enum class FaserfWindowSizeClass {
    COMPACT,
    MEDIUM,
    EXPANDED,
    LARGE,
}

/** Foldable hinge posture for adaptive 2-pane split layouts. */
enum class FoldableHingePosture {
    FLAT,
    TABLETOP_HALF_OPENED,
    BOOK_HALF_OPENED,
}

/** Pure-JVM hinge occlusion bounds in dp. */
@Immutable
data class HingeOcclusionRect(
    val leftDp: Float,
    val topDp: Float,
    val widthDp: Float,
    val heightDp: Float,
) {
    val rightDp: Float get() = leftDp + widthDp
    val bottomDp: Float get() = topDp + heightDp
    val isSeparating: Boolean get() = widthDp > 0f && heightDp > 0f
}

@Immutable
data class CellLayoutMetrics(
    val columns: Int,
    val rows: Int,
    val dockSlots: Int,
    val cellWidthDp: Float,
    val cellHeightDp: Float,
    val tileWidthDp: Float,
    val iconSizeDp: Float,
    val badgeSizeDp: Float,
    val labelSp: Float,
    val showLabelFits: Boolean,
    val horizontalEdgePaddingDp: Float,
    val targetIconBitmapPx: Int,
)

@Immutable
data class AdaptiveViewportMetrics(
    val formFactor: ViewportFormFactor,
    val widthDp: Int,
    val heightDp: Int,
    val smallestWidthDp: Int,
    val densityDpi: Int,
    val fontScale: Float,
    val isTv: Boolean,
    val isLandscape: Boolean,
    val useSideDockRail: Boolean,
    val recommendedColumns: Int,
    val recommendedRows: Int,
    val recommendedDockSlots: Int,
    val bentoColumns: Int,
    val folderColumns: Int,
    val windowSizeClass: FaserfWindowSizeClass = AdaptiveViewportCalculator.classifyWindowSizeClass(widthDp),
    val foldPosture: FoldableHingePosture = FoldableHingePosture.FLAT,
    val hingeRectDp: HingeOcclusionRect? = null,
    val isFloatingBubbleViewport: Boolean = AdaptiveViewportCalculator.isFloatingBubbleViewport(widthDp, heightDp),
) {
    val supportsTwoPaneDetail: Boolean
        get() = !isFloatingBubbleViewport && windowSizeClass != FaserfWindowSizeClass.COMPACT

    fun computeCellMetrics(
        availableWidthDp: Float,
        availableHeightDp: Float,
        overrideColumns: Int? = null,
        overrideRows: Int? = null,
        overrideDockSlots: Int? = null,
        iconScale: Float = 1.0f,
        compactMargins: Boolean = false,
        wantsLabels: Boolean = true,
    ): CellLayoutMetrics = AdaptiveViewportCalculator.computeCellMetrics(
        metrics = this,
        availableWidthDp = availableWidthDp,
        availableHeightDp = availableHeightDp,
        overrideColumns = overrideColumns,
        overrideRows = overrideRows,
        overrideDockSlots = overrideDockSlots,
        iconScale = iconScale,
        compactMargins = compactMargins,
        wantsLabels = wantsLabels,
    )
}

/**
 * Pure JVM calculator for Custom-DPI smartphone, foldable, bubble, and TV layout sizing.
 */
object AdaptiveViewportCalculator {
    const val MIN_COLUMNS = 4
    const val MAX_COLUMNS = 8
    const val MIN_ROWS = 4
    const val MAX_ROWS = 10
    const val MIN_DOCK_SLOTS = 4
    const val MAX_DOCK_SLOTS = 7

    const val BUBBLE_MAX_WIDTH_DP = 440
    const val BUBBLE_MAX_HEIGHT_DP = 560

    fun classifyWindowSizeClass(widthDp: Int): FaserfWindowSizeClass = when {
        widthDp >= 1200 -> FaserfWindowSizeClass.LARGE
        widthDp >= 840 -> FaserfWindowSizeClass.EXPANDED
        widthDp >= 600 -> FaserfWindowSizeClass.MEDIUM
        else -> FaserfWindowSizeClass.COMPACT
    }

    fun isFloatingBubbleViewport(widthDp: Int, heightDp: Int): Boolean =
        widthDp < BUBBLE_MAX_WIDTH_DP && heightDp < BUBBLE_MAX_HEIGHT_DP

    fun compute(
        widthDp: Int,
        heightDp: Int,
        densityDpi: Int = 420,
        fontScale: Float = 1.0f,
        isTvHardware: Boolean = false,
        formFactorOverride: String = "auto",
    ): AdaptiveViewportMetrics = computeWithPosture(
        widthDp = widthDp,
        heightDp = heightDp,
        densityDpi = densityDpi,
        fontScale = fontScale,
        isTvHardware = isTvHardware,
        formFactorOverride = formFactorOverride,
        foldPosture = FoldableHingePosture.FLAT,
        hingeRectDp = null,
    )

    fun computeWithPosture(
        widthDp: Int,
        heightDp: Int,
        densityDpi: Int = 420,
        fontScale: Float = 1.0f,
        isTvHardware: Boolean = false,
        formFactorOverride: String = "auto",
        foldPosture: FoldableHingePosture,
        hingeRectDp: HingeOcclusionRect? = null,
    ): AdaptiveViewportMetrics {
        val safeW = widthDp.coerceAtLeast(240)
        val safeH = heightDp.coerceAtLeast(240)
        val sw = min(safeW, safeH)
        val isLandscape = safeW > safeH
        val overrideNorm = formFactorOverride.trim().lowercase()
        val isTv = when (overrideNorm) {
            "tv" -> true
            "phone", "mobile", "tablet", "foldable" -> false
            else -> isTvHardware
        }
        val formFactor = when {
            isTv -> ViewportFormFactor.TV_10FT
            sw >= 520 -> ViewportFormFactor.HIGH_DPI_PHONE_OR_FOLDABLE
            isLandscape -> ViewportFormFactor.PHONE_LANDSCAPE
            else -> ViewportFormFactor.PHONE_PORTRAIT
        }
        val (recCols, recRows, recDock, bentoCols, folderCols) = when {
            isTv -> Quint(6, 4, 6, 3, 5)
            sw >= 640 -> Quint(7, if (isLandscape) 6 else 8, 7, 3, 5)
            sw >= 510 -> Quint(6, if (isLandscape) 5 else 7, 6, 2, 4)
            sw >= 410 -> Quint(5, if (isLandscape) 4 else 6, 5, 2, 4)
            else -> Quint(4, if (isLandscape) 4 else 5, 5, 1, 3)
        }
        val useSideRail = !isTv && isLandscape && safeH < 520
        val bubble = !isTv && isFloatingBubbleViewport(safeW, safeH)
        return AdaptiveViewportMetrics(
            formFactor = formFactor,
            widthDp = safeW,
            heightDp = safeH,
            smallestWidthDp = sw,
            densityDpi = densityDpi.coerceIn(120, 800),
            fontScale = fontScale.coerceIn(0.75f, 1.8f),
            isTv = isTv,
            isLandscape = isLandscape,
            useSideDockRail = useSideRail,
            recommendedColumns = recCols,
            recommendedRows = recRows,
            recommendedDockSlots = recDock,
            bentoColumns = if (!isTv && isLandscape && bentoCols < 2) 2 else bentoCols,
            folderColumns = folderCols,
            windowSizeClass = classifyWindowSizeClass(safeW),
            foldPosture = foldPosture,
            hingeRectDp = hingeRectDp,
            isFloatingBubbleViewport = bubble,
        )
    }

    fun computeCellMetrics(
        metrics: AdaptiveViewportMetrics,
        availableWidthDp: Float,
        availableHeightDp: Float,
        overrideColumns: Int? = null,
        overrideRows: Int? = null,
        overrideDockSlots: Int? = null,
        iconScale: Float = 1.0f,
        compactMargins: Boolean = false,
        wantsLabels: Boolean = true,
    ): CellLayoutMetrics {
        val cols = (overrideColumns ?: metrics.recommendedColumns).coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        val rows = (overrideRows ?: metrics.recommendedRows).coerceIn(MIN_ROWS, MAX_ROWS)
        val dock = (overrideDockSlots ?: metrics.recommendedDockSlots).coerceIn(MIN_DOCK_SLOTS, MAX_DOCK_SLOTS)
        val edgePad = when {
            compactMargins -> 4f
            metrics.smallestWidthDp >= 520 -> 10f
            else -> 12f
        }
        val innerW = (availableWidthDp - edgePad * 2f).coerceAtLeast(160f)
        val innerH = availableHeightDp.coerceAtLeast(160f)
        val cellW = innerW / cols
        val cellH = innerH / rows
        val scaledFont = metrics.fontScale.coerceIn(0.8f, 1.6f)

        val labelAllowanceDp = if (wantsLabels && cellH >= 58f) (16f * scaledFont).coerceIn(14f, 24f) else 0f
        val showLabelFits = wantsLabels && cellH >= (52f + labelAllowanceDp * 0.6f)
        val verticalBudgetForIcon = (cellH - (if (showLabelFits) labelAllowanceDp + 3f else 4f)).coerceAtLeast(24f)
        val horizontalBudgetForIcon = (cellW - 4f).coerceAtLeast(24f)

        val baseCap = when {
            cols >= 7 -> 46f
            cols >= 6 -> 50f
            cols >= 5 -> 54f
            else -> 58f
        }
        val baseIcon = min(horizontalBudgetForIcon, verticalBudgetForIcon * 0.80f).coerceIn(28f, baseCap)
        val maxCellFit = min(horizontalBudgetForIcon, verticalBudgetForIcon).coerceAtLeast(32f)
        val iconDp = (baseIcon * iconScale.coerceIn(0.75f, 1.25f)).coerceIn(24f, maxCellFit)
        val tileW = (cellW - 2f).coerceAtLeast(iconDp + 4f)
        val badgeDp = (iconDp * 0.34f).coerceIn(12f, 20f)
        val labelSp = (floor(11.5f * (cellW / 80f).coerceIn(0.84f, 1.08f) * 2f) / 2f).coerceIn(9.5f, 12.5f)
        val targetPx = (iconDp * (metrics.densityDpi / 160f) * 1.1f).roundToInt().coerceIn(112, 288)

        return CellLayoutMetrics(
            columns = cols,
            rows = rows,
            dockSlots = dock,
            cellWidthDp = cellW,
            cellHeightDp = cellH,
            tileWidthDp = tileW,
            iconSizeDp = iconDp,
            badgeSizeDp = badgeDp,
            labelSp = labelSp,
            showLabelFits = showLabelFits,
            horizontalEdgePaddingDp = edgePad,
            targetIconBitmapPx = targetPx,
        )
    }

    private data class Quint(val a: Int, val b: Int, val c: Int, val d: Int, val e: Int)
}

@Composable
fun rememberAdaptiveViewportMetrics(
    isTvHardware: Boolean,
    formFactorOverride: String = "auto",
): AdaptiveViewportMetrics {
    val cfg = LocalConfiguration.current
    val density = LocalDensity.current
    return remember(
        cfg.screenWidthDp,
        cfg.screenHeightDp,
        cfg.densityDpi,
        density.fontScale,
        isTvHardware,
        formFactorOverride,
    ) {
        AdaptiveViewportCalculator.compute(
            widthDp = cfg.screenWidthDp,
            heightDp = cfg.screenHeightDp,
            densityDpi = cfg.densityDpi,
            fontScale = density.fontScale,
            isTvHardware = isTvHardware,
            formFactorOverride = formFactorOverride,
        )
    }
}
