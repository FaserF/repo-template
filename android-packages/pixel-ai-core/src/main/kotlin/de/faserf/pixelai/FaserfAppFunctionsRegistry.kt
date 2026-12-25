// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.LocusId
import android.os.Build
import android.os.Bundle
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Risk tier matching `shared/ecosystem/capability-bridge.schema.json`. */
enum class ToolRiskLevel(val wireName: String) {
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
    CRITICAL("critical");

    companion object {
        fun fromWire(raw: String?): ToolRiskLevel =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: LOW
    }
}

/**
 * Unified Android 17 QPR3 / 18 `@AppFunction` tool descriptor aligned with
 * `shared/ecosystem/capability-bridge.schema.json`.
 */
data class FaserfAgentToolSpec(
    val id: String,
    val title: String,
    val description: String,
    val parametersSchemaJson: String,
    val riskLevel: ToolRiskLevel = ToolRiskLevel.LOW,
    val requiresConfirmation: Boolean = false,
    val platforms: Set<String> = setOf("android"),
    val haDomain: String? = null,
    val haService: String? = null,
    val locusTag: String? = null,
) {
    val supportsAndroid: Boolean get() = "android" in platforms

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("description", description)
        put("parameters", runCatching { JSONObject(parametersSchemaJson) }.getOrDefault(JSONObject().put("type", "object")))
        put("risk_level", riskLevel.wireName)
        put("requires_confirmation", requiresConfirmation)
        put("platforms", JSONArray(platforms.toList()))
        if (!haDomain.isNullOrBlank()) put("ha_domain", haDomain)
        if (!haService.isNullOrBlank()) put("ha_service", haService)
        if (!locusTag.isNullOrBlank()) put("locus_tag", locusTag)
    }
}

/** Execution handler bound to a registered [FaserfAgentToolSpec]. */
fun interface FaserfToolExecutor {
    suspend fun execute(argsJson: String): Result<String>
}

/**
 * Unified registry & dispatcher for Android 17 QPR3 / 18 `@AppFunction` tools, plus
 * Pixel Magic Cue / Pixel Screenshots / At-a-Glance Locus context & dynamic shortcut publishing.
 */
class FaserfAppFunctionsRegistry {
    private val specs = ConcurrentHashMap<String, FaserfAgentToolSpec>()
    private val executors = ConcurrentHashMap<String, FaserfToolExecutor>()

    fun register(spec: FaserfAgentToolSpec, executor: FaserfToolExecutor? = null) {
        require(spec.id.isNotBlank()) { "AppFunction id must not be blank" }
        specs[spec.id] = spec
        if (executor != null) {
            executors[spec.id] = executor
        }
    }

    fun unregister(functionId: String) {
        specs.remove(functionId)
        executors.remove(functionId)
    }

    fun get(functionId: String): FaserfAgentToolSpec? = specs[functionId]

    fun list(platformFilter: String? = null): List<FaserfAgentToolSpec> {
        val all = specs.values.sortedBy { it.id }
        return if (platformFilter.isNullOrBlank()) all else all.filter { platformFilter in it.platforms }
    }

    /** Executes a registered function by id, validating JSON object syntax and confirmation guard. */
    suspend fun execute(
        functionId: String,
        argsJson: String = "{}",
        confirmed: Boolean = false,
    ): Result<String> {
        val spec = specs[functionId]
            ?: return Result.failure(NoSuchElementException("Unknown AppFunction: $functionId"))
        if (spec.requiresConfirmation && !confirmed) {
            return Result.failure(
                SecurityException("AppFunction '$functionId' requires explicit user confirmation"),
            )
        }
        val executor = executors[functionId]
            ?: return Result.failure(IllegalStateException("No executor bound for AppFunction '$functionId'"))
        val normalizedArgs = argsJson.trim().ifEmpty { "{}" }
        val parsed = runCatching { JSONObject(normalizedArgs) }
        if (parsed.isFailure) {
            return Result.failure(IllegalArgumentException("Invalid JSON arguments for '$functionId'"))
        }
        return runCatching { executor.execute(normalizedArgs).getOrThrow() }
    }

