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
}

/**
 * Deep integration bridge for the official Google Gemini Android app
 * (`com.google.android.apps.bard`) and Android Digital Assistant role.
 */
object GeminiAppBridge {
    const val GEMINI_PACKAGE = "com.google.android.apps.bard"
    const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"
    const val LENS_ACTIVITY = "com.google.android.apps.search.lens.LensExportedActivity"

    fun isGeminiInstalled(context: Context): Boolean = isPackageInstalled(context, GEMINI_PACKAGE)

    fun isGoogleAppInstalled(context: Context): Boolean = isPackageInstalled(context, GOOGLE_APP_PACKAGE)

    fun isAssistantRoleHeld(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return runCatching {
            val rm = context.getSystemService(RoleManager::class.java) ?: return@runCatching false
            rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)
        }.getOrDefault(false)
    }

    fun launch(context: Context, action: GeminiLaunchAction, prompt: String = ""): Boolean {
        val intent = buildIntent(context, action, prompt)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/app")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching {
                context.startActivity(fallback)
                true
            }.getOrDefault(false)
        }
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

    fun buildIntent(context: Context, action: GeminiLaunchAction, prompt: String = ""): Intent = when (action) {
        GeminiLaunchAction.HOME -> {
            context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE)
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/app"))
        }
        GeminiLaunchAction.VOICE -> Intent(Intent.ACTION_VOICE_COMMAND).apply {
            if (isGeminiInstalled(context)) setPackage(GEMINI_PACKAGE)
        }
        GeminiLaunchAction.LIVE -> Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/live")).apply {
            if (isGeminiInstalled(context)) setPackage(GEMINI_PACKAGE)
        }
        GeminiLaunchAction.CAMERA_LENS -> Intent(Intent.ACTION_MAIN).apply {
            setClassName(GOOGLE_APP_PACKAGE, LENS_ACTIVITY)
        }
        GeminiLaunchAction.TEXT_PROMPT -> if (prompt.isNotBlank()) {
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, prompt)
                if (isGeminiInstalled(context)) setPackage(GEMINI_PACKAGE)
            }
        } else {
            context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE)
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/app"))
        }
    }

    private fun isPackageInstalled(context: Context, pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, PackageManager.GET_META_DATA)
        true
    }.getOrDefault(false)
}
