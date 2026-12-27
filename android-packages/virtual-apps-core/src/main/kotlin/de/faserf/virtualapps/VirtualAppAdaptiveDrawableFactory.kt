// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Palette & vector specification for one virtual app adaptive icon.
 * Uses the unified Obsidian-Glass & Precision Duotone design language:
 * deep graphite canvas + restrained category rim glow + precision geometric vector
 * centered inside the Android 66dp keyline safe zone.
 */
data class VirtualAppIconSpec(
    val id: String,
    val fgResId: Int,
    val startColor: Int,
    val midColor: Int,
    val endColor: Int,
    val glowColor: Int,
    val accentGlowColor: Int = 0x1E000000,
)

/**
 * Single centralized factory producing cohesive Obsidian-Glass Adaptive Icons
 * (dark graphite 3-stop canvas + dual radial category rim glow + precision duotone vector
 * + API 33+ Material You monochrome layer) for all 23 virtual apps and the System Launcher bridge.
 */
object VirtualAppAdaptiveDrawableFactory {
    private const val OBSIDIAN_START = 0xFF151924.toInt()
    private const val OBSIDIAN_MID = 0xFF10131C.toInt()
    private const val OBSIDIAN_END = 0xFF0A0C12.toInt()

    private fun obsidian(id: String, fgResId: Int, primaryGlow: Int, secondaryGlow: Int): VirtualAppIconSpec =
        VirtualAppIconSpec(
            id = id,
            fgResId = fgResId,
            startColor = OBSIDIAN_START,
            midColor = OBSIDIAN_MID,
            endColor = OBSIDIAN_END,
            glowColor = primaryGlow,
            accentGlowColor = secondaryGlow,
        )

    private val specsById: Map<String, VirtualAppIconSpec> = listOf(
        obsidian("settings", R.drawable.ic_vapp_fg_settings, 0x3D94A3B8, 0x1F475569),
        obsidian("tv_remote", R.drawable.ic_vapp_fg_tv_remote, 0x4538BDF8, 0x220284C7),
        obsidian("media", R.drawable.ic_vapp_fg_media, 0x48818CF8, 0x246366F1),
        obsidian("music", R.drawable.ic_vapp_fg_music, 0x4534D399, 0x2210B981),
        obsidian("shorts", R.drawable.ic_vapp_fg_shorts, 0x48F43F5E, 0x24E11D48),
        obsidian("hermes", R.drawable.ic_vapp_fg_hermes, 0x4860A5FA, 0x242563EB),
        obsidian("agents", R.drawable.ic_vapp_fg_agents, 0x52A78BFA, 0x287C3AED),
        obsidian("integrations", R.drawable.ic_vapp_fg_integrations, 0x442DD4BF, 0x200D9488),
        obsidian("updates", R.drawable.ic_vapp_fg_updates, 0x454ADE80, 0x2016A34A),
        obsidian("store", R.drawable.ic_vapp_fg_store, 0x4538BDF8, 0x222563EB),
        obsidian("messaging_hub", R.drawable.ic_vapp_fg_messaging_hub, 0x467DD3FC, 0x220284C7),
        obsidian("google_home", R.drawable.ic_vapp_fg_google_home, 0x4560A5FA, 0x2434D399),
        obsidian("virtual_android", R.drawable.ic_vapp_fg_virtual_android, 0x463B82F6, 0x2234D399),
        obsidian("chats", R.drawable.ic_vapp_fg_chats, 0x4560A5FA, 0x226366F1),
        obsidian("monitor", R.drawable.ic_vapp_fg_monitor, 0x442DD4BF, 0x200E7490),
        obsidian("automations", R.drawable.ic_vapp_fg_automations, 0x48FBBF24, 0x22D97706),
        obsidian("news", R.drawable.ic_vapp_fg_news, 0x45FB7185, 0x22E11D48),
        obsidian("coding_fleet", R.drawable.ic_vapp_fg_coding_fleet, 0x4438BDF8, 0x20475569),
        obsidian("team_agora", R.drawable.ic_vapp_fg_team_agora, 0x46C084FC, 0x229333EA),
        obsidian("knowledge_memory", R.drawable.ic_vapp_fg_knowledge_memory, 0x45818CF8, 0x223B82F6),
        obsidian("finance", R.drawable.ic_vapp_fg_finance, 0x4534D399, 0x20059669),
        obsidian("nexscore", R.drawable.ic_vapp_fg_nexscore, 0x4634D399, 0x2203A14A),
        obsidian("shop_studio", R.drawable.ic_vapp_fg_shop_studio, 0x46F472B6, 0x229333EA),
        obsidian("omnidesk", R.drawable.ic_vapp_fg_omnidesk, 0x4638BDF8, 0x226366F1),
        obsidian("pwa_host", R.drawable.ic_vapp_fg_pwa_host, 0x4567E8F9, 0x200891B2),
        obsidian("system_launcher", R.drawable.ic_vapp_fg_system_launcher, 0x3ACBD5E1, 0x1E64748B),
    ).associateBy { it.id }

