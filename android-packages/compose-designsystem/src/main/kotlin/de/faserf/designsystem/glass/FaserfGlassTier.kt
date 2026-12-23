package de.faserf.designsystem.glass

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.PowerManager
import de.faserf.designsystem.tokens.FaserfGlassTokens

/**
 * 4-tier adaptive glass engine per Wave 6A spec 01.
 * Stage A implements `TV_TONAL_GLASS`, `FROST_BLUR`, and `OLED_ZERO_BLUR`;
 * `ULTRA_LENS` AGSL runtime shader pipeline arrives in Stage B.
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
        fun detect(context: Context, oledMode: Boolean = false, reduceMotion: Boolean = false): FaserfGlassTier {
            if (oledMode || reduceMotion) return OLED_ZERO_BLUR
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm?.isPowerSaveMode == true) return OLED_ZERO_BLUR
            val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            if (uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
                return TV_TONAL_GLASS
            }
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) FROST_BLUR else TV_TONAL_GLASS
        }

        fun shouldDowngrade(p95FrameMs: Float): Boolean = p95FrameMs > FaserfGlassTokens.FrameGovernorThresholdMs
    }
}