    /** Exports all registered specs in `capability-bridge.schema.json` manifest format. */
    fun toCapabilityManifestJson(namespace: String = "faserf", version: String = "1.0.0"): String =
        JSONObject().apply {
            put("version", version)
            put("namespace", namespace)
            put("capabilities", JSONArray(list().map { it.toJson() }))
        }.toString()

    companion object {
        /**
         * Parses a capability manifest JSON adhering to `shared/ecosystem/capability-bridge.schema.json`
         * into a list of [FaserfAgentToolSpec] descriptors.
         */
        fun fromCapabilityManifestJson(json: String): List<FaserfAgentToolSpec> {
            val root = JSONObject(json)
            val arr = root.optJSONArray("capabilities") ?: return emptyList()
            val out = mutableListOf<FaserfAgentToolSpec>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                if (id.isEmpty()) continue
                val paramsObj = obj.optJSONObject("parameters") ?: JSONObject().put("type", "object")
                val platformsArr = obj.optJSONArray("platforms")
                val platforms = buildSet {
                    if (platformsArr != null) {
                        for (p in 0 until platformsArr.length()) {
                            val v = platformsArr.optString(p).trim()
                            if (v.isNotEmpty()) add(v)
                        }
                    }
                    if (isEmpty()) add("android")
                }
                val haDomain = obj.optString("ha_domain").trim().takeIf { it.isNotEmpty() && !obj.isNull("ha_domain") }
                val haService = obj.optString("ha_service").trim().takeIf { it.isNotEmpty() && !obj.isNull("ha_service") }
                val locusTag = obj.optString("locus_tag").trim().takeIf { it.isNotEmpty() && !obj.isNull("locus_tag") }
                out += FaserfAgentToolSpec(
                    id = id,
                    title = obj.optString("title", id).trim().ifEmpty { id },
                    description = obj.optString("description", "").trim(),
                    parametersSchemaJson = paramsObj.toString(),
                    riskLevel = ToolRiskLevel.fromWire(obj.optString("risk_level", "low")),
                    requiresConfirmation = obj.optBoolean("requires_confirmation", false),
                    platforms = platforms,
                    haDomain = haDomain,
                    haService = haService,
                    locusTag = locusTag,
                )
            }
            return out
        }

        /**
         * Publishes the active screen context to Pixel Magic Cue, Pixel Screenshots, and At-a-Glance
         * via `Activity.setLocusContext(LocusId, Bundle)` on API 29+.
         */
        fun setLocusContext(activity: Activity?, tag: String, extras: Bundle? = null) {
            if (activity == null || tag.isBlank() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            runCatching {
                activity.setLocusContext(LocusId(tag.trim()), extras)
            }
        }

        /**
         * Publishes a dynamic [ShortcutInfoCompat] bound to the same [LocusId] so Pixel launcher
         * suggestions, Magic Cue, and At-a-Glance can surface the capability directly.
         */
        fun publishLocusShortcut(
            context: Context,
            spec: FaserfAgentToolSpec,
            launchIntent: Intent,
            iconResId: Int = android.R.drawable.ic_menu_compass,
        ): Boolean {
            val tag = spec.locusTag?.takeIf(String::isNotBlank) ?: spec.id
            return runCatching {
                val shortcut = ShortcutInfoCompat.Builder(context.applicationContext, spec.id)
                    .setShortLabel(spec.title.take(25))
                    .setLongLabel(spec.title.take(50))
                    .setIntent(launchIntent)
                    .setIcon(IconCompat.createWithResource(context.applicationContext, iconResId))
                    .setLongLived(true)
                    .apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            setLocusId(androidx.core.content.LocusIdCompat(tag))
                        }
                    }
                    .build()
                ShortcutManagerCompat.pushDynamicShortcut(context.applicationContext, shortcut)
            }.getOrDefault(false)
        }
    }
}