    fun allSpecIds(): Set<String> = specsById.keys

    fun specForId(rawId: String): VirtualAppIconSpec {
        val clean = rawId.trim().lowercase()
        specsById[clean]?.let { return it }
        if (clean == "system" || clean == "system_launcher") return specsById.getValue("system_launcher")
        val resolved = VirtualAppRegistry.findById(clean)?.id
        return specsById[resolved] ?: specsById.getValue("hermes")
    }

    fun specForPackage(packageName: String): VirtualAppIconSpec {
        val pkg = packageName.trim().lowercase()
        val id = when {
            pkg.contains("system_launcher") -> "system_launcher"
            pkg.contains("settings") -> "settings"
            pkg.contains("tvremote") || pkg.endsWith(".remote") -> "tv_remote"
            pkg.contains("cinema") || pkg.contains("video") || pkg.contains("streaminghub") || pkg.contains("mediahub") || pkg.endsWith(".media") -> "media"
            pkg.endsWith(".music") -> "music"
            pkg.endsWith(".shorts") -> "shorts"
            pkg.contains(".agy") || pkg.endsWith(".agents") -> "agents"
            pkg.endsWith(".chats") -> "chats"
            pkg.endsWith(".monitor") -> "monitor"
            pkg.endsWith(".automations") -> "automations"
            pkg.endsWith(".news") -> "news"
            pkg.endsWith(".coding") -> "coding_fleet"
            pkg.endsWith(".agora") -> "team_agora"
            pkg.endsWith(".memory") -> "knowledge_memory"
            pkg.endsWith(".finance") -> "finance"
            pkg.endsWith(".nexscore") || pkg.endsWith(".gameseerr") -> "nexscore"
            pkg.endsWith(".shop") -> "shop_studio"
            pkg.endsWith(".omnidesk") -> "omnidesk"
            pkg.endsWith(".pwa") -> "pwa_host"
            pkg.endsWith(".integrations") -> "integrations"
            pkg.endsWith(".updates") -> "updates"
            pkg.contains("playstore") || pkg.endsWith(".store") -> "store"
            pkg.contains("messaging") -> "messaging_hub"
            pkg.contains("googlehome") -> "google_home"
            pkg.contains("virtual.android") -> "virtual_android"
            else -> "hermes"
        }
        return specForId(id)
    }

    fun createForId(context: Context, appId: String): Drawable? =
        createFromSpec(context, specForId(appId))

    fun createForPackage(context: Context, packageName: String): Drawable? =
        createFromSpec(context, specForPackage(packageName))

    fun createFromSpec(context: Context, spec: VirtualAppIconSpec): Drawable? {
        val fg = ContextCompat.getDrawable(context, spec.fgResId)?.mutate() ?: return null
        val canvas = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(spec.startColor, spec.midColor, spec.endColor),
        )
        val topLeftGlow = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.28f, 0.22f)
            gradientRadius = 115f
            colors = intArrayOf(spec.glowColor, Color.TRANSPARENT)
        }
        val bottomRightGlow = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.76f, 0.78f)
            gradientRadius = 105f
            colors = intArrayOf(spec.accentGlowColor, Color.TRANSPARENT)
        }
        val bg = LayerDrawable(arrayOf(canvas, topLeftGlow, bottomRightGlow))
        return if (Build.VERSION.SDK_INT >= 33) {
            val mono = ContextCompat.getDrawable(context, spec.fgResId)?.mutate()
            AdaptiveIconDrawable(bg, fg, mono)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AdaptiveIconDrawable(bg, fg)
        } else {
            LayerDrawable(arrayOf(bg, fg))
        }
    }
}
