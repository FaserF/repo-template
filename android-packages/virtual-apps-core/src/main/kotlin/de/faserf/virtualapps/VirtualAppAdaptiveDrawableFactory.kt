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
 * Every app owns a unique foreground vector inside the Android 66dp keyline safe zone.
 */
data class VirtualAppIconSpec(
    val id: String,
    val fgResId: Int,
    val startColor: Int,
    val midColor: Int,
    val endColor: Int,
    val glowColor: Int,
)

/**
 * Single centralized factory producing crisp, modern, multi-layered Adaptive Icons
 * (diagonal 3-stop gradient + radial specular glow + duo-tone vector + API 33+ monochrome layer)
 * for all 23 virtual apps and the System Launcher bridge.
 */
object VirtualAppAdaptiveDrawableFactory {
    private val specsById: Map<String, VirtualAppIconSpec> = listOf(
        VirtualAppIconSpec("settings", R.drawable.ic_vapp_fg_settings, 0xFF334155.toInt(), 0xFF475569.toInt(), 0xFF1E293B.toInt(), 0x40CBD5E1),
        VirtualAppIconSpec("tv_remote", R.drawable.ic_vapp_fg_tv_remote, 0xFF0E7490.toInt(), 0xFF0284C7.toInt(), 0xFF164E63.toInt(), 0x4438BDF8),
        VirtualAppIconSpec("media", R.drawable.ic_vapp_fg_media, 0xFF4338CA.toInt(), 0xFF6D28D9.toInt(), 0xFF1E1B4B.toInt(), 0x48A78BFA),
        VirtualAppIconSpec("music", R.drawable.ic_vapp_fg_music, 0xFF059669.toInt(), 0xFF0D9488.toInt(), 0xFF064E3B.toInt(), 0x4834D399),
        VirtualAppIconSpec("hermes", R.drawable.ic_vapp_fg_hermes, 0xFF1D4ED8.toInt(), 0xFF2563EB.toInt(), 0xFF1E3A8A.toInt(), 0x4C60A5FA),
        VirtualAppIconSpec("agents", R.drawable.ic_vapp_fg_agents, 0xFF6D28D9.toInt(), 0xFF7C3AED.toInt(), 0xFF3B0764.toInt(), 0x4CC084FC),
        VirtualAppIconSpec("integrations", R.drawable.ic_vapp_fg_integrations, 0xFF0F766E.toInt(), 0xFF0284C7.toInt(), 0xFF115E59.toInt(), 0x445EEAD4),
        VirtualAppIconSpec("updates", R.drawable.ic_vapp_fg_updates, 0xFF15803D.toInt(), 0xFF16A34A.toInt(), 0xFF14532D.toInt(), 0x484ADE80),
        VirtualAppIconSpec("store", R.drawable.ic_vapp_fg_store, 0xFF0369A1.toInt(), 0xFF2563EB.toInt(), 0xFF172554.toInt(), 0x447DD3FC),
        VirtualAppIconSpec("messaging_hub", R.drawable.ic_vapp_fg_messaging_hub, 0xFF0284C7.toInt(), 0xFF0EA5E9.toInt(), 0xFF0C4A6E.toInt(), 0x44BAE6FD),
        VirtualAppIconSpec("google_home", R.drawable.ic_vapp_fg_google_home, 0xFF2563EB.toInt(), 0xFF0D9488.toInt(), 0xFF1E3A8A.toInt(), 0x486EE7B7),
        VirtualAppIconSpec("chats", R.drawable.ic_vapp_fg_chats, 0xFF0284C7.toInt(), 0xFF4F46E5.toInt(), 0xFF1E293B.toInt(), 0x4838BDF8),
        VirtualAppIconSpec("monitor", R.drawable.ic_vapp_fg_monitor, 0xFF0F766E.toInt(), 0xFF0E7490.toInt(), 0xFF042F2E.toInt(), 0x482DD4BF),
        VirtualAppIconSpec("automations", R.drawable.ic_vapp_fg_automations, 0xFFD97706.toInt(), 0xFFEA580C.toInt(), 0xFF78350F.toInt(), 0x4CFCD34D),
        VirtualAppIconSpec("news", R.drawable.ic_vapp_fg_news, 0xFFBE123C.toInt(), 0xFFE11D48.toInt(), 0xFF4C0519.toInt(), 0x48FB7185),
        VirtualAppIconSpec("coding_fleet", R.drawable.ic_vapp_fg_coding_fleet, 0xFF1E293B.toInt(), 0xFF334155.toInt(), 0xFF0F172A.toInt(), 0x4838BDF8),
        VirtualAppIconSpec("team_agora", R.drawable.ic_vapp_fg_team_agora, 0xFF7E22CE.toInt(), 0xFF9333EA.toInt(), 0xFF3B0764.toInt(), 0x48E879F9),
        VirtualAppIconSpec("knowledge_memory", R.drawable.ic_vapp_fg_knowledge_memory, 0xFF4338CA.toInt(), 0xFF3B82F6.toInt(), 0xFF1E1B4B.toInt(), 0x4893C5FD),
        VirtualAppIconSpec("finance", R.drawable.ic_vapp_fg_finance, 0xFF047857.toInt(), 0xFF10B981.toInt(), 0xFF064E3B.toInt(), 0x486EE7B7),
        VirtualAppIconSpec("gameseerr", R.drawable.ic_vapp_fg_gameseerr, 0xFFC2410C.toInt(), 0xFFE11D48.toInt(), 0xFF431407.toInt(), 0x48FDBA74),
        VirtualAppIconSpec("shop_studio", R.drawable.ic_vapp_fg_shop_studio, 0xFF9333EA.toInt(), 0xFFEC4899.toInt(), 0xFF500724.toInt(), 0x48F9A8D4),
        VirtualAppIconSpec("omnidesk", R.drawable.ic_vapp_fg_omnidesk, 0xFF0F172A.toInt(), 0xFF0284C7.toInt(), 0xFF1E293B.toInt(), 0x4C38BDF8),
        VirtualAppIconSpec("pwa_host", R.drawable.ic_vapp_fg_pwa_host, 0xFF1E40AF.toInt(), 0xFF0891B2.toInt(), 0xFF0F172A.toInt(), 0x4867E8F9),
        VirtualAppIconSpec("system_launcher", R.drawable.ic_vapp_fg_system_launcher, 0xFF374151.toInt(), 0xFF4B5563.toInt(), 0xFF111827.toInt(), 0x3CE5E7EB),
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
            pkg.contains(".agy") || pkg.endsWith(".agents") -> "agents"
            pkg.endsWith(".chats") -> "chats"
            pkg.endsWith(".monitor") -> "monitor"
            pkg.endsWith(".automations") -> "automations"
            pkg.endsWith(".news") -> "news"
            pkg.endsWith(".coding") -> "coding_fleet"
            pkg.endsWith(".agora") -> "team_agora"
            pkg.endsWith(".memory") -> "knowledge_memory"
            pkg.endsWith(".finance") -> "finance"
            pkg.endsWith(".gameseerr") -> "gameseerr"
            pkg.endsWith(".shop") -> "shop_studio"
            pkg.endsWith(".omnidesk") -> "omnidesk"
            pkg.endsWith(".pwa") -> "pwa_host"
            pkg.endsWith(".integrations") -> "integrations"
            pkg.endsWith(".updates") -> "updates"
            pkg.contains("playstore") || pkg.endsWith(".store") -> "store"
            pkg.contains("messaging") -> "messaging_hub"
            pkg.contains("googlehome") -> "google_home"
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
        val gradient = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(spec.startColor, spec.midColor, spec.endColor),
        )
        val glow = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.28f, 0.24f)
            gradientRadius = 110f
            colors = intArrayOf(spec.glowColor, Color.TRANSPARENT)
        }
        val bg = LayerDrawable(arrayOf(gradient, glow))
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
