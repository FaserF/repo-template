// SPDX-License-Identifier: MIT
package de.faserf.nexscore.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON codec for NexScore backup files and Hub sync payloads.
 */
object NexScoreJsonCodec {

    fun encodePlayer(player: Player): JSONObject = JSONObject().apply {
        put("id", player.id)
        put("name", player.name)
        put("avatarColor", player.avatarColor)
        put("emoji", player.emoji ?: JSONObject.NULL)
        put("ownerUid", player.ownerUid ?: JSONObject.NULL)
        put("isDeleted", player.isDeleted)
    }

    fun decodePlayer(json: JSONObject): Player = Player(
        id = json.getString("id"),
        name = json.getString("name"),
        avatarColor = json.optString("avatarColor").ifBlank { json.optString("color", "#38bdf8") },
        emoji = json.optNullableString("emoji"),
        ownerUid = json.optNullableString("ownerUid"),
        isDeleted = json.optBoolean("isDeleted", false),
    )

    fun encodeGroup(group: PlayerGroup): JSONObject = JSONObject().apply {
        put("id", group.id)
        put("name", group.name)
        put("playerIds", JSONArray(group.playerIds))
    }

    fun decodeGroup(json: JSONObject): PlayerGroup {
        val idsArray = json.optJSONArray("playerIds") ?: JSONArray()
        val ids = List(idsArray.length()) { idx -> idsArray.getString(idx) }
        return PlayerGroup(
            id = json.getString("id"),
            name = json.getString("name"),
            playerIds = ids,
        )
    }

    fun encodeSession(session: GameSession): JSONObject = JSONObject().apply {
        put("id", session.id)
        put("gameType", session.gameType)
        put("startTime", session.startTimeIso)
        put("endTime", session.endTimeIso ?: JSONObject.NULL)
        put("durationSeconds", session.durationSeconds)
        put("players", JSONArray(session.players))
        put("scores", JSONObject().apply {
            session.scores.forEach { (playerId, score) -> put(playerId, score) }
        })
        put("gameData", session.gameDataJson)
        put("ownerUid", session.ownerUid ?: JSONObject.NULL)
        put("completed", session.completed)
    }

    fun decodeSession(json: JSONObject): GameSession {
        val playersArray = json.optJSONArray("players") ?: JSONArray()
        val players = List(playersArray.length()) { idx -> playersArray.getString(idx) }
        val scoresObj = json.optJSONObject("scores") ?: JSONObject()
        val scores = buildMap<String, Int> {
            val keys = scoresObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                put(key, scoresObj.getInt(key))
            }
        }
        val rawGameData = when {
            !json.has("gameData") || json.isNull("gameData") -> "{}"
            json.optJSONObject("gameData") != null -> json.getJSONObject("gameData").toString()
            else -> json.getString("gameData")
        }
        return GameSession(
            id = json.getString("id"),
            gameType = json.optString("gameType").ifBlank { json.optString("gameId") },
            startTimeIso = json.optString("startTime").ifBlank { json.optString("startedAt") },
            endTimeIso = json.optNullableString("endTime") ?: json.optNullableString("endedAt"),
            durationSeconds = json.optLong("durationSeconds", 0L),
            players = players,
            scores = scores,
            gameDataJson = rawGameData,
            ownerUid = json.optNullableString("ownerUid"),
            completed = json.optBoolean("completed", false),
        )
    }

    fun encodeLeaderboardEntry(entry: LeaderboardEntry): JSONObject = JSONObject().apply {
        put("playerId", entry.playerId)
        put("playerName", entry.playerName)
        put("gamesPlayed", entry.gamesPlayed)
        put("wins", entry.wins)
        put("totalScore", entry.totalScore)
        put("bestScore", entry.bestScore)
    }

    fun decodeLeaderboardEntry(json: JSONObject): LeaderboardEntry = LeaderboardEntry(
        playerId = json.getString("playerId"),
        playerName = json.getString("playerName"),
        gamesPlayed = json.optInt("gamesPlayed", 0),
        wins = json.optInt("wins", 0),
        totalScore = json.optInt("totalScore", 0),
        bestScore = json.optInt("bestScore", 0),
    )

    fun encodeBackup(backup: NexScoreBackup): String = JSONObject().apply {
        put("version", backup.version)
        put("exportedAt", backup.exportedAtIso)
        put("players", JSONArray().apply { backup.players.forEach { put(encodePlayer(it)) } })
        put("groups", JSONArray().apply { backup.groups.forEach { put(encodeGroup(it)) } })
        put("sessions", JSONArray().apply { backup.sessions.forEach { put(encodeSession(it)) } })
        put("leaderboards", JSONObject().apply {
            backup.leaderboards.forEach { (gameType, entries) ->
                put(gameType, JSONArray().apply { entries.forEach { put(encodeLeaderboardEntry(it)) } })
            }
        })
    }.toString()

    fun decodeBackup(rawJson: String): NexScoreBackup {
        val root = JSONObject(rawJson)
        val playersArray = root.optJSONArray("players") ?: JSONArray()
        val groupsArray = root.optJSONArray("groups") ?: JSONArray()
        val sessionsArray = root.optJSONArray("sessions") ?: JSONArray()
        val lbObj = root.optJSONObject("leaderboards") ?: JSONObject()

        val leaderboards = buildMap<String, List<LeaderboardEntry>> {
            val keys = lbObj.keys()
            while (keys.hasNext()) {
                val gameType = keys.next()
                val arr = lbObj.optJSONArray(gameType) ?: JSONArray()
                put(gameType, List(arr.length()) { idx -> decodeLeaderboardEntry(arr.getJSONObject(idx)) })
            }
        }

        return NexScoreBackup(
            version = root.optInt("version", NexScoreBackup.CURRENT_BACKUP_VERSION),
            exportedAtIso = root.getString("exportedAt"),
            players = List(playersArray.length()) { idx -> decodePlayer(playersArray.getJSONObject(idx)) },
            groups = List(groupsArray.length()) { idx -> decodeGroup(groupsArray.getJSONObject(idx)) },
            sessions = List(sessionsArray.length()) { idx -> decodeSession(sessionsArray.getJSONObject(idx)) },
            leaderboards = leaderboards,
        )
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else getString(key)
}
