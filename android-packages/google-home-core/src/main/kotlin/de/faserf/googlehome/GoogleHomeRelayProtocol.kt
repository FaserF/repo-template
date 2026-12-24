// SPDX-License-Identifier: MIT
package de.faserf.googlehome

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON wire codec for Phone (`play-services-home`) <-> TV / Desktop Google Home relay sync
 * over `PluginRelayRouter` namespace `"googlehome"`.
 */
object GoogleHomeRelayProtocol {
    const val NAMESPACE = "googlehome"
    const val PROTOCOL_VERSION = 1

    const val SUBTOPIC_STATE_SYNC = "state_sync"
    const val SUBTOPIC_COMMAND_REQ = "command_req"
    const val SUBTOPIC_COMMAND_ACK = "command_ack"
    const val SUBTOPIC_AUTOMATION_REQ = "automation_req"
    const val SUBTOPIC_EVENT_PUSH = "event_push"
    const val SUBTOPIC_COMMISSIONING_REQ = "commissioning_req"

    fun encodeSnapshot(snapshot: GoogleHomeSnapshot, senderId: String = ""): String = JSONObject().apply {
        put("v", PROTOCOL_VERSION)
        put("type", SUBTOPIC_STATE_SYNC)
        put("senderId", senderId.ifBlank { snapshot.sourceDeviceId })
        put("updatedAtMs", snapshot.updatedAtMs)
        put("structures", JSONArray().apply { snapshot.structures.forEach { put(encodeStructure(it)) } })
        put("automations", JSONArray().apply { snapshot.automations.forEach { put(encodeAutomation(it)) } })
        put("cameraEvents", JSONArray().apply { snapshot.cameraEvents.forEach { put(encodeEvent(it)) } })
    }.toString()

    fun decodeSnapshot(raw: String): Result<GoogleHomeSnapshot> = runCatching {
        val obj = JSONObject(raw)
        val structures = obj.optJSONArray("structures").toList { decodeStructure(it) }
        val automations = obj.optJSONArray("automations").toList { decodeAutomation(it) }
        val events = obj.optJSONArray("cameraEvents").toList { decodeEvent(it) }
        GoogleHomeSnapshot(
            structures = structures,
            automations = automations,
            cameraEvents = events,
            updatedAtMs = obj.optLong("updatedAtMs", 0L),
            sourceDeviceId = obj.optString("senderId", ""),
        )
    }

    fun encodeCommand(command: GoogleHomeCommand, senderId: String = ""): String = JSONObject().apply {
        put("v", PROTOCOL_VERSION)
        put("type", SUBTOPIC_COMMAND_REQ)
        put("senderId", senderId)
        put("requestId", command.requestId)
        put("deviceId", command.deviceId)
        put("traitName", command.traitName)
        put("command", command.command)
        put("params", JSONObject().apply { command.params.forEach { (k, v) -> put(k, v) } })
    }.toString()

    fun decodeCommand(raw: String): Result<GoogleHomeCommand> = runCatching {
        val obj = JSONObject(raw)
        val paramsObj = obj.optJSONObject("params")
        val params = buildMap<String, String> {
            paramsObj?.keys()?.forEach { key -> put(key, paramsObj.optString(key, "")) }
        }
        GoogleHomeCommand(
            deviceId = obj.getString("deviceId"),
            traitName = obj.optString("traitName", "on_off"),
            command = obj.getString("command"),
            params = params,
            requestId = obj.optString("requestId", ""),
        )
    }

    fun encodeCommandResult(result: GoogleHomeCommandResult): String = JSONObject().apply {
        put("v", PROTOCOL_VERSION)
        put("type", SUBTOPIC_COMMAND_ACK)
        put("success", result.success)
        put("message", result.message)
        put("deviceId", result.deviceId)
        put("requestId", result.requestId)
    }.toString()

    fun decodeCommandResult(raw: String): Result<GoogleHomeCommandResult> = runCatching {
        val obj = JSONObject(raw)
        GoogleHomeCommandResult(
            success = obj.optBoolean("success", false),
            message = obj.optString("message", ""),
            deviceId = obj.optString("deviceId", ""),
            requestId = obj.optString("requestId", ""),
        )
    }

    fun encodeEvent(event: CameraEventEntry): JSONObject = JSONObject().apply {
        put("id", event.id)
        put("deviceId", event.deviceId)
        put("deviceName", event.deviceName)
        put("eventType", event.eventType)
        put("summary", event.summary)
        put("timestampMs", event.timestampMs)
        put("labels", JSONArray(event.labels))
        if (!event.thumbnailUrl.isNullOrBlank()) put("thumbnailUrl", event.thumbnailUrl)
    }

    fun decodeEvent(raw: String): Result<CameraEventEntry> = runCatching { decodeEvent(JSONObject(raw)) }

