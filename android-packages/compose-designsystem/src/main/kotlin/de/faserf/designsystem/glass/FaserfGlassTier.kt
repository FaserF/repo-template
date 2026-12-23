package de.faserf.designsystem.glass

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import de.faserf.designsystem.tokens.FaserfGlassTokens

/**
 * 4-tier hardware-adaptive glass engine per Wave 6A spec 01.
 * - `ULTRA_LENS`: API 33+ flagship phones (`StrongGlassChips` or `MEDIA_PERFORMANCE_CLASS >= S`)
 * - `FROST_BLUR`: API 31-32 phones (downscaled `RenderEffect` blur)
 * - `TV_TONAL_GLASS`: 10-ft Android TV 11+ or API 26-30 (zero live `RenderNode` blur)
 * - `OLED_ZERO_BLUR`: `#000000` / Battery Saver / Reduce Motion / FrameTimeGovernor floor
 */
enum class FaserfGlassTier {
    ULTRA_LENS,
    FROST_BLUR,
    TV_TONAL_GLASS,
    OLED_ZERO_BLUR;

    fun stepDown(): FaserfGlassTier = when (this) {
        ULTRA_LENS -> FROST_BLUR
        FROST_BLUR -> TV_TONAL_GLASS
        TV_TONAL_GLASS -> OLED_ZERO_BLUR
        OLED_ZERO_BLUR -> OLED_ZERO_BLUR
    }

    companion object {
        private val STRONG_GLASS_CHIPS = listOf(
            "sm8350", "sm8450", "sm8475", "sm8550", "sm8650", "sm8750",
            "mt6983", "mt6985", "mt6989", "mt6991", "tensor g3", "tensor g4", "tensor g5",
        )

        fun isStrongGlassChip(socModel: String): Boolean {
            val normalized = socModel.trim().lowercase()
            return normalized.isNotEmpty() && STRONG_GLASS_CHIPS.any { normalized.contains(it) }
        }

        fun selectTier(
            sdkInt: Int,
            isTv: Boolean,
            socModel: String = "",
            mediaPerformanceClass: Int = 0,
            oledMode: Boolean = false,
            reduceMotion: Boolean = false,
            powerSave: Boolean = false,
        ): FaserfGlassTier {
            if (oledMode || reduceMotion || powerSave) return OLED_ZERO_BLUR
            if (isTv) return TV_TONAL_GLASS
            if (sdkInt >= 33 && (isStrongGlassChip(socModel) || mediaPerformanceClass >= 31)) {
                return ULTRA_LENS
            }
            return if (sdkInt >= 31) FROST_BLUR else TV_TONAL_GLASS
        }

        @RequiresApi(31)
        private fun readApi31SocInfo(): Pair<String, Int> =
            Build.SOC_MODEL.orEmpty() to Build.VERSION.MEDIA_PERFORMANCE_CLASS

        fun detect(context: Context, oledMode: Boolean = false, reduceMotion: Boolean = false): FaserfGlassTier {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            val isTv = uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
            val (soc, perfClass) = if (Build.VERSION.SDK_INT >= 31) readApi31SocInfo() else "" to 0
            return selectTier(
                sdkInt = Build.VERSION.SDK_INT,
                isTv = isTv,
                socModel = soc,
                mediaPerformanceClass = perfClass,
                oledMode = oledMode,
                reduceMotion = reduceMotion,
                powerSave = pm?.isPowerSaveMode == true,
            )
        }

        fun shouldDowngrade(p95FrameMs: Float): Boolean = p95FrameMs > FaserfGlassTokens.FrameGovernorThresholdMs
    }
}
