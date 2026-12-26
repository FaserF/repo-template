// SPDX-License-Identifier: MIT
package de.faserf.remotecontrol

import de.faserf.network.optFirstNonBlank
import de.faserf.network.optStringOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Structured remote input event serialized for `POST /api/v1/remote/input`. */
sealed class RemoteInputEvent(val action: String) {
    data class MouseMove(val dx: Int, val dy: Int) : RemoteInputEvent("mouse_move_delta") {
        override fun toParams(): JSONObject = JSONObject().put("dx", dx).put("dy", dy)
    }

    data class MouseClick(
        val button: String = "left",
        val xPct: Double? = null,
        val yPct: Double? = null,
        val doubleClick: Boolean = false,
    ) : RemoteInputEvent("mouse_click") {
        override fun toParams(): JSONObject = JSONObject().apply {
            put("button", button)
            put("double_click", doubleClick)
            xPct?.let { put("x_pct", it.coerceIn(0.0, 1.0)) }
            yPct?.let { put("y_pct", it.coerceIn(0.0, 1.0)) }
        }
    }

    data class MouseDrag(
        val fromXPct: Double,
        val fromYPct: Double,
        val toXPct: Double,
        val toYPct: Double,
        val button: String = "left",
        val durationMs: Long = 200L,
    ) : RemoteInputEvent("mouse_drag") {
        override fun toParams(): JSONObject = JSONObject()
            .put("from_x_pct", fromXPct.coerceIn(0.0, 1.0))
            .put("from_y_pct", fromYPct.coerceIn(0.0, 1.0))
            .put("to_x_pct", toXPct.coerceIn(0.0, 1.0))
            .put("to_y_pct", toYPct.coerceIn(0.0, 1.0))
            .put("button", button)
            .put("duration_ms", durationMs.coerceAtLeast(0L))
    }

    data class MouseScroll(val delta: Int, val horizontal: Boolean = false) : RemoteInputEvent("mouse_wheel") {
        override fun toParams(): JSONObject = JSONObject()
            .put("delta", delta)
            .put("horizontal", horizontal)
    }

    data class TapPercent(val xPct: Double, val yPct: Double) : RemoteInputEvent("ui_tap_pct") {
        override fun toParams(): JSONObject = JSONObject()
            .put("x_pct", xPct.coerceIn(0.0, 1.0))
            .put("y_pct", yPct.coerceIn(0.0, 1.0))
    }

    data class KeyPress(val key: String) : RemoteInputEvent("key_press") {
        override fun toParams(): JSONObject = JSONObject().put("key", key)
    }

    data class Shortcut(val keys: List<String>) : RemoteInputEvent("shortcut") {
        override fun toParams(): JSONObject = JSONObject().put("keys", JSONArray(keys))
    }

    data class TypeText(val text: String) : RemoteInputEvent("type_text") {
        override fun toParams(): JSONObject = JSONObject().put("text", text)
    }

    abstract fun toParams(): JSONObject

    companion object {
        fun mouseMove(dx: Int, dy: Int) = MouseMove(dx, dy)
        fun mouseClick(
            button: String = "left",
            xPct: Double? = null,
            yPct: Double? = null,
            doubleClick: Boolean = false,
        ) = MouseClick(button, xPct, yPct, doubleClick)
        fun mouseDrag(
            fromXPct: Double,
            fromYPct: Double,
            toXPct: Double,
            toYPct: Double,
            button: String = "left",
            durationMs: Long = 200L,
        ) = MouseDrag(fromXPct, fromYPct, toXPct, toYPct, button, durationMs)
        fun mouseScroll(delta: Int, horizontal: Boolean = false) = MouseScroll(delta, horizontal)
        fun tapPercent(xPct: Double, yPct: Double) = TapPercent(xPct, yPct)
        fun keyPress(key: String) = KeyPress(key)
        fun shortcut(vararg keys: String) = Shortcut(keys.toList())
        fun typeText(text: String) = TypeText(text)
    }
}

/** Typed failure hierarchy returned inside [Result] by [RemoteDeviceClient]. */
sealed class RemoteError(override val message: String, override val cause: Throwable? = null) :
    RuntimeException(message, cause) {
    class Unauthorized(
        val httpCode: Int = 401,
        message: String = "Unauthorized",
        val rawBody: String = "",
    ) : RemoteError(message)

    class ApprovalRequired(
        val httpCode: Int = 403,
        val mode: ApprovalMode? = null,
        val tier: RemoteTier? = null,
        val status: String = "",
        message: String = "Approval required",
        val rawBody: String = "",
    ) : RemoteError(message)

    class KillSwitchActive(
        val httpCode: Int = 403,
        val tier: RemoteTier? = null,
        message: String = "Kill switch active",
        val rawBody: String = "",
    ) : RemoteError(message)

    class NetworkError(message: String, cause: Throwable? = null) : RemoteError(message, cause)

    class BadResponse(
        val httpCode: Int,
        message: String,
        val rawBody: String = "",
    ) : RemoteError(message)
}

/** Maps HTTP 401/403/other error bodies into typed [RemoteError] instances. */
internal fun parseRemoteErrorResponse(code: Int, rawBody: String): RemoteError {
    val json = try {
        if (rawBody.isBlank()) JSONObject() else JSONObject(rawBody)
    } catch (_: Exception) {
        JSONObject()
    }
    val msg = json.optFirstNonBlank("error", "message", "status")
    if (code == 401) {
        return RemoteError.Unauthorized(code, msg.ifEmpty { "Unauthorized" }, rawBody)
    }
    if (code == 403) {
        val tier = RemoteTier.fromWire(json.optStringOrNull("tier"))
        val status = json.optStringOrNull("status").orEmpty()
        if (json.optBoolean("kill_switch_active", false) ||
            status.equals("KILL_SWITCH_ACTIVE", ignoreCase = true)
        ) {
            return RemoteError.KillSwitchActive(code, tier, msg.ifEmpty { "Kill switch active" }, rawBody)
        }
        val mode = when {
            json.optBoolean("telegram_approval_required", false) ||
                status.equals("TELEGRAM_APPROVAL_REQUIRED", ignoreCase = true) -> ApprovalMode.TELEGRAM_APPROVAL
            json.optBoolean("local_approval_denied", false) ||
                status.equals("LOCAL_APPROVAL_DENIED", ignoreCase = true) -> ApprovalMode.LOCAL_PROMPT
            json.optBoolean("disabled", false) ||
                status.equals("DISABLED", ignoreCase = true) -> ApprovalMode.DISABLED
            else -> ApprovalMode.fromWire(
                json.optStringOrNull("approval_mode") ?: json.optStringOrNull("mode"),
            )
        }
        if (json.optBoolean("blocked", false) ||
            mode != null ||
            status.contains("APPROVAL", ignoreCase = true) ||
            status.equals("BLOCKED", ignoreCase = true)
        ) {
            return RemoteError.ApprovalRequired(
                httpCode = code,
                mode = mode,
                tier = tier,
                status = status,
                message = msg.ifEmpty { "Approval required" },
                rawBody = rawBody,
            )
        }
    }
    return RemoteError.BadResponse(code, msg.ifEmpty { "HTTP $code" }, rawBody)
}
