// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import de.faserf.ecosystem.logging.FaserfLogger
import de.faserf.ecosystem.platform.Android18PlatformCompat

/**
 * Centralized launcher, deduplicated Android Recents manager, `TaskDescription` builder,
 * and process-death state contract for standalone Virtual App host activities.
 */
object VirtualAppTaskLauncher {
    const val SCHEME = "faserf-vapp"
    const val EXTRA_SURFACE = "faserf.vapp.surface"
    const val EXTRA_SECTION = "faserf.vapp.section"
    const val EXTRA_DEEP_LINK = "faserf.vapp.deeplink"
    const val EXTRA_EXTRAS_JSON = "faserf.vapp.extras_json"

    // Standardized process-death SavedState Bundle keys
    const val STATE_SURFACE_ID = "faserf.vapp.state.surface_id"
    const val STATE_SECTION_ID = "faserf.vapp.state.section_id"
    const val STATE_EXTRAS_JSON = "faserf.vapp.state.extras_json"

    /**
     * Deduplicated document launch flags:
     * Uses `FLAG_ACTIVITY_NEW_DOCUMENT | FLAG_ACTIVITY_NEW_TASK` WITHOUT `FLAG_ACTIVITY_MULTIPLE_TASK`
     * so each Virtual App owns at most one Recents card and re-launches deliver `onNewIntent`.
     */
    const val DEDUPLICATED_LAUNCH_FLAGS: Int =
        Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_NEW_TASK

    const val DEFAULT_MAX_RECENTS = 25

    fun normalizeSurfaceId(rawId: String?): String =
        rawId?.trim()?.lowercase().orEmpty()

    /** Resolves launch routing policy for Phone vs Android TV. */
    fun shouldLaunchStandaloneTask(
        isTv: Boolean,
        tvStandaloneEnabled: Boolean,
        isFromSystemEntry: Boolean,
    ): Boolean {
        if (!isTv) return true
        return tvStandaloneEnabled || isFromSystemEntry
    }

    /** Builds a deduplicated document task Intent for a standalone Virtual App host activity. */
    fun buildLaunchIntent(
        context: Context,
        hostActivityClass: Class<*>,
        surfaceId: String,
        sectionId: String? = null,
        extras: Bundle? = null,
        sharedUri: Uri? = null,
        allowUriWrite: Boolean = false,
    ): Intent {
        val normalized = normalizeSurfaceId(surfaceId)
        val canonicalId = VirtualAppRegistry.findById(normalized)?.id ?: normalized
        return Intent(context, hostActivityClass).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("$SCHEME://$canonicalId")
            putExtra(EXTRA_SURFACE, canonicalId)
            if (!sectionId.isNullOrBlank()) putExtra(EXTRA_SECTION, sectionId)
            if (extras != null) putExtras(extras)
            addFlags(DEDUPLICATED_LAUNCH_FLAGS)
            if (sharedUri != null) {
                Android18PlatformCompat.attachExplicitUriGrant(this, sharedUri, allowWrite = allowUriWrite)
            }
        }
    }

    /**
     * Launches a Virtual App into its own deduplicated Recents card with Android 18 Beta 1
     * Clip-Reveal or Desktop Windowing freeform bounds when applicable.
     */
    fun launch(
        context: Context,
        hostActivityClass: Class<*>,
        surfaceId: String,
        sectionId: String? = null,
        extras: Bundle? = null,
        anchorView: View? = null,
        preferFreeform: Boolean = false,
        sharedUri: Uri? = null,
        allowUriWrite: Boolean = false,
    ): Boolean {
        if (normalizeSurfaceId(surfaceId).isEmpty()) return false
        val intent = buildLaunchIntent(
            context = context,
            hostActivityClass = hostActivityClass,
            surfaceId = surfaceId,
            sectionId = sectionId,
            extras = extras,
            sharedUri = sharedUri,
            allowUriWrite = allowUriWrite,
        )
        val options: Bundle? = when {
            preferFreeform -> Android18PlatformCompat.createFreeformLaunchOptions(context)
            anchorView != null -> Android18PlatformCompat.createClipRevealOptions(anchorView)
            else -> null
        }
        return runCatching {
            if (options != null) {
                context.startActivity(intent, options)
            } else {
                context.startActivity(intent)
            }
            true
        }.onFailure {
            FaserfLogger.w("VirtualAppTaskLauncher", "Failed launching virtual app $surfaceId", it)
        }.getOrDefault(false)
    }

    /** Resolves surface ID from intent data URI (`faserf-vapp://<id>`), extra, or activity-alias meta-data. */
    fun resolveSurfaceId(intent: Intent?, fallbackSurface: String = VirtualAppRegistry.CORE_SETTINGS): String {
        val dataHost = intent?.data?.takeIf { it.scheme.equals(SCHEME, ignoreCase = true) }?.host
        return normalizeSurfaceId(dataHost).ifBlank {
            normalizeSurfaceId(intent?.getStringExtra(EXTRA_SURFACE))
        }.ifBlank { fallbackSurface }
    }

    /** Builds a branded `ActivityManager.TaskDescription` for Recents card title, icon, and accent color. */
    fun buildTaskDescription(
        context: Context,
        label: String,
        iconRes: Int,
        accentColorArgb: Int,
    ): ActivityManager.TaskDescription {
        return if (Build.VERSION.SDK_INT >= 33) {
            ActivityManager.TaskDescription.Builder()
                .setLabel(label)
                .setIcon(iconRes)
                .setPrimaryColor(accentColorArgb)
                .build()
        } else {
            val bmp = runCatching { BitmapFactory.decodeResource(context.resources, iconRes) }.getOrNull()
            @Suppress("DEPRECATION")
            ActivityManager.TaskDescription(label, bmp, accentColorArgb)
        }
    }

    fun buildTaskDescription(
        context: Context,
        manifest: VirtualAppManifest,
        iconRes: Int = manifest.iconRes,
    ): ActivityManager.TaskDescription = buildTaskDescription(
        context = context,
        label = manifest.title,
        iconRes = iconRes,
        accentColorArgb = manifest.accentColorArgb,
    )

    fun saveState(outState: Bundle, surfaceId: String, sectionId: String?, extrasJson: String? = null) {
        outState.putString(STATE_SURFACE_ID, surfaceId)
        if (!sectionId.isNullOrBlank()) outState.putString(STATE_SECTION_ID, sectionId)
        if (!extrasJson.isNullOrBlank()) outState.putString(STATE_EXTRAS_JSON, extrasJson)
    }

    fun restoreSurfaceId(savedInstanceState: Bundle?): String? =
        savedInstanceState?.getString(STATE_SURFACE_ID)?.takeIf { it.isNotBlank() }

    fun restoreSectionId(savedInstanceState: Bundle?): String? =
        savedInstanceState?.getString(STATE_SECTION_ID)?.takeIf { it.isNotBlank() }

    fun restoreExtrasJson(savedInstanceState: Bundle?): String? =
        savedInstanceState?.getString(STATE_EXTRAS_JSON)?.takeIf { it.isNotBlank() }
}