    private fun decodeEvent(obj: JSONObject): CameraEventEntry {
        val labelsArr = obj.optJSONArray("labels")
        val labels = buildList {
            if (labelsArr != null) {
                for (i in 0 until labelsArr.length()) add(labelsArr.optString(i))
            }
        }
        return CameraEventEntry(
            id = obj.getString("id"),
            deviceId = obj.optString("deviceId", ""),
            deviceName = obj.optString("deviceName", ""),
            eventType = obj.optString("eventType", "motion"),
            summary = obj.optString("summary", ""),
            timestampMs = obj.optLong("timestampMs", 0L),
            labels = labels,
            thumbnailUrl = obj.optString("thumbnailUrl", "").ifBlank { null },
        )
    }

    private fun encodeStructure(structure: GoogleHomeStructure): JSONObject = JSONObject().apply {
        put("id", structure.id)
        put("name", structure.name)
        put("rooms", JSONArray().apply { structure.rooms.forEach { put(encodeRoom(it)) } })
    }

    private fun decodeStructure(obj: JSONObject): GoogleHomeStructure = GoogleHomeStructure(
        id = obj.getString("id"),
        name = obj.optString("name", "Home"),
        rooms = obj.optJSONArray("rooms").toList { decodeRoom(it) },
    )

    private fun encodeRoom(room: GoogleHomeRoom): JSONObject = JSONObject().apply {
        put("id", room.id)
        put("name", room.name)
        put("structureId", room.structureId)
        put("devices", JSONArray().apply { room.devices.forEach { put(encodeDevice(it)) } })
    }

    private fun decodeRoom(obj: JSONObject): GoogleHomeRoom = GoogleHomeRoom(
        id = obj.getString("id"),
        name = obj.optString("name", "Room"),
        structureId = obj.optString("structureId", ""),
        devices = obj.optJSONArray("devices").toList { decodeDevice(it) },
    )

    private fun encodeDevice(device: GoogleHomeDevice): JSONObject = JSONObject().apply {
        put("id", device.id)
        put("name", device.name)
        put("roomId", device.roomId)
        put("structureId", device.structureId)
        put("type", device.type.wireName)
        put("isFavorite", device.isFavorite)
        put("isOnline", device.isOnline)
        put("source", device.source)
        put("traits", JSONArray().apply { device.traits.forEach { put(encodeTrait(it)) } })
    }

    private fun decodeDevice(obj: JSONObject): GoogleHomeDevice = GoogleHomeDevice(
        id = obj.getString("id"),
        name = obj.optString("name", "Device"),
        roomId = obj.optString("roomId", ""),
        structureId = obj.optString("structureId", ""),
        type = GoogleHomeDeviceType.fromWire(obj.optString("type")),
        traits = obj.optJSONArray("traits").toListNotNull { decodeTrait(it) },
        isFavorite = obj.optBoolean("isFavorite", false),
        isOnline = obj.optBoolean("isOnline", true),
        source = obj.optString("source", "relay"),
    )

    private fun encodeTrait(trait: GoogleHomeTrait): JSONObject = JSONObject().apply {
        put("trait", trait.traitName)
        when (trait) {
            is GoogleHomeTrait.OnOff -> put("isOn", trait.isOn)
            is GoogleHomeTrait.Brightness -> put("percent", trait.percent)
            is GoogleHomeTrait.ColorTemp -> {
                put("kelvin", trait.kelvin)
                put("minKelvin", trait.minKelvin)
                put("maxKelvin", trait.maxKelvin)
            }
            is GoogleHomeTrait.Thermostat -> {
                put("currentCelsius", trait.currentCelsius)
                put("targetCelsius", trait.targetCelsius)
                put("mode", trait.mode)
                trait.humidityPercent?.let { put("humidityPercent", it) }
            }
            is GoogleHomeTrait.Lock -> {
                put("isLocked", trait.isLocked)
                put("isJammed", trait.isJammed)
            }
            is GoogleHomeTrait.Camera -> {
                put("isStreaming", trait.isStreaming)
                put("isRecording", trait.isRecording)
                put("lastMotionMs", trait.lastMotionMs)
                trait.streamUrl?.let { put("streamUrl", it) }
            }
            is GoogleHomeTrait.Doorbell -> {
                put("lastRingMs", trait.lastRingMs)
                put("chimeEnabled", trait.chimeEnabled)
            }
            is GoogleHomeTrait.Media -> {
                put("state", trait.state)
                put("volumePercent", trait.volumePercent)
                put("muted", trait.muted)
                trait.title?.let { put("title", it) }
            }
            is GoogleHomeTrait.Occupancy -> {
                put("occupied", trait.occupied)
                put("lastChangeMs", trait.lastChangeMs)
            }
        }
    }

