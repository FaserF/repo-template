// SPDX-License-Identifier: MIT
package de.faserf.nexscore.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Lossless save/resume snapshot envelope & Jackbox-style public-stage / private-seat
 * projection helper covering all 29 NexScore games.
 */
object NexScoreSnapshotCodec {
    const val SNAPSHOT_VERSION = 2

    private val SECRET_HAND_KEYS = setOf("hands", "playerHands", "privateHands", "deck", "drawPile")

    fun wrapSnapshot(
        gameId: String,
        statePayloadJson: String,
        savedAtMs: Long = System.currentTimeMillis(),
        interactionMode: CouchInteractionMode? = null,
    ): String {
        val mode = interactionMode
            ?: GameCatalog.byId(gameId)?.couchInteractionMode
            ?: CouchInteractionMode.VIP_REMOTE_AND_SPECTATOR
        val parsedPayload = runCatching { JSONObject(statePayloadJson) }.getOrElse {
            JSONObject().put("raw", statePayloadJson)
        }
        return JSONObject()
            .put("version", SNAPSHOT_VERSION)
            .put("gameId", gameId)
            .put("interactionMode", mode.wire)
            .put("savedAtMs", savedAtMs)
            .put("payload", parsedPayload)
            .toString()
    }

    fun unwrapSnapshot(rawSnapshot: String): Pair<String, JSONObject>? {
        if (rawSnapshot.isBlank()) return null
        val root = runCatching { JSONObject(rawSnapshot) }.getOrNull() ?: return null
        val gameId = root.optString("gameId").takeIf { it.isNotBlank() } ?: return null
        val payload = root.optJSONObject("payload") ?: JSONObject()
        return gameId to payload
    }

    /**
     * Strips secret player/bot card hands & remaining draw deck so TV stages and spectators
     * only see card counts, table tricks, discard top, melds, boards, or scores.
     */
    fun projectPublicStageState(gameId: String, stateJson: String): String {
        val root = runCatching { JSONObject(stateJson) }.getOrNull() ?: return "{}"
        val out = JSONObject()
        val handCounts = JSONObject()
        root.keys().forEach { key ->
            when {
                key == "hands" || key == "playerHands" || key == "privateHands" -> {
                    val handsObj = root.optJSONObject(key)
                    if (handsObj != null) {
                        handsObj.keys().forEach { pid ->
                            val arr = handsObj.optJSONArray(pid)
                            handCounts.put(pid, arr?.length() ?: 0)
                        }
                    }
                }
                key in SECRET_HAND_KEYS -> {
                    val arr = root.optJSONArray(key)
                    if (arr != null) out.put("${key}Count", arr.length())
                }
                else -> out.put(key, root.get(key))
            }
        }
        if (handCounts.length() > 0) out.put("handCounts", handCounts)
        out.put("gameId", gameId)
        out.put("projection", "public_stage")
        return out.toString()
    }

    /**
     * Returns strictly [playerId]'s private hand, legal moves, and active-turn metadata
     * for Jackbox smartphone private controllers (never exposing other players' cards!).
     */
    fun projectPrivateSeatState(gameId: String, stateJson: String, playerId: String): String {
        val root = runCatching { JSONObject(stateJson) }.getOrNull() ?: return "{}"
        val out = JSONObject()
            .put("gameId", gameId)
            .put("seatId", playerId)
            .put("projection", "private_seat")
            .put("isMyTurn", root.optString("currentPlayerId") == playerId || root.optString("activePlayerId") == playerId)

        val handsObj = root.optJSONObject("hands")
            ?: root.optJSONObject("playerHands")
            ?: root.optJSONObject("privateHands")
        if (handsObj != null && handsObj.has(playerId)) {
            out.put("myHand", handsObj.optJSONArray(playerId) ?: JSONArray())
        }
        root.optJSONObject("legalMovesByPlayer")?.optJSONArray(playerId)?.let {
            out.put("legalMoves", it)
        }
        for (sharedKey in listOf("phase", "round", "trumpSuit", "currentTrick", "topDiscard", "dice", "activeSubBoard")) {
            if (root.has(sharedKey)) out.put(sharedKey, root.get(sharedKey))
        }
        return out.toString()
    }
}
