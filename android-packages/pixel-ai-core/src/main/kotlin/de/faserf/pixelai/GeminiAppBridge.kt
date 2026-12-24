// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

enum class GeminiLaunchAction {
    HOME,
    VOICE,
    LIVE,
    CAMERA_LENS,
    TEXT_PROMPT,
    LAUNCH_SYSTEM_ASSIST,
}

/** Distinct device assistant status separating role ownership from Gemini app installation. */
data class AssistantStatus(
    val geminiInstalled: Boolean,
    val googleAppInstalled: Boolean,
    val assistantRoleHeld: Boolean,
)

/**
 * Deep integration bridge for the official Google Gemini Android app
 * (`com.google.android.apps.bard`), Google Lens, and Android Digital Assistant role.
 */
object GeminiAppBridge {
    const val GEMINI_PACKAGE = "com.google.android.apps.bard"
    const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"
    const val LENS_PACKAGE = "com.google.ar.lens"
    const val LENS_ACTIVITY = "com.google.android.apps.search.lens.LensExportedActivity"

    fun isGeminiInstalled(context: Context): Boolean = isPackageInstalled(context, GEMINI_PACKAGE)

    fun isGoogleAppInstalled(context: Context): Boolean = isPackageInstalled(context, GOOGLE_APP_PACKAGE)

    /** Returns `true` strictly when this app holds `RoleManager.ROLE_ASSISTANT` (independent of Gemini install). */
    fun isAssistantRoleHeld(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return runCatching {
            val rm = context.getSystemService(RoleManager::class.java) ?: return@runCatching false
            rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)
        }.getOrDefault(false)
    }

    fun queryStatus(context: Context): AssistantStatus = AssistantStatus(
        geminiInstalled = isGeminiInstalled(context),
        googleAppInstalled = isGoogleAppInstalled(context),
        assistantRoleHeld = isAssistantRoleHeld(context),
    )

    fun launch(context: Context, action: GeminiLaunchAction, prompt: String = ""): Boolean {
        val candidates = buildIntentCandidates(context, action, prompt)
        for (candidate in candidates) {
            candidate.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = runCatching {
                context.startActivity(candidate)
                true
            }.getOrDefault(false)
            if (started) return true
        }
        val webFallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/app")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(webFallback)
            true
        }.getOrDefault(false)
    }

    fun shareTextToGemini(context: Context, text: String): Boolean {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (isGeminiInstalled(context)) setPackage(GEMINI_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun buildIntent(context: Context, action: GeminiLaunchAction, prompt: String = ""): Intent {
        val candidates = buildIntentCandidates(context, action, prompt)
        return candidates.firstOrNull { isResolvable(context, it) } ?: candidates.first()
    }

    fun buildIntentCandidates(
        context: Context,
        action: GeminiLaunchAction,
        prompt: String = "",
    ): List<Intent> = when (action) {
        GeminiLaunchAction.HOME -> listOfNotNull(
            context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/app")),
        )
        GeminiLaunchAction.VOICE -> listOf(
            Intent(Intent.ACTION_VOICE_COMMAND).apply {
                if (isGeminiInstalled(context)) setPackage(GEMINI_PACKAGE)
            },
            Intent(Intent.ACTION_VOICE_COMMAND),
        )
        GeminiLaunchAction.LIVE -> listOf(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/live")).apply {
                if (isGeminiInstalled(context)) setPackage(GEMINI_PACKAGE)
            },
            Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/live")),
        )
        GeminiLaunchAction.CAMERA_LENS -> listOfNotNull(
            Intent(Intent.ACTION_VIEW, Uri.parse("googleapp://lens")),
            context.packageManager.getLaunchIntentForPackage(LENS_PACKAGE),
            Intent(Intent.ACTION_MAIN).apply {
                setClassName(GOOGLE_APP_PACKAGE, LENS_ACTIVITY)
            },
        )
        GeminiLaunchAction.LAUNCH_SYSTEM_ASSIST -> listOf(
            Intent(Intent.ACTION_ASSIST),
            Intent(Intent.ACTION_VOICE_COMMAND),
        )
        GeminiLaunchAction.TEXT_PROMPT -> if (prompt.isNotBlank()) {
            listOf(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, prompt)
                    if (isGeminiInstalled(context)) setPackage(GEMINI_PACKAGE)
                },
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, prompt)
                },
            )
        } else {
            listOfNotNull(
                context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE),
                Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/app")),
            )
        }
    }

    private fun isResolvable(context: Context, intent: Intent): Boolean = runCatching {
        context.packageManager.resolveActivity(intent, 0) != null
    }.getOrDefault(false)

    private fun isPackageInstalled(context: Context, pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, PackageManager.GET_META_DATA)
        true
    }.getOrDefault(false)
}
