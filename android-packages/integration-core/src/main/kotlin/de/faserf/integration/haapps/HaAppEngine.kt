// SPDX-License-Identifier: MIT
package de.faserf.integration.haapps

import android.content.Context
import de.faserf.integration.HaPanelAuthBridge
import de.faserf.integration.IntegrationMetric
import de.faserf.integration.PwaLaunchSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Persists user-created HA Ingress / Integration / PWA blueprints and disabled IDs. */
class HaAppBlueprintStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadUserBlueprints(): List<HaAppBlueprint> =
        HaAppBlueprintCatalog.fromJsonArray(prefs.getString(KEY_USER_BLUEPRINTS, "[]").orEmpty())

    fun upsertUserBlueprint(blueprint: HaAppBlueprint) {
        val current = loadUserBlueprints().filterNot { it.id == blueprint.id } + blueprint.copy(isUserDefined = true)
        prefs.edit().putString(KEY_USER_BLUEPRINTS, HaAppBlueprintCatalog.toJsonArray(current)).apply()
    }

    fun deleteUserBlueprint(id: String) {
        val current = loadUserBlueprints().filterNot { it.id == id }
        prefs.edit().putString(KEY_USER_BLUEPRINTS, HaAppBlueprintCatalog.toJsonArray(current)).apply()
    }

    fun loadDisabledIds(): Set<String> = prefs.getStringSet(KEY_DISABLED_IDS, emptySet()).orEmpty().toSet()

    fun setDisabled(id: String, disabled: Boolean) {
        val next = loadDisabledIds().toMutableSet()
        if (disabled) next.add(id) else next.remove(id)
        prefs.edit().putStringSet(KEY_DISABLED_IDS, next).apply()
    }

    companion object {
        private const val PREFS_NAME = "faserf_ha_app_blueprints"
        private const val KEY_USER_BLUEPRINTS = "user_blueprints_json"
        private const val KEY_DISABLED_IDS = "disabled_ids"
    }
}

/**
 * Runtime engine querying `ha-smarthome-launcher`'s `/api/smarthome_launcher/apps` endpoint
 * (with automatic fallback to direct `/api/states` entity prefix mapping).
 */
class HaAppEngine(
    private val haBridge: HaPanelAuthBridge,
    private val haTokenProvider: () -> String,
    private val client: OkHttpClient = defaultClient,
) {
    suspend fun fetchDiscoveredBlueprints(): Result<List<HaAppBlueprint>> = withContext(Dispatchers.IO) {
        val base = haBridge.normalizedBaseUrl()
        val token = haTokenProvider().trim()
        if (base.isEmpty() || token.isEmpty()) {
            return@withContext Result.success(emptyList())
        }
        runCatching {
            val req = Request.Builder()
                .url("$base/api/smarthome_launcher/apps")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                HaAppBlueprintCatalog.parseDiscoveredAppsJson(resp.body?.string().orEmpty())
            }
        }
    }

    suspend fun loadLiveSnapshot(blueprint: HaAppBlueprint): HaAppLiveSnapshot {
        val prefix = blueprint.entityMapping.entityPrefix.trim()
        val rawStates = if (prefix.isNotEmpty()) {
            haBridge.getStatesByPrefix(prefix).getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val kpis = ArrayList<IntegrationMetric>(blueprint.entityMapping.maxKpis)
        val controls = ArrayList<HaAppServiceAction>(blueprint.serviceActions)

        rawStates.forEach { obj ->
            val eid = obj.optString("entity_id")
            if (!eid.contains(".")) return@forEach
            val domain = eid.substringBefore(".").lowercase()
            if (blueprint.entityMapping.domainFilter.isNotEmpty() && domain !in blueprint.entityMapping.domainFilter) {
                return@forEach
            }
            val attrs = obj.optJSONObject("attributes")
            val label = attrs?.optString("friendly_name").orEmpty()
                .ifBlank { eid.substringAfter(".").replace('_', ' ').replaceFirstChar { it.uppercase() } }
            val state = obj.optString("state").trim()
            val unit = attrs?.optString("unit_of_measurement").orEmpty().trim()
            if (domain in CONTROLLABLE_DOMAINS) {
                if (controls.none { it.entityId == eid }) {
                    val service = when (domain) {
                        "button" -> "press"
                        "script" -> "turn_on"
                        else -> "toggle"
                    }
                    controls += HaAppServiceAction(eid, label.take(28), domain, service, eid, if (domain == "switch") "toggle" else "bolt")
                }
            } else if (state.lowercase() !in SKIP_STATES && kpis.size < blueprint.entityMapping.maxKpis) {
                kpis += IntegrationMetric(label = label.take(26), value = "$state $unit".trim())
            }
        }

        val launchSpec = buildLaunchSpec(blueprint)
        return HaAppLiveSnapshot(
            blueprint = blueprint,
            kpis = kpis,
            controls = controls.take(8),
            webUrl = launchSpec?.url,
            isOnline = haBridge.isReady() && (rawStates.isNotEmpty() || launchSpec != null),
        )
    }

    fun buildLaunchSpec(blueprint: HaAppBlueprint): PwaLaunchSpec? {
        val path = blueprint.haPanelPath?.takeIf { it.isNotBlank() } ?: return null
        return haBridge.buildPanelLaunchSpec(path, blueprint.title, allowEmbedded = true)
    }

    suspend fun executeControl(action: HaAppServiceAction): Result<String> {
        val payload = JSONObject().apply {
            if (action.entityId.isNotBlank()) put("entity_id", action.entityId)
        }
        return haBridge.callService(action.domain, action.service, payload)
    }

    companion object {
        private val CONTROLLABLE_DOMAINS = setOf("switch", "button", "script", "input_boolean")
        private val SKIP_STATES = setOf("unknown", "unavailable", "")
        private val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}
