// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-instance coordinator & authenticated loopback IPC bridge.
 *
 * Ensures secondary launches (from `smarthome-launcher://` protocol URIs, Toast activation
 * arguments, or double-clicked media files) forward their arguments to the running instance
 * and exit cleanly instead of spawning duplicate windows.
 */
class WindowsSingleInstanceIpc(
    private val dataDir: Path,
    private val appKey: String = "faserf-desktop",
    private val onForwardArgs: (List<String>) -> Unit = {},
) : Closeable {
    private val portFile: Path = dataDir.resolve("$appKey.instance.json")
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null
    @Volatile private var authToken: String = ""

    /**
     * Attempts to become the primary instance.
     * - Returns `true` if this process acquired ownership and started the loopback listener.
     * - Returns `false` if another live instance accepted the forwarded [args].
     */
    fun acquireOrForward(args: List<String>): Boolean {
        if (tryForwardToExisting(args)) return false
        return startPrimaryListener()
    }

    /** Forwards [args] to an already-running primary instance if one is reachable. */
    fun tryForwardToExisting(args: List<String>): Boolean {
        if (!Files.isRegularFile(portFile)) return false
        val meta = runCatching { JSONObject(Files.readString(portFile, Charsets.UTF_8)) }.getOrNull() ?: return false
        val port = meta.optInt("port", 0)
        val token = meta.optString("token", "")
        if (port !in 1..65535 || token.isBlank()) return false
        return runCatching {
            Socket().use { socket ->
                socket.soTimeout = 1500
                socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 800)
                val payload = JSONObject()
                    .put("token", token)
                    .put("args", JSONArray(args))
                    .toString() + "\n"
                socket.getOutputStream().write(payload.toByteArray(Charsets.UTF_8))
                socket.getOutputStream().flush()
                val reply = socket.getInputStream().bufferedReader(Charsets.UTF_8).readLine().orEmpty()
                reply == "OK"
            }
        }.getOrDefault(false)
    }

    private fun startPrimaryListener(): Boolean {
        runCatching { Files.createDirectories(dataDir) }
        val server = runCatching {
            ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        }.getOrNull() ?: return true
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        authToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        serverSocket = server
        running.set(true)

        val meta = JSONObject()
            .put("port", server.localPort)
            .put("token", authToken)
            .put("pid", ProcessHandle.current().pid())
        runCatching { Files.writeString(portFile, meta.toString(), Charsets.UTF_8) }

        val thread = Thread({
            while (running.get() && !server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: continue
                handleClient(client)
            }
        }, "faserf-single-instance-ipc").apply { isDaemon = true }
        acceptThread = thread
        thread.start()
        return true
    }

    private fun handleClient(socket: Socket) {
        runCatching {
            socket.use { s ->
                s.soTimeout = 2000
                val line = s.getInputStream().bufferedReader(Charsets.UTF_8).readLine().orEmpty()
                val req = JSONObject(line)
                if (req.optString("token") != authToken) {
                    s.getOutputStream().write("DENIED\n".toByteArray(Charsets.UTF_8))
                    return@use
                }
                val arr = req.optJSONArray("args") ?: JSONArray()
                val forwarded = buildList {
                    for (i in 0 until arr.length()) {
                        add(arr.optString(i))
                    }
                }
                s.getOutputStream().write("OK\n".toByteArray(Charsets.UTF_8))
                s.getOutputStream().flush()
                onForwardArgs(forwarded)
            }
        }
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        if (authToken.isNotBlank()) {
            runCatching {
                if (Files.isRegularFile(portFile)) {
                    val meta = JSONObject(Files.readString(portFile, Charsets.UTF_8))
                    if (meta.optString("token") == authToken) Files.deleteIfExists(portFile)
                }
            }
        }
    }
}
