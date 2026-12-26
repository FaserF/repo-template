// SPDX-License-Identifier: MIT
package de.faserf.tvremote.devices

import de.faserf.ecosystem.logging.FaserfLogger
import org.json.JSONArray
import org.json.JSONObject

/** Minimal key-value persistence contract so stores stay pure-JVM unit testable. */
interface TvKeyValueStore {
    fun getString(key: String, defaultValue: String = ""): String
    fun putString(key: String, value: String)
}

class InMemoryTvKeyValueStore : TvKeyValueStore {
    private val map = linkedMapOf<String, String>()
    override fun getString(key: String, defaultValue: String): String = map[key] ?: defaultValue
    override fun putString(key: String, value: String) { map[key] = value }
}

data class SavedTvDevice(
    val id: String,
    val name: String,
    val host: String,
    val adbPort: Int = 5555,
    val companionPort: Int? = null,
    val manufacturer: String = "",
    val model: String = "",
    val deviceCode: String = "",
    val sdkInt: Int = 0,
    val isLoopback: Boolean = false,
    val macAddress: String = "",
    val lastConnectedMs: Long = 0L,
)

/**
 * Persistent multi-TV address book supporting save, rename, forget, and last-connected selection.
 */
class TvDeviceBook(private val store: TvKeyValueStore) {
    private val devices = linkedMapOf<String, SavedTvDevice>()

    init { load() }

    fun list(): List<SavedTvDevice> =
        devices.values.sortedByDescending { it.lastConnectedMs }

    fun get(id: String): SavedTvDevice? = devices[id]

    fun lastConnected(): SavedTvDevice? =
        devices.values.maxByOrNull { it.lastConnectedMs }?.takeIf { it.lastConnectedMs > 0L }

    fun save(device: SavedTvDevice): SavedTvDevice {
        val merged = devices[device.id]?.let { existing ->
            device.copy(name = device.name.ifBlank { existing.name })
        } ?: device
        devices[merged.id] = merged
        persist()
        return merged
    }

    fun rename(id: String, newName: String): SavedTvDevice? {
        val trimmed = newName.trim()
        val existing = devices[id] ?: return null
        if (trimmed.isEmpty()) return existing
        val updated = existing.copy(name = trimmed)
        devices[id] = updated
        persist()
        return updated
    }

    fun markConnected(id: String, timestampMs: Long = System.currentTimeMillis()): SavedTvDevice? {
        val existing = devices[id] ?: return null
        val updated = existing.copy(lastConnectedMs = timestampMs)
        devices[id] = updated
        persist()
        return updated
    }

    fun forget(id: String): Boolean {
        val removed = devices.remove(id) != null
        if (removed) persist()
        return removed
    }

    private fun load() {
        val raw = store.getString(STORE_KEY, "")
        if (raw.isBlank()) return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id")
                if (id.isBlank()) continue
                devices[id] = SavedTvDevice(
                    id = id,
                    name = o.optString("name", id),
                    host = o.optString("host"),
                    adbPort = o.optInt("adb_port", 5555),
                    companionPort = if (o.has("companion_port") && !o.isNull("companion_port")) o.optInt("companion_port") else null,
                    manufacturer = o.optString("manufacturer"),
                    model = o.optString("model"),
                    deviceCode = o.optString("device_code"),
                    sdkInt = o.optInt("sdk_int", 0),
                    isLoopback = o.optBoolean("is_loopback", false),
                    macAddress = o.optString("mac_address"),
                    lastConnectedMs = o.optLong("last_connected_ms", 0L),
                )
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed to parse TvDeviceBook: ${err.message}", err)
        }
    }

    private fun persist() {
        val arr = JSONArray()
        devices.values.forEach { d ->
            arr.put(
                JSONObject()
                    .put("id", d.id)
                    .put("name", d.name)
                    .put("host", d.host)
                    .put("adb_port", d.adbPort)
                    .put("companion_port", d.companionPort)
                    .put("manufacturer", d.manufacturer)
                    .put("model", d.model)
                    .put("device_code", d.deviceCode)
                    .put("sdk_int", d.sdkInt)
                    .put("is_loopback", d.isLoopback)
                    .put("mac_address", d.macAddress)
                    .put("last_connected_ms", d.lastConnectedMs),
            )
        }
        store.putString(STORE_KEY, arr.toString())
    }

    companion object {
        private const val TAG = "TvDeviceBook"
        const val STORE_KEY = "tv_device_book_v1"
    }
}
