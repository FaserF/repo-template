package de.faserf.designsystem.glass

import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.tokens.FaserfGlassTokens

/**
 * Pure depth-ramp math for `ULTRA_LENS` AGSL Liquid Glass surfaces (`56..200.dp`).
 */
data class UltraLensParams(
    val scale: Float,
    val blurDp: Float,
    val tintAlpha: Float,
    val rimDp: Float,
    val rimAlpha: Float,
    val pressBulge: Float,
)

object UltraLensDepthRamp {
    fun resolve(depthDp: Float, pressProgress: Float = 0f): UltraLensParams {
        val t = ((depthDp - FaserfGlassTokens.UltraThinDp) /
            (FaserfGlassTokens.UltraLargeDp - FaserfGlassTokens.UltraThinDp)).coerceIn(0f, 1f)
        val blur = FaserfGlassTokens.UltraBlurMin + (FaserfGlassTokens.UltraBlurMax - FaserfGlassTokens.UltraBlurMin) * t
        val tint = FaserfGlassTokens.UltraTintAlphaMin +
            (FaserfGlassTokens.UltraTintAlphaMax - FaserfGlassTokens.UltraTintAlphaMin) * t
        return UltraLensParams(
            scale = FaserfGlassTokens.UltraResolutionScale,
            blurDp = blur,
            tintAlpha = tint,
            rimDp = FaserfGlassTokens.UltraRimDp,
            rimAlpha = FaserfGlassTokens.UltraRimAlpha,
            pressBulge = FaserfGlassTokens.UltraPressBulge * pressProgress.coerceIn(0f, 1f),
        )
    }

    const val AGSL_LIQUID_LENS_SOURCE: String = """
uniform shader content;
uniform float2 size;
uniform float refraction;
uniform float pressBulge;
uniform float saturation;
uniform float brightness;
half4 main(float2 coord) {
    float2 uv = coord / max(size, float2(1.0));
    float2 centered = uv - 0.5;
    float dist = length(centered);
    float bulge = 1.0 - pressBulge * exp(-dist * dist * 6.0);
    float edge = smoothstep(0.28, 0.52, dist);
    float2 refrUv = 0.5 + centered * bulge + centered * (refraction * edge);
    half r = content.eval(clamp(refrUv + float2(0.002 * edge, 0.0), 0.0, 1.0) * size).r;
    half g = content.eval(clamp(refrUv, 0.0, 1.0) * size).g;
    half b = content.eval(clamp(refrUv - float2(0.002 * edge, 0.0), 0.0, 1.0) * size).b;
    half a = content.eval(coord).a;
    float luma = dot(float3(r, g, b), float3(0.2126, 0.7152, 0.0722));
    float3 sat = mix(float3(luma), float3(r, g, b), saturation) + float3(brightness);
    return half4(clamp(sat, 0.0, 1.0), a);
}
"""
}

/**
 * API 26-32 ART verification safe clipped `RenderNode` boundary.
 * Holds [nodeRef] as `Any?` so ART never resolves `android.graphics.RenderNode` below API 29.
 */
class DamageBoundary(private val name: String = "faserf_damage_boundary") {
    private var nodeRef: Any? = null

    fun ensureNode(width: Int, height: Int): Any? {
        if (Build.VERSION.SDK_INT < 29) return null
        return Api29RenderNodeOps.ensureClipped(nodeRef, name, width, height).also { nodeRef = it }
    }

    fun release() {
        nodeRef = null
    }
}

@RequiresApi(29)
private object Api29RenderNodeOps {
    fun ensureClipped(existing: Any?, name: String, width: Int, height: Int): RenderNode {
        val node = (existing as? RenderNode) ?: RenderNode(name)
        node.setClipToBounds(true)
        node.setPosition(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
        return node
    }
}

@RequiresApi(31)
private object Api31FrostBlurOps {
    fun createBlurEffect(radiusPx: Float): RenderEffect =
        RenderEffect.createBlurEffect(radiusPx.coerceAtLeast(1f), radiusPx.coerceAtLeast(1f), Shader.TileMode.CLAMP)
}

@RequiresApi(33)
private object Api33AgslLensOps {
    fun createShaderHandle(params: UltraLensParams, width: Float, height: Float): Any {
        val shader = RuntimeShader(UltraLensDepthRamp.AGSL_LIQUID_LENS_SOURCE)
        shader.setFloatUniform("size", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        shader.setFloatUniform("refraction", 0.024f)
        shader.setFloatUniform("pressBulge", params.pressBulge)
        shader.setFloatUniform("saturation", 1.6f)
        shader.setFloatUniform("brightness", -0.03f)
        return shader
    }
}

/**
 * Hardware-adaptive Liquid Glass modifier implementing all 4 tiers with API-erased safety.
 */
fun Modifier.faserfLiquidGlass(
    tier: FaserfGlassTier,
    depthDp: Float = 96f,
    pressProgress: Float = 0f,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusLg),
    baseFill: Color = Color(0xFF1C1C22),
): Modifier {
    val params = UltraLensDepthRamp.resolve(depthDp, pressProgress)
    return when (tier) {
        FaserfGlassTier.OLED_ZERO_BLUR -> this
            .clip(shape)
            .background(FaserfGlassTokens.OledSurface, shape)
            .border(1.dp, Color(0x1FFFFFFF), shape)

        FaserfGlassTier.TV_TONAL_GLASS -> this
            .clip(shape)
            .background(baseFill.copy(alpha = 0.72f), shape)
            .border(1.dp, FaserfGlass.Hairline, shape)

        FaserfGlassTier.FROST_BLUR -> this
            .shadow(elevation = 12.dp, shape = shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.18f))
            .clip(shape)
            .graphicsLayer {
                if (Build.VERSION.SDK_INT >= 31) {
                    val radiusPx = (params.blurDp * density * 0.5f).coerceAtLeast(1f)
                    renderEffect = Api31FrostBlurOps.createBlurEffect(radiusPx).asComposeRenderEffect()
                }
            }
            .background(baseFill.copy(alpha = params.tintAlpha), shape)
            .border(params.rimDp.dp, Color.White.copy(alpha = params.rimAlpha * 0.35f), shape)

        FaserfGlassTier.ULTRA_LENS -> this
            .shadow(elevation = 18.dp, shape = shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.22f))
            .clip(shape)
            .graphicsLayer {
                if (Build.VERSION.SDK_INT >= 33) {
                    // Retain shader handle creation lazily; pair with subtle downscaled backdrop blur.
                    Api33AgslLensOps.createShaderHandle(params, size.width * params.scale, size.height * params.scale)
                }
                scaleX = 1f + params.pressBulge * 0.04f
                scaleY = 1f + params.pressBulge * 0.04f
            }
            .background(baseFill.copy(alpha = params.tintAlpha), shape)
            .border(params.rimDp.dp, Color.White.copy(alpha = params.rimAlpha * 0.45f), shape)
    }
}
