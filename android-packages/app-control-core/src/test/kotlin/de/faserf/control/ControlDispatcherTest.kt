// SPDX-License-Identifier: MIT
package de.faserf.control

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlDispatcherTest {
    private class FakeTarget : ControlTarget {
        override val registry: ControlRegistry = ControlRegistry(
            appName = "TestApp",
            appVersion = "1.2.3",
            platform = "desktop",
        )
            .registerRoute(RouteSpec("home", "Home"))
            .registerRoute(RouteSpec("settings", "Settings", listOf("audio", "theme")))
            .registerSetting(SettingSpec("theme", "string", "dark"))
            .registerSetting(SettingSpec("volume", "int", 50))
            .registerAction(ActionSpec("music.play", "Play track"))

        val navStack = mutableListOf("home")
        val settings = mutableMapOf<String, Any?>("theme" to "dark", "volume" to 50)
        var statePollCount = 0
        var lastActionId: String? = null
        var lastActionArgs: JSONObject? = null

        override fun navigate(route: String, sub: String?): JSONObject {
            if (!registry.hasRoute(route)) {
                throw NoSuchElementException("Unknown route: $route")
            }
            val full = if (sub != null) "$route/$sub" else route
            navStack.add(full)
            return JSONObject().put("route", route).put("sub", sub ?: JSONObject.NULL)
        }

        override fun back(): JSONObject {
            if (navStack.size > 1) navStack.removeAt(navStack.lastIndex)
            return JSONObject().put("current", navStack.last())
        }

        override fun getSetting(key: String): Any? {
            if (!settings.containsKey(key)) throw NoSuchElementException("Unknown setting: $key")
            return settings[key]
        }

        override fun setSetting(key: String, value: Any?): Any? {
            if (!settings.containsKey(key)) throw NoSuchElementException("Unknown setting: $key")
            settings[key] = value
            return value
        }

        override fun resetSetting(key: String?): JSONObject {
            if (key == null) {
                settings["theme"] = "dark"
                settings["volume"] = 50
                return JSONObject().put("reset", "all")
            }
            settings[key] = if (key == "volume") 50 else "dark"
            return JSONObject().put("reset", key)
        }

        override fun invokeAction(id: String, args: JSONObject): JSONObject {
            if (!registry.hasAction(id)) throw NoSuchElementException("Unknown action: $id")
            lastActionId = id
            lastActionArgs = args
            return JSONObject().put("invoked", id).put("count", args.length())
        }

        override fun state(scope: String): JSONObject {
            statePollCount++
            return JSONObject()
                .put("scope", scope)
                .put("route", navStack.last())
                .put(
                    "player",
                    JSONObject()
                        .put("playing", statePollCount >= 3)
                        .put("queue", JSONArray().put(JSONObject().put("title", "Track A"))),
                )
        }

        override fun snapshot(path: String?): JSONObject =
            JSONObject().put("path", path ?: "/tmp/snap.png").put("captured", true)

        override fun logs(tail: Int, level: String?): JSONObject =
            JSONObject()
                .put("tail", tail)
                .put("level", level ?: "INFO")
                .put("lines", JSONArray().put("line-1").put("line-2"))
    }

    @Test
    fun handlesAllCoreCommands() {
        var now = 1000L
        val target = FakeTarget()
        val dispatcher = ControlDispatcher(
            target = target,
            clockMs = { now },
            sleeper = { dt -> now += dt },
            pollIntervalMs = 25L,
        )

        val ping = dispatcher.dispatch(ControlRequest("1", "ping"))
        assertTrue(ping.ok)
        assertEquals(1000L, (ping.data as JSONObject).getLong("timestampMs"))

        val version = dispatcher.dispatch(ControlRequest("2", "version"))
        assertEquals("TestApp", (version.data as JSONObject).getString("appName"))

        val routes = dispatcher.dispatch(ControlRequest("3", "routes.list"))
        assertEquals(2, (routes.data as JSONObject).getJSONArray("routes").length())

        val nav = dispatcher.dispatch(
            ControlRequest("4", "navigate", JSONObject().put("route", "settings").put("sub", "audio")),
        )
        assertTrue(nav.ok)
        assertEquals("settings/audio", target.navStack.last())

        val back = dispatcher.dispatch(ControlRequest("5", "back"))
        assertEquals("home", (back.data as JSONObject).getString("current"))

        val listSettings = dispatcher.dispatch(ControlRequest("6", "settings.list"))
        assertEquals(2, (listSettings.data as JSONObject).getJSONArray("settings").length())

        val set = dispatcher.dispatch(
            ControlRequest("7", "settings.set", JSONObject().put("key", "theme").put("value", "oled")),
        )
        assertEquals("oled", (set.data as JSONObject).getString("value"))

        val get = dispatcher.dispatch(ControlRequest("8", "settings.get", JSONObject().put("key", "theme")))
        assertEquals("oled", (get.data as JSONObject).getString("value"))

        val reset = dispatcher.dispatch(ControlRequest("9", "settings.reset", JSONObject().put("key", "theme")))
        assertEquals("theme", (reset.data as JSONObject).getString("reset"))
        assertEquals("dark", target.settings["theme"])

        val actions = dispatcher.dispatch(ControlRequest("10", "actions.list"))
        assertEquals(1, (actions.data as JSONObject).getJSONArray("actions").length())

        val action = dispatcher.dispatch(
            ControlRequest(
                "11",
                "action",
                JSONObject().put("id", "music.play").put("args", JSONObject().put("track", "t1")),
            ),
        )
        assertTrue(action.ok)
        assertEquals("music.play", target.lastActionId)

        val state = dispatcher.dispatch(ControlRequest("12", "state", JSONObject().put("scope", "player")))
        assertEquals("player", (state.data as JSONObject).getString("scope"))

        val snap = dispatcher.dispatch(ControlRequest("13", "snapshot", JSONObject().put("path", "out.png")))
        assertEquals("out.png", (snap.data as JSONObject).getString("path"))

        val logs = dispatcher.dispatch(
            ControlRequest("14", "logs", JSONObject().put("tail", 50).put("level", "WARN")),
        )
        assertEquals(50, (logs.data as JSONObject).getInt("tail"))
        assertEquals("WARN", (logs.data as JSONObject).getString("level"))
    }

    @Test
    fun waitPollsUntilConditionMatchesAndTimesOutWhenUnmet() {
        var now = 0L
        val target = FakeTarget()
        val dispatcher = ControlDispatcher(
            target = target,
            clockMs = { now },
            sleeper = { dt -> now += dt },
            pollIntervalMs = 20L,
        )

        val matched = dispatcher.dispatch(
            ControlRequest(
                "w1",
                "wait",
                JSONObject()
                    .put("scope", "player")
                    .put("path", "player.playing")
                    .put("equals", true)
                    .put("timeoutMs", 200),
            ),
        )
        assertTrue(matched.ok)
        assertTrue((matched.data as JSONObject).getBoolean("matched"))
        assertEquals(3, target.statePollCount)

        val timedOut = dispatcher.dispatch(
            ControlRequest(
                "w2",
                "wait",
                JSONObject()
                    .put("scope", "player")
                    .put("path", "player.queue.0.title")
                    .put("equals", "Nonexistent")
                    .put("timeoutMs", 60),
            ),
        )
        assertFalse(timedOut.ok)
        assertEquals(ControlErrorCodes.TIMEOUT, timedOut.error?.code)
    }

    @Test
    fun resolveJsonPathHandlesNestedObjectsAndArrays() {
        val root = JSONObject()
            .put("a", JSONObject().put("b", JSONArray().put(JSONObject().put("c", 42))))
        assertEquals(42, ControlDispatcher.resolveJsonPath(root, "a.b.0.c"))
        assertNull(ControlDispatcher.resolveJsonPath(root, "a.b.9.c"))
        assertNull(ControlDispatcher.resolveJsonPath(root, "a.missing"))
    }

    @Test
    fun dispatchRawMapsErrorsCleanly() {
        val dispatcher = ControlDispatcher(FakeTarget())

        val badJson = ControlResponse.parse(dispatcher.dispatchRaw("{not json"))
        assertFalse(badJson.ok)
        assertEquals(ControlErrorCodes.INVALID_REQUEST, badJson.error?.code)

        val unknownCmd = ControlResponse.parse(dispatcher.dispatchRaw("""{"id":"x","cmd":"nope"}"""))
        assertFalse(unknownCmd.ok)
        assertEquals(ControlErrorCodes.UNKNOWN_COMMAND, unknownCmd.error?.code)

        val missingArg = ControlResponse.parse(dispatcher.dispatchRaw("""{"id":"y","cmd":"navigate"}"""))
        assertFalse(missingArg.ok)
        assertEquals(ControlErrorCodes.INVALID_ARGS, missingArg.error?.code)

        val notFound = ControlResponse.parse(
            dispatcher.dispatchRaw("""{"id":"z","cmd":"navigate","args":{"route":"ghost"}}"""),
        )
        assertFalse(notFound.ok)
        assertEquals(ControlErrorCodes.NOT_FOUND, notFound.error?.code)
    }
}