    private fun decodeTrait(obj: JSONObject): GoogleHomeTrait? = when (obj.optString("trait")) {
        "on_off" -> GoogleHomeTrait.OnOff(obj.optBoolean("isOn", false))
        "brightness" -> GoogleHomeTrait.Brightness(obj.optInt("percent", 0).coerceIn(0, 100))
        "color_temp" -> GoogleHomeTrait.ColorTemp(
            kelvin = obj.optInt("kelvin", 3000),
            minKelvin = obj.optInt("minKelvin", 2000),
            maxKelvin = obj.optInt("maxKelvin", 6500),
        )
        "thermostat" -> GoogleHomeTrait.Thermostat(
            currentCelsius = obj.optDouble("currentCelsius", 20.0),
            targetCelsius = obj.optDouble("targetCelsius", 20.0),
            mode = obj.optString("mode", "heat"),
            humidityPercent = if (obj.has("humidityPercent")) obj.optInt("humidityPercent") else null,
        )
        "lock" -> GoogleHomeTrait.Lock(obj.optBoolean("isLocked", true), obj.optBoolean("isJammed", false))
        "camera" -> GoogleHomeTrait.Camera(
            isStreaming = obj.optBoolean("isStreaming", false),
            isRecording = obj.optBoolean("isRecording", false),
            lastMotionMs = obj.optLong("lastMotionMs", 0L),
            streamUrl = obj.optString("streamUrl", "").ifBlank { null },
        )
        "doorbell" -> GoogleHomeTrait.Doorbell(obj.optLong("lastRingMs", 0L), obj.optBoolean("chimeEnabled", true))
        "media" -> GoogleHomeTrait.Media(
            state = obj.optString("state", "idle"),
            volumePercent = obj.optInt("volumePercent", 50).coerceIn(0, 100),
            muted = obj.optBoolean("muted", false),
            title = obj.optString("title", "").ifBlank { null },
        )
        "occupancy" -> GoogleHomeTrait.Occupancy(obj.optBoolean("occupied", false), obj.optLong("lastChangeMs", 0L))
        else -> null
    }

    private fun encodeAutomation(a: GoogleHomeAutomation): JSONObject = JSONObject().apply {
        put("id", a.id)
        put("name", a.name)
        put("structureId", a.structureId)
        put("enabled", a.enabled)
        put("lastRunMs", a.lastRunMs)
        put("trigger", JSONObject().apply {
            put("type", a.trigger.type)
            put("description", a.trigger.description)
            a.trigger.cronOrTime?.let { put("cronOrTime", it) }
            a.trigger.deviceId?.let { put("deviceId", it) }
        })
        put("actions", JSONArray().apply {
            a.actions.forEach { act ->
                put(JSONObject().apply {
                    put("targetId", act.targetId)
                    put("targetName", act.targetName)
                    put("traitName", act.traitName)
                    put("command", act.command)
                    put("params", JSONObject().apply { act.params.forEach { (k, v) -> put(k, v) } })
                })
            }
        })
    }

    private fun decodeAutomation(obj: JSONObject): GoogleHomeAutomation {
        val tr = obj.optJSONObject("trigger") ?: JSONObject()
        val actions = obj.optJSONArray("actions").toList { a ->
            val pObj = a.optJSONObject("params")
            val params = buildMap<String, String> { pObj?.keys()?.forEach { k -> put(k, pObj.optString(k, "")) } }
            GoogleHomeActionSpec(
                targetId = a.optString("targetId", ""),
                targetName = a.optString("targetName", ""),
                traitName = a.optString("traitName", "on_off"),
                command = a.optString("command", ""),
                params = params,
            )
        }
        return GoogleHomeAutomation(
            id = obj.getString("id"),
            name = obj.optString("name", "Automation"),
            structureId = obj.optString("structureId", ""),
            enabled = obj.optBoolean("enabled", true),
            trigger = GoogleHomeTrigger(
                type = tr.optString("type", "manual"),
                description = tr.optString("description", ""),
                cronOrTime = tr.optString("cronOrTime", "").ifBlank { null },
                deviceId = tr.optString("deviceId", "").ifBlank { null },
            ),
            actions = actions,
            lastRunMs = obj.optLong("lastRunMs", 0L),
        )
    }

    private inline fun <T> JSONArray?.toList(transform: (JSONObject) -> T): List<T> = buildList {
        val arr = this@toList ?: return@buildList
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { add(transform(it)) }
        }
    }

    private inline fun <T> JSONArray?.toListNotNull(transform: (JSONObject) -> T?): List<T> = buildList {
        val arr = this@toListNotNull ?: return@buildList
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let(transform)?.let(::add)
        }
    }
}
