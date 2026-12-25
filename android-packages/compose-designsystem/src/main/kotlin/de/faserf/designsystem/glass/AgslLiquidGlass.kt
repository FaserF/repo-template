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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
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

    fun toComposeEffect(effect: Any): androidx.compose.ui.graphics.RenderEffect =
        (effect as RenderEffect).asComposeRenderEffect()
}

@RequiresApi(33)
private object Api33AgslLensOps {
    class MemoizedLensHandle {
        val shader = RuntimeShader(UltraLensDepthRamp.AGSL_LIQUID_LENS_SOURCE)
        var lastWidth: Float = -1f
        var lastHeight: Float = -1f
        var lastBulge: Float = -1f
        var cachedEffect: androidx.compose.ui.graphics.RenderEffect? = null

        fun updateAndGetEffect(
            params: UltraLensParams,
            width: Float,
            height: Float,
        ): androidx.compose.ui.graphics.RenderEffect {
            val safeW = width.coerceAtLeast(1f)
            val safeH = height.coerceAtLeast(1f)
            val current = cachedEffect
            if (current != null && safeW == lastWidth && safeH == lastHeight && params.pressBulge == lastBulge) {
                return current
            }
            shader.setFloatUniform("size", safeW, safeH)
            shader.setFloatUniform("refraction", 0.024f)
            shader.setFloatUniform("pressBulge", params.pressBulge)
            shader.setFloatUniform("saturation", 1.6f)
            shader.setFloatUniform("brightness", -0.03f)
            val effect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
            lastWidth = safeW
            lastHeight = safeH
            lastBulge = params.pressBulge
            cachedEffect = effect
            return effect
        }
    }

    fun createHandle(): Any = MemoizedLensHandle()

    fun resolveEffect(
        handle: Any?,
        params: UltraLensParams,
        width: Float,
        height: Float,
    ): androidx.compose.ui.graphics.RenderEffect? =
        (handle as? MemoizedLensHandle)?.updateAndGetEffect(params, width, height)
}

/**
 * Applies a memoized backdrop-only blur `RenderEffect` (API 31+).
 * Apply STRICTLY to empty background/wallpaper layers, never to foreground text or icon containers.
 */
fun Modifier.faserfBackdropBlur(
    radiusDp: Dp = 12.dp,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusLg),
): Modifier = composed {
    val density = LocalDensity.current
    val radiusPx = with(density) { (radiusDp.toPx()).coerceAtLeast(1f) }
    val memoEffect: Any? = remember(radiusPx) {
        if (Build.VERSION.SDK_INT >= 31) Api31FrostBlurOps.createBlurEffect(radiusPx) else null
    }
    this
        .clip(shape)
        .graphicsLayer {
            if (Build.VERSION.SDK_INT >= 31 && memoEffect != null) {
                renderEffect = Api31FrostBlurOps.toComposeEffect(memoEffect)
            }
        }
}

/**
 * Applies a memoized AGSL refractive lens `RenderEffect` (API 33+).
 * Apply STRICTLY to empty background/wallpaper layers, never to foreground text or image cards.
 */
fun Modifier.faserfBackdropLens(
    depthDp: Float = 96f,
    pressProgress: Float = 0f,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusLg),
): Modifier = composed {
    val params = remember(depthDp, pressProgress) { UltraLensDepthRamp.resolve(depthDp, pressProgress) }
    val lensHandle = remember {
        if (Build.VERSION.SDK_INT >= 33) Api33AgslLensOps.createHandle() else null
    }
    this
        .clip(shape)
        .graphicsLayer {
            if (Build.VERSION.SDK_INT >= 33 && lensHandle != null && size.width > 1f && size.height > 1f) {
                renderEffect = Api33AgslLensOps.resolveEffect(
                    handle = lensHandle,
                    params = params,
                    width = size.width * params.scale,
                    height = size.height * params.scale,
                )
            }
        }
}

/**
 * Hardware-adaptive Liquid Glass modifier implementing all 4 tiers with API-erased safety.
 * Never applies refractive shaders or blurs to foreground content containers.
 */
fun Modifier.faserfLiquidGlass(
    tier: FaserfGlassTier,
    depthDp: Float = 96f,
    pressProgress: Float = 0f,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusLg),
    baseFill: Color = Color(0xFF1C1C22),
): Modifier = composed {
    val params = remember(depthDp, pressProgress) { UltraLensDepthRamp.resolve(depthDp, pressProgress) }
    when (tier) {
        FaserfGlassTier.OLED_ZERO_BLUR -> this
            .clip(shape)
            .background(FaserfGlassTokens.OledSurface, shape)
            .border(1.dp, Color(0x1FFFFFFF), shape)

        FaserfGlassTier.TV_TONAL_GLASS -> this
            .clip(shape)
            .background(baseFill.copy(alpha = 0.72f), shape)
            .border(1.dp, FaserfGlass.Hairline, shape)

        FaserfGlassTier.FROST_BLUR -> this
            // Crisp translucent tonal fill + specular highlight border; never blurs foreground content.
            .shadow(elevation = 12.dp, shape = shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.18f))
            .clip(shape)
            .background(baseFill.copy(alpha = params.tintAlpha.coerceAtLeast(0.54f)), shape)
            .border(params.rimDp.dp, Color.White.copy(alpha = params.rimAlpha * 0.42f), shape)

        FaserfGlassTier.ULTRA_LENS -> this
            // Crisp elevated gradient glass for foreground cards (never warps photos or text).
            .shadow(elevation = 18.dp, shape = shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.22f))
            .clip(shape)
            .graphicsLayer {
                val s = 1f + params.pressBulge * 0.02f
                scaleX = s
                scaleY = s
            }
            .background(
                Brush.verticalGradient(
                    listOf(
                        baseFill.copy(alpha = (params.tintAlpha + 0.14f).coerceAtMost(0.92f)),
                        baseFill.copy(alpha = params.tintAlpha.coerceAtLeast(0.58f)),
                    ),
                ),
                shape,
            )
            .border(params.rimDp.dp, Color.White.copy(alpha = (params.rimAlpha * 0.52f).coerceIn(0.10f, 0.45f)), shape)
    }
}
