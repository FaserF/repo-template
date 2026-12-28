// SPDX-License-Identifier: MIT
package de.faserf.tvshell

import org.json.JSONArray
import org.json.JSONObject

/** Single card entry inside a [TvStudioRow]. */
data class TvStudioCard(
    val id: String,
    val type: String,
    val title: String,
    val target: String = "",
    val span: Int = 1,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("type", type)
        .put("title", title)
        .put("target", target)
        .put("span", span.coerceIn(1, 4))

    companion object {
        fun fromJson(json: JSONObject): TvStudioCard = TvStudioCard(
            id = json.getString("id"),
            type = json.optString("type", "app"),
            title = json.optString("title"),
            target = json.optString("target"),
            span = json.optInt("span", 1).coerceIn(1, 4),
        )
    }
}

/** Named horizontal row inside a [TvStudioLayout]. */
data class TvStudioRow(
    val id: String,
    val title: String,
    val kind: String = "cards",
    val cards: List<TvStudioCard> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("kind", kind)
        .put("cards", JSONArray().apply { cards.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(json: JSONObject): TvStudioRow {
            val cardsArr = json.optJSONArray("cards") ?: JSONArray()
            val cards = (0 until cardsArr.length()).map { TvStudioCard.fromJson(cardsArr.getJSONObject(it)) }
            return TvStudioRow(
                id = json.getString("id"),
                title = json.optString("title"),
                kind = json.optString("kind", "cards"),
                cards = cards,
            )
        }
    }
}

/**
 * Pure-JVM layout schema, validator, preset factory, and JSON codec for the `tv-studio`
 * internal system plugin.
 */
data class TvStudioLayout(
    val id: String,
    val preset: String,
    val columns: Int = 4,
    val showHero: Boolean = true,
    val rows: List<TvStudioRow> = emptyList(),
) {
    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (id.isBlank()) errors += "layout id must not be blank"
        if (columns !in 2..8) errors += "columns must be between 2 and 8"
        if (rows.size > MAX_ROWS) errors += "rows must not exceed $MAX_ROWS"
        val rowIds = mutableSetOf<String>()
        for (row in rows) {
            if (row.id.isBlank() || !rowIds.add(row.id)) errors += "duplicate or blank row id: ${row.id}"
            if (row.cards.size > MAX_CARDS_PER_ROW) errors += "row ${row.id} exceeds $MAX_CARDS_PER_ROW cards"
        }
        return errors
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("preset", preset)
        .put("columns", columns)
        .put("show_hero", showHero)
        .put("rows", JSONArray().apply { rows.forEach { put(it.toJson()) } })

    companion object {
        const val MAX_ROWS: Int = 20
        const val MAX_CARDS_PER_ROW: Int = 24
        val SUPPORTED_PRESETS: Set<String> = setOf("minimal", "media", "smart_home", "kids")

        fun fromJson(json: JSONObject): TvStudioLayout {
            val rowsArr = json.optJSONArray("rows") ?: JSONArray()
            val rows = (0 until rowsArr.length()).map { TvStudioRow.fromJson(rowsArr.getJSONObject(it)) }
            return TvStudioLayout(
                id = json.getString("id"),
                preset = json.optString("preset", "minimal"),
                columns = json.optInt("columns", 4),
                showHero = json.optBoolean("show_hero", true),
                rows = rows,
            )
        }

        fun forPreset(preset: String, id: String = "default"): TvStudioLayout = when (preset.trim().lowercase()) {
            "media" -> TvStudioLayout(
                id = id,
                preset = "media",
                columns = 4,
                showHero = true,
                rows = listOf(
                    TvStudioRow("continue", "Continue Watching", "media", listOf(TvStudioCard("c1", "virtual_app", "Jellyfin", "media"))),
                    TvStudioRow("discover", "Discover", "media", listOf(TvStudioCard("c2", "virtual_app", "Seerr", "media"))),
                    TvStudioRow("music", "Music", "cards", listOf(TvStudioCard("c3", "virtual_app", "Media Hub", "music"))),
                ),
            )
            "smart_home" -> TvStudioLayout(
                id = id,
                preset = "smart_home",
                columns = 4,
                showHero = false,
                rows = listOf(
                    TvStudioRow("scenes", "Scenes & Controls", "ha", listOf(TvStudioCard("s1", "virtual_app", "Home Assistant", "home"))),
                    TvStudioRow("routines", "Routines", "cards", listOf(TvStudioCard("s2", "virtual_app", "Routine Studio", "routines"))),
                ),
            )
            "kids" -> TvStudioLayout(
                id = id,
                preset = "kids",
                columns = 3,
                showHero = false,
                rows = listOf(
                    TvStudioRow("apps", "Allowed Apps", "apps"),
                ),
            )
            else -> TvStudioLayout(
                id = id,
                preset = "minimal",
                columns = 4,
                showHero = false,
                rows = listOf(
                    TvStudioRow("favorites", "Favorites", "apps"),
                ),
            )
        }
    }
}
