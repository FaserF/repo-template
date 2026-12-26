// SPDX-License-Identifier: MIT
package de.faserf.desktop.remote

import org.json.JSONArray
import org.json.JSONObject
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.ByteArrayOutputStream
import java.util.Base64
import javax.imageio.ImageIO

/**
 * Pure-JDK AWT helpers for screenshot, input automation, and clipboard with headless guards.
 */
internal object RemoteAwtHelper {
    private fun isHeadless(): Boolean = runCatching { GraphicsEnvironment.isHeadless() }.getOrDefault(true)

    fun captureScreenshot(format: String): RemoteToolResult {
        val normalized = if (format.equals("jpeg", true) || format.equals("jpg", true)) "jpeg" else "png"
        if (isHeadless()) {
            return RemoteToolResult.failure("headless_environment_unavailable")
        }
        return runCatching {
            val bounds: Rectangle = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .defaultScreenDevice.defaultConfiguration.bounds
            val image = Robot().createScreenCapture(bounds)
            val baos = ByteArrayOutputStream()
            ImageIO.write(image, if (normalized == "jpeg") "jpg" else "png", baos)
            val encoded = Base64.getEncoder().encodeToString(baos.toByteArray())
            RemoteToolResult.success(
                JSONObject()
                    .put("format", normalized)
                    .put("width", image.width)
                    .put("height", image.height)
                    .put("dataBase64", encoded),
            )
        }.getOrElse { ex ->
            RemoteToolResult.failure("screenshot_failed: ${ex.message ?: ex::class.java.simpleName}")
        }
    }

