package de.faserf.cast.transport

import de.faserf.cast.protocol.CastProtocol
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64

/** Decoded RFC-6455 WebSocket message emitted by [Rfc6455WebSocket]. */
sealed interface WsFrame {
    data class Text(val text: String) : WsFrame
    data class Binary(val bytes: ByteArray) : WsFrame {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Binary && bytes.contentEquals(other.bytes))
        override fun hashCode(): Int = bytes.contentHashCode()
    }
    data class Close(val code: Int = 1000, val reason: String = "") : WsFrame
}

/**
 * Minimal, dependency-free RFC-6455 server-side WebSocket connection over a [Socket].
 * Supports upgrade handshake, masked client frames, fragmentation, ping/pong, and size limits.
 */
class Rfc6455WebSocket private constructor(
    private val socket: Socket,
    private val input: BufferedInputStream,
    private val output: BufferedOutputStream,
    private val maxFrameBytes: Int,
) : Closeable {
    private val writeLock = Any()
    @Volatile
    private var closed = false

    val isClosed: Boolean get() = closed || socket.isClosed

    fun readMessage(): WsFrame? {
        var fragmentedOpcode = -1
        val buffer = ByteArrayOutputStream()

        while (!closed) {
            val first = input.read()
            if (first == -1) return null
            val second = input.read()
            if (second == -1) return null

            val fin = (first and 0x80) != 0
            val opcode = first and 0x0F
            val masked = (second and 0x80) != 0
            if (!masked) {
                sendClose(1002, "Client frames must be masked")
                return WsFrame.Close(1002, "Client frames must be masked")
            }

            val payloadLen = readPayloadLength(second and 0x7F)
            if (payloadLen > maxFrameBytes || buffer.size() + payloadLen > maxFrameBytes) {
                sendClose(1009, "Message exceeds maximum frame size")
                return WsFrame.Close(1009, "Message exceeds maximum frame size")
            }

            val maskKey = readExact(input, 4)
            val payload = readExact(input, payloadLen.toInt())
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
            }

            when (opcode) {
                OPCODE_PING -> sendRawFrame(OPCODE_PONG, payload)
                OPCODE_PONG -> Unit
                OPCODE_CLOSE -> {
                    val code = if (payload.size >= 2) ByteBuffer.wrap(payload, 0, 2).short.toInt() and 0xFFFF else 1000
                    val reason = if (payload.size > 2) payload.copyOfRange(2, payload.size).toString(Charsets.UTF_8) else ""
                    sendClose(code, reason)
                    return WsFrame.Close(code, reason)
                }
                OPCODE_TEXT, OPCODE_BINARY -> {
                    if (fin) {
                        return if (opcode == OPCODE_TEXT) WsFrame.Text(payload.toString(Charsets.UTF_8)) else WsFrame.Binary(payload)
                    }
                    fragmentedOpcode = opcode
                    buffer.reset()
                    buffer.write(payload)
                }
                OPCODE_CONTINUATION -> {
                    if (fragmentedOpcode == -1) throw IOException("Unexpected continuation frame")
                    buffer.write(payload)
                    if (fin) {
                        val assembled = buffer.toByteArray()
                        val msgOpcode = fragmentedOpcode
                        fragmentedOpcode = -1
                        buffer.reset()
                        return if (msgOpcode == OPCODE_TEXT) WsFrame.Text(assembled.toString(Charsets.UTF_8)) else WsFrame.Binary(assembled)
                    }
                }
                else -> throw IOException("Unsupported WebSocket opcode: $opcode")
            }
        }
        return null
    }

    fun sendText(text: String) {
        sendRawFrame(OPCODE_TEXT, text.toByteArray(Charsets.UTF_8))
    }

    fun sendBinary(bytes: ByteArray) {
        sendRawFrame(OPCODE_BINARY, bytes)
    }

    fun sendPing(payload: ByteArray = ByteArray(0)) {
        sendRawFrame(OPCODE_PING, payload)
    }

    fun sendClose(code: Int = 1000, reason: String = "") {
        if (closed) return
        val reasonBytes = reason.toByteArray(Charsets.UTF_8)
        val payload = ByteBuffer.allocate(2 + reasonBytes.size)
            .putShort(code.toShort())
            .put(reasonBytes)
            .array()
        try {
            sendRawFrame(OPCODE_CLOSE, payload)
        } catch (ignored: IOException) {
            // Peer already disconnected while emitting close frame.
        } finally {
            close()
        }
    }

    private fun sendRawFrame(opcode: Int, payload: ByteArray) {
        synchronized(writeLock) {
            if (closed) throw IOException("WebSocket is closed")
            output.write(0x80 or opcode)
            when {
                payload.size <= 125 -> output.write(payload.size)
                payload.size <= 65535 -> {
                    output.write(126)
                    output.write((payload.size shr 8) and 0xFF)
                    output.write(payload.size and 0xFF)
                }
                else -> {
                    output.write(127)
                    val lenBuf = ByteBuffer.allocate(8).putLong(payload.size.toLong()).array()
                    output.write(lenBuf)
                }
            }
            output.write(payload)
            output.flush()
        }
    }

    private fun readPayloadLength(initial: Int): Long = when (initial) {
        in 0..125 -> initial.toLong()
        126 -> ByteBuffer.wrap(readExact(input, 2)).short.toLong() and 0xFFFFL
        127 -> ByteBuffer.wrap(readExact(input, 8)).long.also {
            if (it < 0L) throw IOException("Negative 64-bit WebSocket payload length")
        }
        else -> throw IOException("Invalid WebSocket payload length indicator: $initial")
    }

    override fun close() {
        closed = true
        try {
            socket.close()
        } catch (ignored: IOException) {
            // Socket already closed.
        }
    }

    companion object {
        private const val OPCODE_CONTINUATION = 0x0
        private const val OPCODE_TEXT = 0x1
        private const val OPCODE_BINARY = 0x2
        private const val OPCODE_CLOSE = 0x8
        private const val OPCODE_PING = 0x9
        private const val OPCODE_PONG = 0xA
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val MAX_HEADER_BYTES = 8192

        /** Performs the RFC-6455 HTTP upgrade handshake on an accepted TCP [socket]. */
        fun upgrade(
            socket: Socket,
            expectedPath: String = CastProtocol.DEFAULT_WS_PATH,
            maxFrameBytes: Int = CastProtocol.MAX_FRAME_BYTES,
        ): Rfc6455WebSocket? {
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            val headerBlock = readHttpHeaders(input) ?: return null
            val lines = headerBlock.split("\r\n")
            if (lines.isEmpty()) return reject(output, socket, "400 Bad Request")

            val requestParts = lines[0].split(' ')
            if (requestParts.size < 2 || requestParts[0] != "GET") {
                return reject(output, socket, "405 Method Not Allowed")
            }
            val requestPath = requestParts[1].substringBefore('?')
            val normalizedExpected = if (expectedPath.startsWith('/')) expectedPath else "/$expectedPath"
            if (requestPath != normalizedExpected) {
                return reject(output, socket, "404 Not Found")
            }

            val headers = LinkedHashMap<String, String>()
            for (i in 1 until lines.size) {
                val sep = lines[i].indexOf(':')
                if (sep > 0) {
                    headers[lines[i].substring(0, sep).trim().lowercase()] = lines[i].substring(sep + 1).trim()
                }
            }
            val key = headers["sec-websocket-key"]
            val upgrade = headers["upgrade"]
            val connection = headers["connection"]
            if (key.isNullOrBlank() || !upgrade.equals("websocket", ignoreCase = true) ||
                connection?.contains("upgrade", ignoreCase = true) != true
            ) {
                return reject(output, socket, "400 Bad Request")
            }

            val acceptDigest = MessageDigest.getInstance("SHA-1")
                .digest((key + WS_GUID).toByteArray(Charsets.US_ASCII))
            val acceptValue = Base64.getEncoder().encodeToString(acceptDigest)
            val response = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: ").append(acceptValue).append("\r\n\r\n")
            }
            output.write(response.toByteArray(Charsets.US_ASCII))
            output.flush()
            return Rfc6455WebSocket(socket, input, output, maxFrameBytes)
        }

        private fun reject(output: BufferedOutputStream, socket: Socket, status: String): Rfc6455WebSocket? {
            try {
                output.write("HTTP/1.1 $status\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                output.flush()
            } catch (ignored: IOException) {
                // Ignore write error while rejecting malformed HTTP upgrade.
            } finally {
                try {
                    socket.close()
                } catch (ignored: IOException) {
                    // Socket already closed.
                }
            }
            return null
        }

        private fun readHttpHeaders(input: InputStream): String? {
            val buffer = ByteArrayOutputStream()
            var matchState = 0
            while (buffer.size() < MAX_HEADER_BYTES) {
                val b = input.read()
                if (b == -1) return null
                buffer.write(b)
                matchState = when {
                    matchState == 0 && b == '\r'.code -> 1
                    matchState == 1 && b == '\n'.code -> 2
                    matchState == 2 && b == '\r'.code -> 3
                    matchState == 3 && b == '\n'.code -> return buffer.toString(Charsets.ISO_8859_1.name())
                    b == '\r'.code -> 1
                    else -> 0
                }
            }
            return null
        }

        private fun readExact(input: InputStream, count: Int): ByteArray {
            val data = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val read = input.read(data, offset, count - offset)
                if (read == -1) throw EOFException("Unexpected EOF reading WebSocket frame")
                offset += read
            }
            return data
        }
    }
}
