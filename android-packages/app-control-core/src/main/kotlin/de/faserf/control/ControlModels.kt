// SPDX-License-Identifier: MIT
package de.faserf.control

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Standard error codes returned by [ControlDispatcher]. */
object ControlErrorCodes {
    const val INVALID_REQUEST = "INVALID_REQUEST"
    const val UNKNOWN_COMMAND = "UNKNOWN_COMMAND"
    const val INVALID_ARGS = "INVALID_ARGS"
    const val NOT_FOUND = "NOT_FOUND"
    const val UNSUPPORTED = "UNSUPPORTED"
    const val TIMEOUT = "TIMEOUT"
    const val INTERNAL_ERROR = "INTERNAL_ERROR"
}

/** Structured error payload for a failed [ControlResponse]. */
data class ControlError(
    val code: String,
    val message: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("code", code)
        .put("message", message)

    companion object {
        fun fromJson(obj: JSONObject): ControlError = ControlError(
            code = obj.optString("code", ControlErrorCodes.INTERNAL_ERROR),
            message = obj.optString("message", ""),
        )
    }
}

/** Incoming control protocol request envelope. */
data class ControlRequest(
    val id: String,
    val cmd: String,
    val args: JSONObject = JSONObject(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("cmd", cmd)
        .put("args", args)

    fun toJsonString(): String = toJson().toString()

    companion object {
        fun fromJson(obj: JSONObject): ControlRequest {
            val cmd = obj.optString("cmd", "").trim()
            if (cmd.isEmpty()) {
                throw JSONException("Missing or empty 'cmd' field")
            }
            val id = obj.optString("id", "")
            val rawArgs = obj.opt("args")
            val args = when (rawArgs) {
                null, JSONObject.NULL -> JSONObject()
                is JSONObject -> rawArgs
                else -> throw JSONException("'args' must be a JSON object")
            }
            return ControlRequest(id = id, cmd = cmd, args = args)
        }

        fun parse(raw: String): ControlRequest {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                throw JSONException("Empty control request payload")
            }
            return fromJson(JSONObject(trimmed))
        }
    }
}

/** Outgoing control protocol response envelope. */
data class ControlResponse(
    val id: String,
    val ok: Boolean,
    val data: Any? = null,
    val error: ControlError? = null,
) {
    fun toJson(): JSONObject {
        val obj = JSONObject()
            .put("id", id)
            .put("ok", ok)
        if (data != null) {
            obj.put("data", data)
        } else {
            obj.put("data", JSONObject.NULL)
        }
        if (error != null) {
            obj.put("error", error.toJson())
        } else {
            obj.put("error", JSONObject.NULL)
        }
        return obj
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        fun ok(id: String, data: Any? = null): ControlResponse =
            ControlResponse(id = id, ok = true, data = data, error = null)

        fun error(id: String, code: String, message: String): ControlResponse =
            ControlResponse(
                id = id,
                ok = false,
                data = null,
                error = ControlError(code = code, message = message),
            )

        fun fromJson(obj: JSONObject): ControlResponse {
            val id = obj.optString("id", "")
            val ok = obj.optBoolean("ok", false)
            val rawData = obj.opt("data")
            val data = if (rawData == null || rawData === JSONObject.NULL) null else rawData
            val errObj = obj.optJSONObject("error")
            val error = errObj?.let { ControlError.fromJson(it) }
            return ControlResponse(id = id, ok = ok, data = data, error = error)
        }

        fun parse(raw: String): ControlResponse = fromJson(JSONObject(raw.trim()))
    }
}

/** Utility for normalizing JSON values across [JSONObject] and [JSONArray]. */
internal fun toJsonValue(value: Any?): Any = when (value) {
    null -> JSONObject.NULL
    is JSONObject, is JSONArray, is String, is Number, is Boolean -> value
    is Map<*, *> -> JSONObject().apply {
        for ((k, v) in value) {
            if (k != null) put(k.toString(), toJsonValue(v))
        }
    }
    is Iterable<*> -> JSONArray().apply {
        for (item in value) put(toJsonValue(item))
    }
    else -> value.toString()
}
