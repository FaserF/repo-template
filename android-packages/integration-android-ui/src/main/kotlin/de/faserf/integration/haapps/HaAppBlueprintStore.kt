// SPDX-License-Identifier: MIT
package de.faserf.integration.haapps

import android.content.Context

/** Persists user-created HA Ingress / Integration / PWA blueprints and disabled IDs on Android. */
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
