// SPDX-License-Identifier: MIT
package de.faserf.designsystem.tokens

import androidx.compose.ui.graphics.Color
import de.faserf.tokens.FaserfDarkColors as JvmDarkColors
import de.faserf.tokens.FaserfEcoAccents as JvmEcoAccents
import de.faserf.tokens.FaserfEcoArgb
import de.faserf.tokens.FaserfGlassTokens as JvmGlassTokens
import de.faserf.tokens.FaserfLightColors as JvmLightColors
import de.faserf.tokens.FaserfOledColors as JvmOledColors
import de.faserf.tokens.FaserfTvTokens as JvmTvTokens

/** Compose [Color] wrapper around pure-JVM [de.faserf.tokens.FaserfEcoArgb]. */
data class FaserfEcoAccent(
    val accent: Color,
    val onAccent: Color,
    val accentTextLight: Color,
    val accentTextDark: Color,
    val focusRingLight: Color = accentTextLight,
    val focusRingDark: Color = accentTextDark,
)

fun FaserfEcoArgb.toComposeAccent(): FaserfEcoAccent = FaserfEcoAccent(
    accent = Color(accent),
    onAccent = Color(onAccent),
    accentTextLight = Color(accentTextLight),
    accentTextDark = Color(accentTextDark),
    focusRingLight = Color(focusRingLight),
    focusRingDark = Color(focusRingDark),
)

object FaserfEcoAccents {
    val App = JvmEcoAccents.App.toComposeAccent()
    val Ha = JvmEcoAccents.Ha.toComposeAccent()
    val Jellyfin = JvmEcoAccents.Jellyfin.toComposeAccent()
    val Infra = JvmEcoAccents.Infra.toComposeAccent()
    val Nexscore = JvmEcoAccents.Nexscore.toComposeAccent()
    val Switchcraft = JvmEcoAccents.Switchcraft.toComposeAccent()
}

object FaserfLightColors {
    val Bg = Color(JvmLightColors.Bg)
    val Surface = Color(JvmLightColors.Surface)
    val Surface2 = Color(JvmLightColors.Surface2)
    val Surface3 = Color(JvmLightColors.Surface3)
    val Surface4 = Color(JvmLightColors.Surface4)
    val Overlay = Color(JvmLightColors.Overlay)
    val Text = Color(JvmLightColors.Text)
    val TextMuted = Color(JvmLightColors.TextMuted)
    val TextSubtle = Color(JvmLightColors.TextSubtle)
    val Border = Color(JvmLightColors.Border)
    val BorderStrong = Color(JvmLightColors.BorderStrong)
    val Ok = Color(JvmLightColors.Ok)
    val OkSoft = Color(JvmLightColors.OkSoft)
    val OnOk = Color(JvmLightColors.OnOk)
    val Warn = Color(JvmLightColors.Warn)
    val WarnSoft = Color(JvmLightColors.WarnSoft)
    val OnWarn = Color(JvmLightColors.OnWarn)
    val Err = Color(JvmLightColors.Err)
    val ErrSoft = Color(JvmLightColors.ErrSoft)
    val OnErr = Color(JvmLightColors.OnErr)
    val Info = Color(JvmLightColors.Info)
    val InfoSoft = Color(JvmLightColors.InfoSoft)
    val OnInfo = Color(JvmLightColors.OnInfo)
}

object FaserfDarkColors {
    val Bg = Color(JvmDarkColors.Bg)
    val Surface = Color(JvmDarkColors.Surface)
    val Surface2 = Color(JvmDarkColors.Surface2)
    val Surface3 = Color(JvmDarkColors.Surface3)
    val Surface4 = Color(JvmDarkColors.Surface4)
    val Overlay = Color(JvmDarkColors.Overlay)
    val Text = Color(JvmDarkColors.Text)
    val TextMuted = Color(JvmDarkColors.TextMuted)
    val TextSubtle = Color(JvmDarkColors.TextSubtle)
    val Border = Color(JvmDarkColors.Border)
    val BorderStrong = Color(JvmDarkColors.BorderStrong)
    val Ok = Color(JvmDarkColors.Ok)
    val OkSoft = Color(JvmDarkColors.OkSoft)
    val OnOk = Color(JvmDarkColors.OnOk)
    val Warn = Color(JvmDarkColors.Warn)
    val WarnSoft = Color(JvmDarkColors.WarnSoft)
    val OnWarn = Color(JvmDarkColors.OnWarn)
    val Err = Color(JvmDarkColors.Err)
    val ErrSoft = Color(JvmDarkColors.ErrSoft)
    val OnErr = Color(JvmDarkColors.OnErr)
    val Info = Color(JvmDarkColors.Info)
    val InfoSoft = Color(JvmDarkColors.InfoSoft)
    val OnInfo = Color(JvmDarkColors.OnInfo)
}

