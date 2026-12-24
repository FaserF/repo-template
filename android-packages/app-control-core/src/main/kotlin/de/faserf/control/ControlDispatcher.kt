// SPDX-License-Identifier: MIT
package de.faserf.control

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Routes incoming [ControlRequest] commands to a [ControlTarget] and formats
 * uniform [ControlResponse] envelopes.
 */
class ControlDispatcher(
    private val target: ControlTarget,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val sleeper: (Long) -> Unit = Thread::sleep,
    private val pollIntervalMs: Long = 50L,
) {
    /** Parses [rawJson], dispatches it, and returns the serialized JSON response. */
    fun dispatchRaw(rawJson: String): String {
        val request = try {
            ControlRequest.parse(rawJson)
        } catch (ex: JSONException) {
            return ControlResponse.error(
                id = "",
                code = ControlErrorCodes.INVALID_REQUEST,
                message = ex.message ?: "Malformed JSON request",
            ).toJsonString()
        }
        return dispatch(request).toJsonString()
    }

    /** Dispatches a parsed [request] and never throws unhandled runtime exceptions. */
    fun dispatch(request: ControlRequest): ControlResponse {
        return try {
            when (request.cmd) {
                "ping" -> handlePing(request)
                "version" -> ControlResponse.ok(request.id, target.versionInfo())
                "manifest" -> ControlResponse.ok(request.id, target.registry.manifestJson())
                "routes.list" -> ControlResponse.ok(
                    request.id,
                    JSONObject().put("routes", target.registry.routesJson()),
                )
                "navigate" -> handleNavigate(request)
                "back" -> ControlResponse.ok(request.id, target.back())
                "settings.list" -> ControlResponse.ok(
                    request.id,
                    JSONObject().put("settings", target.registry.settingsJson()),
                )
                "settings.get" -> handleSettingsGet(request)
                "settings.set" -> handleSettingsSet(request)
                "settings.reset" -> handleSettingsReset(request)
                "actions.list" -> ControlResponse.ok(
                    request.id,
                    JSONObject().put("actions", target.registry.actionsJson()),
                )
                "action" -> handleAction(request)
                "state" -> handleState(request)
                "wait" -> handleWait(request)
                "snapshot" -> handleSnapshot(request)
                "logs" -> handleLogs(request)
                else -> ControlResponse.error(
                    id = request.id,
                    code = ControlErrorCodes.UNKNOWN_COMMAND,
                    message = "Unknown command: ${request.cmd}",
                )
            }
        } catch (ex: IllegalArgumentException) {
            ControlResponse.error(request.id, ControlErrorCodes.INVALID_ARGS, ex.message ?: "Invalid arguments")
        } catch (ex: NoSuchElementException) {
            ControlResponse.error(request.id, ControlErrorCodes.NOT_FOUND, ex.message ?: "Resource not found")
        } catch (ex: UnsupportedOperationException) {
            ControlResponse.error(request.id, ControlErrorCodes.UNSUPPORTED, ex.message ?: "Unsupported operation")
        } catch (ex: Exception) {
            ControlResponse.error(
                request.id,
                ControlErrorCodes.INTERNAL_ERROR,
                ex.message ?: ex.javaClass.simpleName,
            )
        }
    }

    private fun handlePing(request: ControlRequest): ControlResponse =
        ControlResponse.ok(
            request.id,
            JSONObject()
                .put("pong", true)
                .put("timestampMs", clockMs()),
        )

    private fun handleNavigate(request: ControlRequest): ControlResponse {
        val route = requireNonBlankArg(request.args, "route")
        val sub = optionalNonBlankArg(request.args, "sub")
        return ControlResponse.ok(request.id, target.navigate(route, sub))
    }

    private fun handleSettingsGet(request: ControlRequest): ControlResponse {
        val key = requireNonBlankArg(request.args, "key")
        val value = target.getSetting(key)
        return ControlResponse.ok(
            request.id,
            JSONObject().put("key", key).put("value", toJsonValue(value)),
        )
    }

    private fun handleSettingsSet(request: ControlRequest): ControlResponse {
        val key = requireNonBlankArg(request.args, "key")
        if (!request.args.has("value")) {
            throw IllegalArgumentException("Missing required argument 'value'")
        }
        val rawValue = request.args.opt("value")
        val value = if (rawValue === JSONObject.NULL) null else rawValue
        val updated = target.setSetting(key, value)
        return ControlResponse.ok(
            request.id,
            JSONObject().put("key", key).put("value", toJsonValue(updated)),
        )
    }

    private fun handleSettingsReset(request: ControlRequest): ControlResponse {
        val key = optionalNonBlankArg(request.args, "key")
        return ControlResponse.ok(request.id, target.resetSetting(key))
    }

    private fun handleAction(request: ControlRequest): ControlResponse {
        val id = requireNonBlankArg(request.args, "id")
        val rawArgs = request.args.opt("args")
        val actionArgs = when (rawArgs) {
            null, JSONObject.NULL -> JSONObject()
            is JSONObject -> rawArgs
            else -> throw IllegalArgumentException("'args' must be a JSON object")
        }
        return ControlResponse.ok(request.id, target.invokeAction(id, actionArgs))
    }

    private fun handleState(request: ControlRequest): ControlResponse {
        val scope = optionalNonBlankArg(request.args, "scope") ?: "all"
        return ControlResponse.ok(request.id, target.state(scope))
    }

    private fun handleWait(request: ControlRequest): ControlResponse {
        val scope = optionalNonBlankArg(request.args, "scope") ?: "all"
        val path = requireNonBlankArg(request.args, "path")
        if (!request.args.has("equals")) {
            throw IllegalArgumentException("Missing required argument 'equals'")
        }
        val expectedRaw = request.args.opt("equals")
        val expected = if (expectedRaw === JSONObject.NULL) null else expectedRaw
        val timeoutMs = request.args.optLong("timeoutMs", DEFAULT_WAIT_TIMEOUT_MS)
        if (timeoutMs < 0L) {
            throw IllegalArgumentException("'timeoutMs' must be >= 0")
        }

        val startMs = clockMs()
        val deadlineMs = startMs + timeoutMs
        var lastValue: Any? = null
        while (true) {
            val stateObj = target.state(scope)
            lastValue = resolveJsonPath(stateObj, path)
            if (jsonValuesEqual(lastValue, expected)) {
                return ControlResponse.ok(
                    request.id,
                    JSONObject()
                        .put("matched", true)
                        .put("elapsedMs", (clockMs() - startMs).coerceAtLeast(0L))
                        .put("value", toJsonValue(lastValue)),
                )
            }
            val now = clockMs()
            if (now >= deadlineMs) {
                return ControlResponse.error(
                    id = request.id,
                    code = ControlErrorCodes.TIMEOUT,
                    message = "Timed out after ${timeoutMs}ms waiting for $scope.$path == $expected (last=$lastValue)",
                )
            }
            val remaining = deadlineMs - now
            sleeper(minOf(pollIntervalMs, remaining).coerceAtLeast(1L))
        }
    }

    private fun handleSnapshot(request: ControlRequest): ControlResponse {
        val path = optionalNonBlankArg(request.args, "path")
        return ControlResponse.ok(request.id, target.snapshot(path))
    }

    private fun handleLogs(request: ControlRequest): ControlResponse {
        val tail = request.args.optInt("tail", DEFAULT_LOG_TAIL)
        if (tail <= 0) {
            throw IllegalArgumentException("'tail' must be > 0")
        }
        val level = optionalNonBlankArg(request.args, "level")
        return ControlResponse.ok(request.id, target.logs(tail, level))
    }

    companion object {
        private const val DEFAULT_WAIT_TIMEOUT_MS = 5_000L
        private const val DEFAULT_LOG_TAIL = 100

        /** Resolves a dot-separated [path] (e.g. `player.queue.0.title` or `settings.theme.mode`) against [root]. */
        fun resolveJsonPath(root: Any?, path: String): Any? {
            if (path.isBlank()) return root
            val segments = path.split(".")
            var current: Any? = root
            var i = 0
            while (i < segments.size) {
                val segment = segments[i]
                when (current) {
                    is JSONObject -> {
                        if (current.has(segment)) {
                            val v = current.opt(segment)
                            current = if (v === JSONObject.NULL) null else v
                            i++
                        } else {
                            val remainder = segments.subList(i, segments.size).joinToString(".")
                            if (current.has(remainder)) {
                                val v = current.opt(remainder)
                                return if (v === JSONObject.NULL) null else v
                            }
                            return null
                        }
                    }
                    is JSONArray -> {
                        val idx = segment.toIntOrNull() ?: return null
                        if (idx < 0 || idx >= current.length()) return null
                        val v = current.opt(idx)
                        current = if (v === JSONObject.NULL) null else v
                        i++
                    }
                    else -> return null
                }
            }
            return current
        }

        internal fun jsonValuesEqual(actual: Any?, expected: Any?): Boolean {
            if (actual === expected) return true
            if (actual == null || expected == null) return false
            if (actual is Number && expected is Number) {
                return actual.toDouble() == expected.toDouble()
            }
            if (actual is JSONObject && expected is JSONObject) {
                return actual.similar(expected)
            }
            if (actual is JSONArray && expected is JSONArray) {
                return actual.similar(expected)
            }
            return actual == expected
        }

        private fun requireNonBlankArg(args: JSONObject, name: String): String {
            val value = optionalNonBlankArg(args, name)
            if (value == null) {
                throw IllegalArgumentException("Missing required argument '$name'")
            }
            return value
        }

        private fun optionalNonBlankArg(args: JSONObject, name: String): String? {
            if (!args.has(name) || args.isNull(name)) return null
            val value = args.optString(name, "").trim()
            return value.ifEmpty { null }
        }
    }
}
