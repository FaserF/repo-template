// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

import de.faserf.ecosystem.hermes.DomainLog as FaserfLogger
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Explicit UTF-8 disk persistence helper for [HaLiveStateRepository] snapshots. */
object HaLiveSnapshotStore {
    fun save(file: File, entities: Collection<HaLiveEntity>) {
        runCatching {
            val arr = JSONArray()
            entities.forEach { e ->
                val o = JSONObject()
                    .put("id", e.entityId)
                    .put("d", e.domain)
                    .put("n", e.name)
                    .put("s", e.state)
                    .put("dt", e.detail)
                    .put("b", e.brightness)
                    .put("t", e.currentTemp)
                    .put("ar", e.areaName)
                    .put("cp", e.coverPosition)
                    .put("mt", e.mediaTitle)
                    .put("mu", e.isMuted)
                if (e.targetTemp != null) o.put("tt", e.targetTemp)
                if (e.hiddenBy.isNotBlank()) o.put("hb", e.hiddenBy)
                if (e.entityCategory.isNotBlank()) o.put("ec", e.entityCategory)
                arr.put(o)
            }
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }.onFailure { FaserfLogger.w("HaLiveRepo", "Failed saving HA snapshot", it) }
    }

    fun load(file: File): List<HaLiveEntity> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isBlank()) continue
                    val tt = if (o.has("tt")) o.optDouble("tt").takeIf { !it.isNaN() } else null
                    add(
                        HaLiveEntity(
                            entityId = id,
                            domain = o.optString("d"),
                            name = o.optString("n"),
                            state = o.optString("s"),
                            detail = o.optString("dt"),
                            brightness = o.optInt("b", -1),
                            currentTemp = o.optString("t"),
                            areaName = o.optString("ar"),
                            targetTemp = tt,
                            coverPosition = o.optInt("cp", -1),
                            mediaTitle = o.optString("mt"),
                            isMuted = o.optBoolean("mu", false),
                            hiddenBy = o.optString("hb"),
                            entityCategory = o.optString("ec"),
                        ),
                    )
                }
            }
        }.onFailure { FaserfLogger.w("HaLiveRepo", "Failed loading HA snapshot", it) }
            .getOrDefault(emptyList())
    }
}