object FaserfOledColors {
    val Bg = Color(JvmOledColors.Bg)
    val Surface = Color(JvmOledColors.Surface)
    val Surface2 = Color(JvmOledColors.Surface2)
    val Surface3 = Color(JvmOledColors.Surface3)
    val Surface4 = Color(JvmOledColors.Surface4)
    val Overlay = Color(JvmOledColors.Overlay)
    val Text = Color(JvmOledColors.Text)
    val TextMuted = Color(JvmOledColors.TextMuted)
    val TextSubtle = Color(JvmOledColors.TextSubtle)
    val Border = Color(JvmOledColors.Border)
    val BorderStrong = Color(JvmOledColors.BorderStrong)
    val Ok = Color(JvmOledColors.Ok)
    val OkSoft = Color(JvmOledColors.OkSoft)
    val OnOk = Color(JvmOledColors.OnOk)
    val Warn = Color(JvmOledColors.Warn)
    val WarnSoft = Color(JvmOledColors.WarnSoft)
    val OnWarn = Color(JvmOledColors.OnWarn)
    val Err = Color(JvmOledColors.Err)
    val ErrSoft = Color(JvmOledColors.ErrSoft)
    val OnErr = Color(JvmOledColors.OnErr)
    val Info = Color(JvmOledColors.Info)
    val InfoSoft = Color(JvmOledColors.InfoSoft)
    val OnInfo = Color(JvmOledColors.OnInfo)
}

typealias FaserfSpringSpec = de.faserf.tokens.FaserfSpringSpec
typealias FaserfMotionTokens = de.faserf.tokens.FaserfMotionTokens
typealias FaserfSprings = de.faserf.tokens.FaserfSprings

object FaserfGlassTokens {
    const val UltraResolutionScale: Float = JvmGlassTokens.UltraResolutionScale
    const val UltraThinDp: Float = JvmGlassTokens.UltraThinDp
    const val UltraLargeDp: Float = JvmGlassTokens.UltraLargeDp
    const val UltraBlurMin: Float = JvmGlassTokens.UltraBlurMin
    const val UltraBlurMax: Float = JvmGlassTokens.UltraBlurMax
    const val UltraTintAlphaMin: Float = JvmGlassTokens.UltraTintAlphaMin
    const val UltraTintAlphaMax: Float = JvmGlassTokens.UltraTintAlphaMax
    const val UltraRimDp: Float = JvmGlassTokens.UltraRimDp
    const val UltraRimAlpha: Float = JvmGlassTokens.UltraRimAlpha
    const val UltraPressBulge: Float = JvmGlassTokens.UltraPressBulge
    const val TvWashPx: Int = JvmGlassTokens.TvWashPx
    const val TvWashAlpha: Float = JvmGlassTokens.TvWashAlpha
    const val TvScrimAlpha: Float = JvmGlassTokens.TvScrimAlpha
    val OledSurface: Color = Color(JvmGlassTokens.OledSurfaceArgb)
    const val FrameGovernorThresholdMs: Float = JvmGlassTokens.FrameGovernorThresholdMs
    const val ArtworkMinContrast: Double = JvmGlassTokens.ArtworkMinContrast
    const val LyricsAnchorRatio: Float = JvmGlassTokens.LyricsAnchorRatio
    const val LyricsWipeFeatherDp: Float = JvmGlassTokens.LyricsWipeFeatherDp
    const val LyricsResumeSec: Int = JvmGlassTokens.LyricsResumeSec
    const val LyricsInstrumentalGapMs: Long = JvmGlassTokens.LyricsInstrumentalGapMs
}

object FaserfTvTokens {
    const val ShelfStartDp: Float = JvmTvTokens.ShelfStartDp
    const val DetailStartDp: Float = JvmTvTokens.DetailStartDp
    const val TopBarHeightDp: Float = JvmTvTokens.TopBarHeightDp
    const val FocusBorderDp: Float = JvmTvTokens.FocusBorderDp
    const val FocusScale: Float = JvmTvTokens.FocusScale
    const val FocusRingWidthDp: Float = JvmTvTokens.FocusRingWidthDp
    const val FocusGlowAlpha: Float = JvmTvTokens.FocusGlowAlpha
    val FocusFill: Color = Color(JvmTvTokens.FocusFillArgb)
    val FocusInverseText: Color = Color(JvmTvTokens.FocusInverseTextArgb)
    const val IdleChromeHideMs: Long = JvmTvTokens.IdleChromeHideMs
}
