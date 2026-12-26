// SPDX-License-Identifier: MIT
package de.faserf.updater

import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.plugin.PluginUpdateSourceCapabilities
import de.faserf.plugin.UpdateSourceProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Execution context passed to every registered update provider during [UpdateEngine.checkAll]. */
data class UpdateCheckContext(
    val deviceId: String = "local",
    val deviceName: String = "Local Device",
    val devicePlatform: String = "android",
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val force: Boolean = false,
    val excludedDeviceIds: Set<String> = emptySet(),
    val extras: Map<String, String> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("device_id", deviceId)
        put("device_name", deviceName)
        put("device_platform", devicePlatform)
        put("channel", channel.wire)
        put("force", force)
        extras.forEach { (k, v) -> put(k, v) }
    }
}

/** Public descriptor for an active or disabled update provider. */
data class UpdateProviderDescriptor(
    val providerId: String,
    val displayName: String,
    val categories: List<UpdateCategoryMeta>,
    val capabilities: PluginUpdateSourceCapabilities,
    val enabled: Boolean,
    val origin: String = "local",
)

/** Strongly-typed Kotlin SPI implemented by native update providers. */
interface NativeUpdateProvider {
    val providerId: String
    val displayName: String
    val origin: String get() = "local"
    val categories: List<UpdateCategoryMeta>
    fun capabilities(): PluginUpdateSourceCapabilities = PluginUpdateSourceCapabilities()
    fun liveUpdates(): Flow<List<ManagedUpdateItem>>? = null
    suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem>
    suspend fun installUpdate(item: ManagedUpdateItem, backup: Boolean? = null, version: String? = null): PluginUpdateActionResult
    suspend fun skipUpdate(item: ManagedUpdateItem): PluginUpdateActionResult =
        PluginUpdateActionResult(ok = false, error = "unsupported")
    suspend fun clearSkip(item: ManagedUpdateItem): PluginUpdateActionResult =
        PluginUpdateActionResult(ok = false, error = "unsupported")
    suspend fun cancelUpdate(item: ManagedUpdateItem): PluginUpdateActionResult =
        PluginUpdateActionResult(ok = false, error = "unsupported")
    suspend fun refreshItem(item: ManagedUpdateItem): ManagedUpdateItem? = null
    suspend fun fetchReleaseNotes(item: ManagedUpdateItem): String? = null
    suspend fun executeProviderAction(actionId: String, params: Map<String, Any?> = emptyMap()): PluginUpdateActionResult =
        PluginUpdateActionResult(ok = false, error = "unsupported")
}

/**
 * Thread-safe, plugin-driven Update Engine orchestrating native Kotlin and sandboxed JS
 * update providers with isolated failures, live flow merging, and HA loop prevention.
 */
