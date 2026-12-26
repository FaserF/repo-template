// SPDX-License-Identifier: MIT
package de.faserf.tvremote.apps

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-JVM binary AndroidManifest.xml (AXML) parser extracting `package`, `versionCode`,
 * and `versionName` from raw `.apk` files without Android SDK dependencies.
 */
object AxmlManifestParser {
    private const val CHUNK_XML = 0x0003
    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_START_ELEMENT = 0x0102
    private const val FLAG_UTF8 = 0x00000100
    private const val TYPE_STRING = 0x03
    private const val TYPE_INT_DEC = 0x10
    private const val TYPE_INT_HEX = 0x11

    data class ManifestMeta(
        val packageName: String = "",
        val versionCode: Long = 0L,
        val versionName: String = "",
    )

    fun parse(axmlBytes: ByteArray): ManifestMeta {
        if (axmlBytes.size < 8) return ManifestMeta()
        val buf = ByteBuffer.wrap(axmlBytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootType = buf.getShort(0).toInt() and 0xFFFF
        if (rootType != CHUNK_XML) return ManifestMeta()

        var offset = buf.getShort(2).toInt() and 0xFFFF
        var strings: List<String> = emptyList()

        while (offset + 8 <= axmlBytes.size) {
            val chunkType = buf.getShort(offset).toInt() and 0xFFFF
            val headerSize = buf.getShort(offset + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(offset + 4)
            if (chunkSize < 8 || offset + chunkSize > axmlBytes.size) break

            when (chunkType) {
                CHUNK_STRING_POOL -> {
                    strings = parseStringPool(axmlBytes, buf, offset)
                }
                CHUNK_START_ELEMENT -> {
                    val nameIdx = buf.getInt(offset + 20)
                    val elemName = strings.getOrNull(nameIdx).orEmpty()
                    if (elemName == "manifest") {
                        return parseManifestAttributes(buf, offset, headerSize, strings)
                    }
                }
            }
            offset += chunkSize
        }
        return ManifestMeta()
    }

    private fun parseManifestAttributes(
        buf: ByteBuffer,
        chunkOffset: Int,
        headerSize: Int,
        strings: List<String>,
    ): ManifestMeta {
        val attrStart = buf.getShort(chunkOffset + 24).toInt() and 0xFFFF
        val attrSize = buf.getShort(chunkOffset + 26).toInt() and 0xFFFF
        val attrCount = buf.getShort(chunkOffset + 28).toInt() and 0xFFFF
        if (attrSize < 20) return ManifestMeta()

        var pkg = ""
        var versionCode = 0L
        var versionName = ""
        var attrPos = chunkOffset + 16 + attrStart
        if (attrStart == 0) attrPos = chunkOffset + headerSize + 16

        for (i in 0 until attrCount) {
            if (attrPos + 20 > buf.limit()) break
            val nameIdx = buf.getInt(attrPos + 4)
            val rawValueIdx = buf.getInt(attrPos + 8)
            val dataType = buf.get(attrPos + 15).toInt() and 0xFF
            val data = buf.getInt(attrPos + 16)
            val attrName = strings.getOrNull(nameIdx).orEmpty()

            when (attrName) {
                "package" -> {
                    pkg = strings.getOrNull(rawValueIdx)
                        ?: if (dataType == TYPE_STRING) strings.getOrNull(data).orEmpty() else ""
                }
                "versionCode" -> {
                    if (dataType == TYPE_INT_DEC || dataType == TYPE_INT_HEX) {
                        versionCode = data.toLong() and 0xFFFFFFFFL
                    } else if (rawValueIdx >= 0) {
                        versionCode = strings.getOrNull(rawValueIdx)?.toLongOrNull() ?: 0L
                    }
                }
                "versionName" -> {
                    versionName = when {
                        rawValueIdx >= 0 -> strings.getOrNull(rawValueIdx).orEmpty()
                        dataType == TYPE_STRING -> strings.getOrNull(data).orEmpty()
                        dataType == TYPE_INT_DEC -> data.toString()
                        else -> ""
                    }
                }
            }
            attrPos += attrSize
        }
        return ManifestMeta(packageName = pkg, versionCode = versionCode, versionName = versionName)
    }

    private fun parseStringPool(bytes: ByteArray, buf: ByteBuffer, offset: Int): List<String> {
        if (offset + 28 > bytes.size) return emptyList()
        val stringCount = buf.getInt(offset + 8)
        val flags = buf.getInt(offset + 16)
        val stringsStart = buf.getInt(offset + 20)
        val isUtf8 = (flags and FLAG_UTF8) != 0
        val offsetsStart = offset + 28
        val dataBase = offset + stringsStart
        if (stringCount <= 0 || stringCount > 50_000 || dataBase > bytes.size) return emptyList()

        return List(stringCount) { i ->
            val entryOff = offsetsStart + i * 4
            if (entryOff + 4 > bytes.size) return@List ""
            val strPos = dataBase + buf.getInt(entryOff)
            if (strPos < 0 || strPos >= bytes.size) return@List ""
            if (isUtf8) readUtf8String(bytes, strPos) else readUtf16String(bytes, buf, strPos)
        }
    }

    private fun readUtf8String(bytes: ByteArray, start: Int): String {
        var pos = start
        pos += if ((bytes[pos].toInt() and 0x80) != 0) 2 else 1 // skip UTF-16 char len
        if (pos >= bytes.size) return ""
        val byteLen = if ((bytes[pos].toInt() and 0x80) != 0) {
            if (pos + 1 >= bytes.size) return ""
            val hi = bytes[pos].toInt() and 0x7F
            val lo = bytes[pos + 1].toInt() and 0xFF
            pos += 2
            (hi shl 8) or lo
        } else {
            val l = bytes[pos].toInt() and 0x7F
            pos += 1
            l
        }
        if (pos + byteLen > bytes.size) return ""
        return String(bytes, pos, byteLen, Charsets.UTF_8)
    }

    private fun readUtf16String(bytes: ByteArray, buf: ByteBuffer, start: Int): String {
        if (start + 2 > bytes.size) return ""
        var pos = start
        var charLen = buf.getShort(pos).toInt() and 0xFFFF
        pos += 2
        if ((charLen and 0x8000) != 0) {
            if (pos + 2 > bytes.size) return ""
            val low = buf.getShort(pos).toInt() and 0xFFFF
            pos += 2
            charLen = ((charLen and 0x7FFF) shl 16) or low
        }
        val byteLen = charLen * 2
        if (pos + byteLen > bytes.size) return ""
        return String(bytes, pos, byteLen, Charsets.UTF_16LE)
    }
}
