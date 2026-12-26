// SPDX-License-Identifier: MIT
package de.faserf.nexscore.decks

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader

object PartyDeckRepository {
    private const val BASE_PATH = "/nexscore/decks/"
    private val SIPDECK_FILES = listOf("sipdeck_part1.json", "sipdeck_part2.json")
    private val BUZZTAP_FILES = listOf("buzztap.json")
    private val WAYQUEST_FILES = listOf("wayquest.json")
    private val FACTQUEST_FILES = listOf("factquest_part1.json", "factquest_part2.json", "factquest_part3.json")

    @Volatile
    private var cachedSipDeck: Pair<List<SipDeckCard>, HydrationConfig>? = null

    @Volatile
    private var cachedBuzzTap: List<BuzzTapCard>? = null

    @Volatile
    private var cachedWayQuest: List<WayQuestCard>? = null

    @Volatile
    private var cachedFactQuest: List<FactQuestCard>? = null

    fun loadSipDeck(): List<SipDeckCard> = loadSipDeckBundle().first

    fun loadHydrationConfig(): HydrationConfig = loadSipDeckBundle().second

    fun loadSipDeckBundle(): Pair<List<SipDeckCard>, HydrationConfig> {
        cachedSipDeck?.let { return it }
        val cards = mutableListOf<SipDeckCard>()
        var hydration: HydrationConfig? = null
        for (file in SIPDECK_FILES) {
            val root = readJsonResource(file)
            if (hydration == null && root.has("hydration")) {
                val h = root.getJSONObject("hydration")
                val adj = root.getJSONObject("sipsAdjusted")
                hydration = HydrationConfig(
                    id = h.getString("id"),
                    emoji = h.getString("emoji"),
                    en = h.getString("en"),
                    de = h.getString("de"),
                    sipsAdjustedEn = adj.getString("en"),
                    sipsAdjustedDe = adj.getString("de"),
                    sipsAdjustedEn1 = adj.getString("en1"),
                    sipsAdjustedDe1 = adj.getString("de1"),
                )
            }
            val arr = root.getJSONArray("cards")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                cards.add(
                    SipDeckCard(
                        id = o.getString("id"),
                        category = SipDeckCategory.valueOf(o.getString("category")),
                        emoji = o.optString("emoji", ""),
                        sips = o.optInt("sips", 1),
                        minPlayers = o.optInt("minPlayers", 2),
                        twoPlayerSafe = o.optBoolean("twoPlayerSafe", o.optInt("minPlayers", 2) <= 2),
                        isVirus = o.optBoolean("isVirus", false),
                        adultOnly = o.optBoolean("adultOnly", true),
                        tags = parseTags(o.optJSONArray("tags")),
                        en = o.getString("en"),
                        de = o.getString("de"),
                        explanationEn = o.optString("explanationEn").ifEmpty { null },
                        explanationDe = o.optString("explanationDe").ifEmpty { null },
                    ),
                )
            }
        }
        val bundle = cards.toList() to requireNotNull(hydration) { "Missing hydration metadata in SipDeck resources" }
        cachedSipDeck = bundle
        return bundle
    }

    fun loadBuzzTap(): List<BuzzTapCard> {
        cachedBuzzTap?.let { return it }
        val cards = mutableListOf<BuzzTapCard>()
        for (file in BUZZTAP_FILES) {
            val arr = readJsonResource(file).getJSONArray("cards")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                cards.add(
                    BuzzTapCard(
                        id = o.getString("id"),
                        category = BuzzTapCategory.valueOf(o.getString("category")),
                        emoji = o.optString("emoji", ""),
                        sips = o.optInt("sips", 1),
                        minPlayers = o.optInt("minPlayers", 2),
                        twoPlayerSafe = o.optBoolean("twoPlayerSafe", o.optInt("minPlayers", 2) <= 2),
                        adultOnly = o.optBoolean("adultOnly", true),
                        en = o.getString("en"),
                        de = o.getString("de"),
                        explanationEn = o.optString("explanationEn").ifEmpty { null },
                        explanationDe = o.optString("explanationDe").ifEmpty { null },
                    ),
                )
            }
        }
        val immutable = cards.toList()
        cachedBuzzTap = immutable
        return immutable
    }

    fun loadWayQuest(): List<WayQuestCard> {
        cachedWayQuest?.let { return it }
        val cards = mutableListOf<WayQuestCard>()
        for (file in WAYQUEST_FILES) {
            val arr = readJsonResource(file).getJSONArray("cards")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                cards.add(
                    WayQuestCard(
                        id = o.getString("id"),
                        category = WayQuestCategory.valueOf(o.getString("category")),
                        emoji = o.optString("emoji", ""),
                        minPlayers = o.optInt("minPlayers", 1),
                        ttsReady = o.optBoolean("ttsReady", true),
                        en = o.getString("en"),
                        de = o.getString("de"),
                    ),
                )
            }
        }
        val immutable = cards.toList()
        cachedWayQuest = immutable
        return immutable
    }

    fun loadFactQuest(): List<FactQuestCard> {
        cachedFactQuest?.let { return it }
        val cards = mutableListOf<FactQuestCard>()
        for (file in FACTQUEST_FILES) {
            val arr = readJsonResource(file).getJSONArray("cards")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                cards.add(
                    FactQuestCard(
                        id = o.getString("id"),
                        category = FactQuestCategory.valueOf(o.getString("category")),
                        emoji = o.optString("emoji", ""),
                        sourceUrl = o.getString("sourceUrl"),
                        en = o.getString("en"),
                        de = o.getString("de"),
                        explanationEn = o.getString("explanationEn"),
                        explanationDe = o.getString("explanationDe"),
                    ),
                )
            }
        }
        val immutable = cards.toList()
        cachedFactQuest = immutable
        return immutable
    }

    private fun parseTags(arr: JSONArray?): Set<SipDeckTaskTag> {
        if (arr == null) return emptySet()
        return buildSet {
            for (i in 0 until arr.length()) {
                add(SipDeckTaskTag.valueOf(arr.getString(i).uppercase()))
            }
        }
    }

    private fun readJsonResource(fileName: String): JSONObject {
        val path = BASE_PATH + fileName
        val stream = PartyDeckRepository::class.java.getResourceAsStream(path)
            ?: throw IllegalStateException("Missing deck resource: $path")
        val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        return JSONObject(text)
    }
}