class UpdateEngine(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val providers = ConcurrentHashMap<String, NativeUpdateProvider>()
    private val enabledState = ConcurrentHashMap<String, Boolean>()
    private val liveJobs = ConcurrentHashMap<String, Job>()
    private val itemsByProvider = ConcurrentHashMap<String, List<ManagedUpdateItem>>()
    private val externalItems = ConcurrentHashMap<String, List<ManagedUpdateItem>>()

    private val _allItems = MutableStateFlow<List<ManagedUpdateItem>>(emptyList())
    val allItems: StateFlow<List<ManagedUpdateItem>> = _allItems.asStateFlow()

    private val _categories = MutableStateFlow<List<UpdateCategoryMeta>>(emptyList())
    val categories: StateFlow<List<UpdateCategoryMeta>> = _categories.asStateFlow()

    private val _providerErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val providerErrors: StateFlow<Map<String, String>> = _providerErrors.asStateFlow()

    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    var onItemChanged: ((ManagedUpdateItem) -> Unit)? = null

    fun registerProvider(provider: NativeUpdateProvider, enabled: Boolean = true) {
        val id = provider.providerId.trim()
        require(id.isNotEmpty()) { "Provider id must not be blank" }
        providers[id] = provider
        enabledState[id] = enabled
        liveJobs.remove(id)?.cancel()
        if (enabled) {
            provider.liveUpdates()?.let { flow ->
                liveJobs[id] = scope.launch {
                    flow.collect { incoming ->
                        replaceProviderItems(id, incoming)
                    }
                }
            }
        }
        rebuildCategories()
    }

    /** Adapts any [LauncherPlugin] exposing [UpdateSourceProvider] (native or sandboxed JS). */
    fun registerPluginProvider(plugin: LauncherPlugin, enabled: Boolean = true): Boolean {
        val facet = plugin.updateSourceFacet() ?: return false
        registerProvider(JsonPluginUpdateAdapter(facet), enabled = enabled)
        return true
    }

    fun unregisterProvider(providerId: String) {
        liveJobs.remove(providerId)?.cancel()
        providers.remove(providerId)
        enabledState.remove(providerId)
        itemsByProvider.remove(providerId)
        emitCombined()
    }

    fun setProviderEnabled(providerId: String, enabled: Boolean) {
        enabledState[providerId] = enabled
        if (!enabled) {
            liveJobs.remove(providerId)?.cancel()
            itemsByProvider.remove(providerId)
            emitCombined()
        } else {
            providers[providerId]?.liveUpdates()?.let { flow ->
                liveJobs.remove(providerId)?.cancel()
                liveJobs[providerId] = scope.launch {
                    flow.collect { replaceProviderItems(providerId, it) }
                }
            }
        }
        rebuildCategories()
    }

    fun providerDescriptors(): List<UpdateProviderDescriptor> = providers.values
        .map { p ->
            UpdateProviderDescriptor(
                providerId = p.providerId,
                displayName = p.displayName,
                categories = p.categories,
                capabilities = p.capabilities(),
                enabled = enabledState[p.providerId] != false,
                origin = p.origin,
            )
        }
        .sortedBy { it.displayName.lowercase() }

    /** Replaces or removes externally synced items (e.g., sibling devices over MQTT). */
    fun setExternalItems(bucketId: String, items: List<ManagedUpdateItem>) {
        if (items.isEmpty()) externalItems.remove(bucketId) else externalItems[bucketId] = items
        emitCombined()
    }

    /** Updates a single item inside its owning provider bucket and notifies listeners. */
    fun upsertItem(item: ManagedUpdateItem) {
        val key = item.providerId.ifBlank { "default" }
        val current = itemsByProvider[key].orEmpty().filterNot { it.id == item.id } + item
        itemsByProvider[key] = current
        emitCombined()
        if (!item.isHomeAssistantOrigin()) {
            onItemChanged?.invoke(item)
        }
    }

    /** Loop-safe snapshot of local non-Home-Assistant items for HA/MQTT export. */
    fun exportableItemsSnapshot(): List<ManagedUpdateItem> =
        itemsByProvider.values.flatten().filterNot { it.isHomeAssistantOrigin() }

    suspend fun checkAll(context: UpdateCheckContext): List<ManagedUpdateItem> {
        if (_isChecking.value) return _allItems.value
        _isChecking.value = true
        val errors = ConcurrentHashMap<String, String>()
        try {
            val active = providers.values.filter { enabledState[it.providerId] != false }
            supervisorScope {
                active.map { provider ->
                    async {
                        try {
                            val list = provider.checkUpdates(context).map { item ->
                                item.copy(
                                    providerId = item.providerId.ifBlank { provider.providerId },
                                    origin = item.origin.ifBlank { provider.origin },
                                )
                            }
                            itemsByProvider[provider.providerId] = list
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (err: Exception) {
                            errors[provider.providerId] = err.message ?: err::class.java.simpleName
                        }
                    }
                }.awaitAll()
            }
            _providerErrors.value = errors.toMap()
            emitCombined()
            return _allItems.value
        } finally {
            _isChecking.value = false
        }
    }

    suspend fun install(item: ManagedUpdateItem, backup: Boolean? = null, version: String? = null): PluginUpdateActionResult {
        val provider = providers[item.providerId]
            ?: return PluginUpdateActionResult(ok = false, error = "Provider '${item.providerId}' not registered")
        return provider.installUpdate(item, backup = backup, version = version)
    }

    suspend fun skip(item: ManagedUpdateItem): PluginUpdateActionResult {
        val provider = providers[item.providerId]
            ?: return PluginUpdateActionResult(ok = false, error = "Provider '${item.providerId}' not registered")
        return provider.skipUpdate(item)
    }

    suspend fun clearSkip(item: ManagedUpdateItem): PluginUpdateActionResult {
        val provider = providers[item.providerId]
            ?: return PluginUpdateActionResult(ok = false, error = "Provider '${item.providerId}' not registered")
        return provider.clearSkip(item)
    }

    suspend fun cancel(item: ManagedUpdateItem): PluginUpdateActionResult {
        val provider = providers[item.providerId]
            ?: return PluginUpdateActionResult(ok = false, error = "Provider '${item.providerId}' not registered")
        return provider.cancelUpdate(item)
    }

    suspend fun refreshItem(item: ManagedUpdateItem): ManagedUpdateItem? {
        val provider = providers[item.providerId] ?: return null
        val updated = provider.refreshItem(item) ?: return null
        upsertItem(updated)
        return updated
    }

    suspend fun fetchReleaseNotes(item: ManagedUpdateItem): String? {
        val provider = providers[item.providerId] ?: return null
        return provider.fetchReleaseNotes(item)
    }

    suspend fun executeProviderAction(
        providerId: String,
        actionId: String,
        params: Map<String, Any?> = emptyMap(),
    ): PluginUpdateActionResult {
        val provider = providers[providerId]
            ?: return PluginUpdateActionResult(ok = false, error = "Provider '$providerId' not registered")
        return provider.executeProviderAction(actionId, params)
    }

    private fun replaceProviderItems(providerId: String, incoming: List<ManagedUpdateItem>) {
        if (incoming.isEmpty()) return
        val existing = itemsByProvider[providerId].orEmpty().associateBy { it.id }.toMutableMap()
        incoming.forEach { existing[it.id] = it }
        itemsByProvider[providerId] = existing.values.toList()
        emitCombined()
    }

    private fun emitCombined() {
        _allItems.value = itemsByProvider.values.flatten() + externalItems.values.flatten()
        rebuildCategories()
    }

    private fun rebuildCategories() {
        val map = linkedMapOf<String, UpdateCategoryMeta>()
        providers.values.filter { enabledState[it.providerId] != false }.forEach { p ->
            p.categories.forEach { cat -> map.putIfAbsent(cat.id, cat) }
        }
        _allItems.value.forEach { item ->
            map.putIfAbsent(
                item.categoryId,
                UpdateCategoryMeta(
                    id = item.categoryId,
                    label = item.categoryLabel.ifBlank { UpdateCategoryIds.defaultLabel(item.categoryId) },
                ),
            )
        }
        _categories.value = map.values.sortedWith(compareBy({ it.sortOrder }, { it.label.lowercase() }))
    }
}

private class JsonPluginUpdateAdapter(
    private val facet: UpdateSourceProvider,
) : NativeUpdateProvider {
    override val providerId: String = facet.providerId
    override val displayName: String = facet.displayName
    override val origin: String = "plugin_js"
    override val categories: List<UpdateCategoryMeta> = listOf(
        UpdateCategoryMeta(id = facet.defaultCategoryId, label = facet.defaultCategoryLabel),
    )

    override fun capabilities(): PluginUpdateSourceCapabilities = facet.capabilities()

    override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> =
        facet.checkUpdates(context.toJson().toString()).mapNotNull { raw ->
            runCatching {
                val obj = JSONObject(raw)
                if (!obj.has("device_id")) obj.put("device_id", context.deviceId)
                if (!obj.has("device_name")) obj.put("device_name", context.deviceName)
                if (!obj.has("category")) obj.put("category", facet.defaultCategoryId)
                if (!obj.has("category_label")) obj.put("category_label", facet.defaultCategoryLabel)
                ManagedUpdateItem.fromJson(obj).copy(providerId = facet.providerId, origin = origin)
            }.getOrNull()
        }

    override suspend fun installUpdate(item: ManagedUpdateItem, backup: Boolean?, version: String?): PluginUpdateActionResult {
        val opts = JSONObject().apply {
            if (backup != null) put("backup", backup)
            if (!version.isNullOrBlank()) put("version", version)
        }
        return facet.installUpdate(item.id, opts.toString())
    }

    override suspend fun skipUpdate(item: ManagedUpdateItem): PluginUpdateActionResult = facet.skipUpdate(item.id)
    override suspend fun clearSkip(item: ManagedUpdateItem): PluginUpdateActionResult = facet.clearSkip(item.id)
    override suspend fun cancelUpdate(item: ManagedUpdateItem): PluginUpdateActionResult = facet.cancelUpdate(item.id)

    override suspend fun refreshItem(item: ManagedUpdateItem): ManagedUpdateItem? =
        facet.refreshItem(item.id)?.let { raw ->
            runCatching { ManagedUpdateItem.fromJson(JSONObject(raw)) }.getOrNull()
        }

    override suspend fun fetchReleaseNotes(item: ManagedUpdateItem): String? = facet.fetchReleaseNotes(item.id)

    override suspend fun executeProviderAction(actionId: String, params: Map<String, Any?>): PluginUpdateActionResult {
        val json = JSONObject().apply { params.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
        return facet.executeProviderAction(actionId, json.toString())
    }
}
