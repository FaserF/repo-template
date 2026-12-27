// SPDX-License-Identifier: MIT
package de.faserf.mesh.couch

import org.json.JSONArray
import org.json.JSONObject

enum class CouchRole(val wire: String) {
    HOST_STAGE("host_stage"),
    VIP_CONTROLLER("vip_controller"),
    PLAYER_SEAT("player_seat"),
    SPECTATOR("spectator"),
    ;

    val canControlVip: Boolean get() = this == HOST_STAGE || this == VIP_CONTROLLER
    val canSubmitSeatMove: Boolean get() = this != SPECTATOR

    companion object {
        fun fromWire(raw: String?): CouchRole =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: SPECTATOR
    }
}

enum class CouchInteractionMode(val wire: String) {
    PRIVATE_HAND_OR_MOVE("private_hand_or_move"),
    VIP_REMOTE_AND_SPECTATOR("vip_remote_and_spectator"),
    ;

    companion object {
        fun fromWire(raw: String?): CouchInteractionMode =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: VIP_REMOTE_AND_SPECTATOR
    }
}

data class CouchSeatInfo(
    val seatId: String,
    val displayName: String,
    val role: CouchRole = CouchRole.PLAYER_SEAT,
    val connected: Boolean = true,
    val avatarColor: String = "#7C3AED",
    val emoji: String = "🎮",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("seatId", seatId)
        .put("displayName", displayName)
        .put("role", role.wire)
        .put("connected", connected)
        .put("avatarColor", avatarColor)
        .put("emoji", emoji)

    companion object {
        fun fromJson(obj: JSONObject): CouchSeatInfo = CouchSeatInfo(
            seatId = obj.optString("seatId"),
            displayName = obj.optString("displayName"),
            role = CouchRole.fromWire(obj.optString("role")),
            connected = obj.optBoolean("connected", true),
            avatarColor = obj.optString("avatarColor", "#7C3AED"),
            emoji = obj.optString("emoji", "🎮"),
        )
    }
}

data class CouchJoinBundle(
    val roomCode: String,
    val webControllerUrl: String,
    val nativeAppDeepLink: String,
    val latestAndroidApkUrl: String,
    val expiresEpochSec: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("roomCode", roomCode)
        .put("webControllerUrl", webControllerUrl)
        .put("nativeAppDeepLink", nativeAppDeepLink)
        .put("latestAndroidApkUrl", latestAndroidApkUrl)
        .put("expiresEpochSec", expiresEpochSec)

    companion object {
        fun fromJson(obj: JSONObject): CouchJoinBundle = CouchJoinBundle(
            roomCode = obj.optString("roomCode"),
            webControllerUrl = obj.optString("webControllerUrl"),
            nativeAppDeepLink = obj.optString("nativeAppDeepLink"),
            latestAndroidApkUrl = obj.optString("latestAndroidApkUrl"),
            expiresEpochSec = obj.optLong("expiresEpochSec", 0L),
        )
    }
}

data class CouchRoomEnvelope(
    val roomCode: String,
    val gameId: String,
    val interactionMode: CouchInteractionMode,
    val seats: List<CouchSeatInfo>,
    val joinBundle: CouchJoinBundle,
    val publicStateJson: String = "{}",
    val privateSeatStateJson: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("roomCode", roomCode)
        .put("gameId", gameId)
        .put("interactionMode", interactionMode.wire)
        .put("seats", JSONArray(seats.map { it.toJson() }))
        .put("joinBundle", joinBundle.toJson())
        .put("publicStateJson", publicStateJson)
        .apply { if (privateSeatStateJson != null) put("privateSeatStateJson", privateSeatStateJson) }
}

data class CouchActionPayload(
    val roomCode: String,
    val seatId: String,
    val actionType: String,
    val payloadJson: String = "{}",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("roomCode", roomCode)
        .put("seatId", seatId)
        .put("actionType", actionType)
        .put("payload", runCatching { JSONObject(payloadJson) }.getOrDefault(JSONObject()))
}
