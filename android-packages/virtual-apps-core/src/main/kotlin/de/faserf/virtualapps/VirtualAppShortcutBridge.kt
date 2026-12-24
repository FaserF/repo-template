// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import de.faserf.ecosystem.logging.FaserfLogger

/**
 * Pure JVM specification for Android dynamic/pinned shortcuts derived from a [VirtualAppManifest].
 */
data class VirtualAppShortcutSpec(
    val shortcutId: String,
    val appId: String,
    val shortLabel: String,
    val longLabel: String,
    val deepLinkUri: String,
    val aliasClassName: String,
    val rank: Int,
)

object ShortcutSpecBuilder {
    const val MAX_DYNAMIC_SHORTCUTS = 4
    const val MAX_SHORT_LABEL_CHARS = 20
    const val MAX_LONG_LABEL_CHARS = 48
    const val SHORTCUT_ID_PREFIX = "faserf_vapp_"

    fun shortcutIdFor(appId: String): String = "$SHORTCUT_ID_PREFIX$appId"

    fun build(app: VirtualAppManifest, rank: Int = 0): VirtualAppShortcutSpec {
        val shortLabel = app.title.trim().take(MAX_SHORT_LABEL_CHARS).ifEmpty { app.id }
        val longCandidate = if (app.subtitle.isNotBlank()) "${app.title} — ${app.subtitle}" else app.title
        val longLabel = longCandidate.trim().take(MAX_LONG_LABEL_CHARS)
        return VirtualAppShortcutSpec(
            shortcutId = shortcutIdFor(app.id),
            appId = app.id,
            shortLabel = shortLabel,
            longLabel = longLabel,
            deepLinkUri = app.deepLinkUri,
            aliasClassName = app.aliasClassName,
            rank = rank.coerceAtLeast(0),
        )
    }

    fun buildDynamicBatch(
        apps: List<VirtualAppManifest>,
        maxCount: Int = MAX_DYNAMIC_SHORTCUTS,
    ): List<VirtualAppShortcutSpec> {
        val limit = maxCount.coerceIn(0, MAX_DYNAMIC_SHORTCUTS)
        return apps.distinctBy { it.id }
            .take(limit)
            .mapIndexed { index, app -> build(app, rank = index) }
    }
}

/**
 * Bridges virtual app manifests to official Android APIs:
 * - [ShortcutManagerCompat] dynamic shortcuts
 * - [ShortcutManagerCompat.requestPinShortcut] for any 3rd-party launcher
 * - [PackageManager.setComponentEnabledSetting] with [PackageManager.DONT_KILL_APP] for activity-alias icons
 */
class VirtualAppShortcutBridge(
    private val context: Context,
    private val hostPackage: String = context.packageName,
    private val hostActivityClass: String? = null,
    private val defaultIconRes: Int = 0,
) {
    private val loggerSource = "VirtualAppShortcutBridge"

    fun isPinShortcutSupported(): Boolean = try {
        ShortcutManagerCompat.isRequestPinShortcutSupported(context)
    } catch (t: Throwable) {
        FaserfLogger.w(loggerSource, "Failed to query pin shortcut support", t)
        false
    }

    fun publishDynamicShortcuts(apps: List<VirtualAppManifest>): Boolean {
        val byId = apps.associateBy { it.id }
        val specs = ShortcutSpecBuilder.buildDynamicBatch(apps)
        val shortcuts = specs.mapNotNull { spec ->
            val manifest = byId[spec.appId] ?: return@mapNotNull null
            buildShortcutInfo(spec, manifest)
        }
        return try {
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        } catch (t: Throwable) {
            FaserfLogger.w(loggerSource, "Failed to publish dynamic shortcuts", t)
            false
        }
    }

    fun requestPinShortcut(
        app: VirtualAppManifest,
        callbackIntentSender: IntentSender? = null,
    ): Boolean {
        if (!isPinShortcutSupported()) {
            FaserfLogger.i(loggerSource, "Pin shortcuts not supported by active launcher for ${app.id}")
            return false
        }
        val spec = ShortcutSpecBuilder.build(app)
        val info = buildShortcutInfo(spec, app)
        return try {
            ShortcutManagerCompat.requestPinShortcut(context, info, callbackIntentSender)
        } catch (t: Throwable) {
            FaserfLogger.w(loggerSource, "Failed to request pinned shortcut for ${app.id}", t)
            false
        }
    }

    fun removeDynamicShortcut(appId: String) {
        try {
            ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(ShortcutSpecBuilder.shortcutIdFor(appId)))
        } catch (t: Throwable) {
            FaserfLogger.w(loggerSource, "Failed to remove dynamic shortcut for $appId", t)
        }
    }

    fun isAliasEnabled(manifest: VirtualAppManifest): Boolean =
        isAliasEnabled(manifest, isTv = false)

    fun isAliasEnabled(app: VirtualAppManifest, isTv: Boolean): Boolean {
        val component = ComponentName(hostPackage, app.aliasClassName)
        return try {
            when (context.packageManager.getComponentEnabledSetting(component)) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
                else -> app.defaultAliasEnabled(isTv)
            }
        } catch (t: Throwable) {
            FaserfLogger.w(loggerSource, "Unable to read alias state for ${app.aliasClassName}", t)
            app.defaultAliasEnabled(isTv)
        }
    }

    fun setAliasEnabled(app: VirtualAppManifest, enabled: Boolean): Boolean {
        val component = ComponentName(hostPackage, app.aliasClassName)
        val newState = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        return try {
            context.packageManager.setComponentEnabledSetting(
                component,
                newState,
                PackageManager.DONT_KILL_APP,
            )
            true
        } catch (t: Throwable) {
            FaserfLogger.w(loggerSource, "Failed to toggle alias ${app.aliasClassName} to $enabled", t)
            false
        }
    }

    fun applyDefaultAliases(isTv: Boolean, apps: List<VirtualAppManifest> = VirtualAppRegistry.allApps) {
        apps.filter { it.supportsFormFactor(isTv) }.forEach { app ->
            setAliasEnabled(app, app.defaultAliasEnabled(isTv))
        }
    }

    fun buildLaunchIntent(app: VirtualAppManifest): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(app.deepLinkUri)).apply {
        setPackage(hostPackage)
        if (!hostActivityClass.isNullOrBlank()) {
            setClassName(hostPackage, hostActivityClass)
        }
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    private fun buildShortcutInfo(
        spec: VirtualAppShortcutSpec,
        app: VirtualAppManifest,
    ): ShortcutInfoCompat {
        val builder = ShortcutInfoCompat.Builder(context, spec.shortcutId)
            .setShortLabel(spec.shortLabel)
            .setLongLabel(spec.longLabel)
            .setIntent(buildLaunchIntent(app))
            .setRank(spec.rank)
        val resId = if (app.iconRes != 0) app.iconRes else defaultIconRes
        if (resId != 0) {
            builder.setIcon(IconCompat.createWithResource(context, resId))
        }
        return builder.build()
    }
}
