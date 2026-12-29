// SPDX-License-Identifier: MIT
package de.faserf.cast.receivers

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Shared binary framing protocol for `/ws/cast` phone-to-TV H.264 video + PCM16 audio streaming.
 * Wire layout (big-endian, 13-byte header):
 *   - 4 bytes: magic `"CFST"` (`0x43, 0x46, 0x53, 0x54`)
 *   - 1 byte:  kind (`0x01` = H.264 video NAL unit, `0x02` = PCM16 stereo 48kHz audio frame, `0x03` = stop)
 *   - 8 bytes: presentation timestamp in microseconds (`Long`)
 *   - N bytes: raw frame payload
 *
 * Also supports legacy raw payloads (without magic header) gracefully so existing Android
 * `PhoneScreenAudioCaptureService` senders remain 100% compatible.
 */
object WsCastFrameProtocol {
    const val MAGIC_BYTES_INT = 0x43465354 // "CFST"
    const val KIND_VIDEO_H264: Byte = 0x01
    const val KIND_AUDIO_PCM16: Byte = 0x02
    const val KIND_STOP: Byte = 0x03
    const val HEADER_SIZE = 13

    data class Frame(
        val isAudio: Boolean,
        val isStop: Boolean,
        val timestampUs: Long,
        val payload: ByteArray,
    )

    fun encode(isAudio: Boolean, timestampUs: Long, payload: ByteArray, isStop: Boolean = false): ByteArray {
        val kind = when {
            isStop -> KIND_STOP
            isAudio -> KIND_AUDIO_PCM16
            else -> KIND_VIDEO_H264
        }
        val buf = ByteBuffer.allocate(HEADER_SIZE + payload.size).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(MAGIC_BYTES_INT)
        buf.put(kind)
        buf.putLong(timestampUs)
        buf.put(payload)
        return buf.array()
    }

    fun decode(raw: ByteArray): Frame {
        if (raw.size >= HEADER_SIZE) {
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
            if (bb.getInt(0) == MAGIC_BYTES_INT) {
                val kind = bb.get(4)
                val ts = bb.getLong(5)
                val payload = raw.copyOfRange(HEADER_SIZE, raw.size)
                return Frame(
                    isAudio = kind == KIND_AUDIO_PCM16,
                    isStop = kind == KIND_STOP,
                    timestampUs = ts,
                    payload = payload,
                )
            }
        }
        // Legacy fallback: treat unframed bytes as H.264 video chunk
        return Frame(isAudio = false, isStop = false, timestampUs = 0L, payload = raw)
    }

    /** Writes a framed length-prefixed packet for local socket piping (e.g. testing). */
    fun writePacket(out: OutputStream, frameBytes: ByteArray) {
        val len = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(frameBytes.size).array()
        out.write(len)
        out.write(frameBytes)
        out.flush()
    }

    /** Reads a framed length-prefixed packet written by [writePacket]. */
    fun readPacket(input: InputStream, maxBytes: Int = 8 * 1024 * 1024): ByteArray? {
        val lenBuf = ByteArray(4)
        if (!readFullyOrEof(input, lenBuf)) return null
        val size = ByteBuffer.wrap(lenBuf).order(ByteOrder.BIG_ENDIAN).int
        if (size < 0 || size > maxBytes) throw EOFException("Invalid frame size: $size")
        val out = ByteArray(size)
        if (!readFullyOrEof(input, out)) throw EOFException("Truncated cast frame payload")
        return out
    }

    /** Detects whether an H.264 payload starts with an Annex-B start code (`00 00 01` or `00 00 00 01`). */
    fun isAnnexB(data: ByteArray): Boolean = when {
        data.size >= 4 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 0.toByte() && data[3] == 1.toByte() -> true
        data.size >= 3 && data[0] == 0.toByte() && data[1] == 0.toByte() && data[2] == 1.toByte() -> true
        else -> false
    }

    /** Ensures Annex-B prefix when feeding raw NAL units into mpv/ffmpeg. */
    fun ensureAnnexB(data: ByteArray): ByteArray {
        if (data.isEmpty() || isAnnexB(data)) return data
        val out = ByteArrayOutputStream(data.size + 4)
        out.write(byteArrayOf(0, 0, 0, 1))
        out.write(data)
        return out.toByteArray()
    }

    private fun readFullyOrEof(input: InputStream, target: ByteArray): Boolean {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) return if (offset == 0) false else throw EOFException("Unexpected EOF")
            offset += read
        }
        return true
    }
}