    fun getClipboard(): RemoteToolResult {
        if (isHeadless()) return RemoteToolResult.failure("headless_environment_unavailable")
        return runCatching {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            val text = if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                clipboard.getData(DataFlavor.stringFlavor) as? String ?: ""
            } else {
                ""
            }
            RemoteToolResult.success(JSONObject().put("action", "get").put("text", text))
        }.getOrElse { ex ->
            RemoteToolResult.failure("clipboard_get_failed: ${ex.message ?: ex::class.java.simpleName}")
        }
    }

    fun setClipboard(text: String): RemoteToolResult {
        if (isHeadless()) return RemoteToolResult.failure("headless_environment_unavailable")
        return runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
            RemoteToolResult.success(JSONObject().put("action", "set").put("length", text.length))
        }.getOrElse { ex ->
            RemoteToolResult.failure("clipboard_set_failed: ${ex.message ?: ex::class.java.simpleName}")
        }
    }

    fun performInput(kind: String, args: JSONObject): RemoteToolResult {
        if (isHeadless()) return RemoteToolResult.failure("headless_environment_unavailable")
        return runCatching {
            val robot = Robot()
            when (kind) {
                "click" -> {
                    val x = args.optInt("x", 0)
                    val y = args.optInt("y", 0)
                    val mask = buttonMask(args.optString("button", "left"))
                    val clicks = args.optInt("clicks", 1).coerceIn(1, 5)
                    robot.mouseMove(x, y)
                    repeat(clicks) {
                        robot.mousePress(mask)
                        robot.mouseRelease(mask)
                    }
                    RemoteToolResult.success(JSONObject().put("kind", kind).put("x", x).put("y", y).put("clicks", clicks))
                }
                "move" -> {
                    val x = args.optInt("x", 0)
                    val y = args.optInt("y", 0)
                    robot.mouseMove(x, y)
                    RemoteToolResult.success(JSONObject().put("kind", kind).put("x", x).put("y", y))
                }
                "drag" -> {
                    val x = args.optInt("x", 0)
                    val y = args.optInt("y", 0)
                    val toX = args.optInt("toX", args.optInt("to_x", x))
                    val toY = args.optInt("toY", args.optInt("to_y", y))
                    val mask = buttonMask(args.optString("button", "left"))
                    robot.mouseMove(x, y)
                    robot.mousePress(mask)
                    robot.mouseMove(toX, toY)
                    robot.mouseRelease(mask)
                    RemoteToolResult.success(
                        JSONObject().put("kind", kind).put("x", x).put("y", y).put("toX", toX).put("toY", toY),
                    )
                }
                "scroll" -> {
                    val deltaY = args.optInt("deltaY", args.optInt("delta_y", 0))
                    robot.mouseWheel(deltaY)
                    RemoteToolResult.success(JSONObject().put("kind", kind).put("deltaY", deltaY))
                }
                "type" -> {
                    val text = args.optString("text", "")
                    typeText(robot, text)
                    RemoteToolResult.success(JSONObject().put("kind", kind).put("length", text.length))
                }
                "key" -> {
                    val keyName = args.optString("key", "")
                    val code = resolveKeyCode(keyName) ?: return RemoteToolResult.failure("unknown_key: $keyName")
                    robot.keyPress(code)
                    robot.keyRelease(code)
                    RemoteToolResult.success(JSONObject().put("kind", kind).put("key", keyName))
                }
                "shortcut" -> {
                    val arr = args.optJSONArray("keys") ?: JSONArray()
                    val codes = buildList {
                        for (i in 0 until arr.length()) {
                            val name = arr.optString(i, "")
                            val code = resolveKeyCode(name) ?: return RemoteToolResult.failure("unknown_key: $name")
                            add(code)
                        }
                    }
                    if (codes.isEmpty()) return RemoteToolResult.failure("empty_shortcut")
                    codes.forEach { robot.keyPress(it) }
                    codes.asReversed().forEach { robot.keyRelease(it) }
                    RemoteToolResult.success(JSONObject().put("kind", kind).put("keys", arr))
                }
                else -> RemoteToolResult.failure("unsupported_input_kind: $kind")
            }
        }.getOrElse { ex ->
            RemoteToolResult.failure("input_failed: ${ex.message ?: ex::class.java.simpleName}")
        }
    }

    private fun typeText(robot: Robot, text: String) {
        for (ch in text) {
            val upper = ch.isUpperCase()
            val code = KeyEvent.getExtendedKeyCodeForChar(ch.code)
            if (code == KeyEvent.VK_UNDEFINED) continue
            if (upper) robot.keyPress(KeyEvent.VK_SHIFT)
            robot.keyPress(code)
            robot.keyRelease(code)
            if (upper) robot.keyRelease(KeyEvent.VK_SHIFT)
        }
    }

    private fun buttonMask(button: String): Int = when (button.lowercase()) {
        "right" -> InputEvent.BUTTON3_DOWN_MASK
        "middle" -> InputEvent.BUTTON2_DOWN_MASK
        else -> InputEvent.BUTTON1_DOWN_MASK
    }

    internal fun resolveKeyCode(raw: String): Int? {
        val key = raw.trim().lowercase()
        return when (key) {
            "enter", "return" -> KeyEvent.VK_ENTER
            "tab" -> KeyEvent.VK_TAB
            "esc", "escape" -> KeyEvent.VK_ESCAPE
            "backspace" -> KeyEvent.VK_BACK_SPACE
            "delete", "del" -> KeyEvent.VK_DELETE
            "space" -> KeyEvent.VK_SPACE
            "up" -> KeyEvent.VK_UP
            "down" -> KeyEvent.VK_DOWN
            "left" -> KeyEvent.VK_LEFT
            "right" -> KeyEvent.VK_RIGHT
            "home" -> KeyEvent.VK_HOME
            "end" -> KeyEvent.VK_END
            "pageup", "pgup" -> KeyEvent.VK_PAGE_UP
            "pagedown", "pgdn" -> KeyEvent.VK_PAGE_DOWN
            "ctrl", "control" -> KeyEvent.VK_CONTROL
            "alt" -> KeyEvent.VK_ALT
            "shift" -> KeyEvent.VK_SHIFT
            "win", "meta", "super" -> KeyEvent.VK_META
            "f1" -> KeyEvent.VK_F1
            "f2" -> KeyEvent.VK_F2
            "f3" -> KeyEvent.VK_F3
            "f4" -> KeyEvent.VK_F4
            "f5" -> KeyEvent.VK_F5
            "f6" -> KeyEvent.VK_F6
            "f7" -> KeyEvent.VK_F7
            "f8" -> KeyEvent.VK_F8
            "f9" -> KeyEvent.VK_F9
            "f10" -> KeyEvent.VK_F10
            "f11" -> KeyEvent.VK_F11
            "f12" -> KeyEvent.VK_F12
            else -> if (key.length == 1) {
                val code = KeyEvent.getExtendedKeyCodeForChar(key[0].code)
                if (code == KeyEvent.VK_UNDEFINED) null else code
            } else {
                null
            }
        }
    }
}
