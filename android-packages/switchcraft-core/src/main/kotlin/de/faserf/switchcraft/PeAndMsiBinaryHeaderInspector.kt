// SPDX-License-Identifier: MIT
package de.faserf.switchcraft

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure-JVM PE (`MZ`/`PE\0\0`) & OLE2 MSI header + UTF-16LE `VS_VERSION_INFO` inspector.
 * Runs identically on Android, Linux CI, and Windows Desktop with zero OS dependencies.
 */
object PeAndMsiBinaryHeaderInspector {
    private val OLE2_MAGIC = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val SEVENZ_MAGIC = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
    private val XAR_MAGIC = "xar!".toByteArray(StandardCharsets.US_ASCII)

    private val FRAMEWORK_MARKERS: List<Pair<String, String>> = listOf(
        "NullsoftInst" to "NSIS",
        "Inno Setup" to "Inno Setup",
        "InstallShield" to "InstallShield",
        ".wixburn" to "WiX Burn Bundle",
        "WixBurn" to "WiX Burn Bundle",
        "Advanced Installer" to "Advanced Installer",
        "Wise Installation" to "Wise Installer",
        "Squirrel" to "Squirrel (Electron)",
        "7-Zip SFX" to "7-Zip SFX",
    )

    fun inspect(file: File): BinaryHeaderInspection {
        if (!file.isFile) {
            return BinaryHeaderInspection(file.path, file.name, "missing", isCorrupted = true, corruptionReason = "File not found")
        }
        val size = file.length()
        if (size == 0L) {
            return BinaryHeaderInspection(file.path, file.name, "empty", isCorrupted = true, corruptionReason = "File is empty")
        }
        val readLen = minOf(size, 2L * 1024L * 1024L).toInt()
        val data = ByteArray(readLen)
        file.inputStream().use { input ->
            var offset = 0
            while (offset < readLen) {
                val n = input.read(data, offset, readLen - offset)
                if (n <= 0) break
                offset += n
            }
        }
        return inspectBytes(file.path, file.name, data)
    }

    fun inspectBytes(filePath: String, fileName: String, data: ByteArray): BinaryHeaderInspection {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val headText = String(data, 0, minOf(data.size, 64), StandardCharsets.US_ASCII).trimStart().lowercase()
        if (headText.startsWith("<!doctype html") || headText.startsWith("<html")) {
            return BinaryHeaderInspection(filePath, fileName, "html", isCorrupted = true, corruptionReason = "HTML page saved as binary")
        }
        if (startsWith(data, OLE2_MAGIC)) {
            return BinaryHeaderInspection(filePath, fileName, "msi", installerFramework = "MSI Database")
        }
        if (startsWith(data, ZIP_MAGIC)) {
            val fmt = if (ext in setOf("msix", "appx", "msixbundle", "appxbundle")) "msix" else if (ext == "intunewin") "intunewin" else "zip"
            return BinaryHeaderInspection(filePath, fileName, fmt)
        }
        if (startsWith(data, SEVENZ_MAGIC)) {
            return BinaryHeaderInspection(filePath, fileName, "7z")
        }
        if (startsWith(data, XAR_MAGIC)) {
            return BinaryHeaderInspection(filePath, fileName, "pkg", installerFramework = "macOS PKG")
        }
        if (data.size >= 64 && data[0] == 'M'.code.toByte() && data[1] == 'Z'.code.toByte()) {
            return inspectPe(filePath, fileName, data)
        }
        return BinaryHeaderInspection(
            filePath = filePath,
            fileName = fileName,
            format = "unknown",
            isCorrupted = ext in setOf("exe", "msi", "msix", "zip", "7z", "pkg"),
            corruptionReason = if (ext in setOf("exe", "msi")) "Missing expected binary header for .$ext" else null,
        )
    }

    private fun inspectPe(filePath: String, fileName: String, data: ByteArray): BinaryHeaderInspection {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val peOffset = buf.getInt(0x3C)
        if (peOffset < 0 || peOffset + 24 > data.size ||
            data[peOffset] != 'P'.code.toByte() ||
            data[peOffset + 1] != 'E'.code.toByte() ||
            data[peOffset + 2] != 0.toByte() ||
            data[peOffset + 3] != 0.toByte()
        ) {
            return BinaryHeaderInspection(filePath, fileName, "exe", isCorrupted = true, corruptionReason = "Invalid PE signature")
        }
        val machine = buf.getShort(peOffset + 4).toInt() and 0xFFFF
        val arch = when (machine) {
            0x014C -> "x86"
            0x8664 -> "x64"
            0xAA64 -> "ARM64"
            else -> "0x${machine.toString(16)}"
        }
        val optOffset = peOffset + 24
        val optMagic = if (optOffset + 2 <= data.size) buf.getShort(optOffset).toInt() and 0xFFFF else 0
        val dataDirStart = when (optMagic) {
            0x010B -> optOffset + 96
            0x020B -> optOffset + 112
            else -> -1
        }
        val isSigned = if (dataDirStart > 0 && dataDirStart + 40 <= data.size) {
            val secVa = buf.getInt(dataDirStart + 32)
            val secSize = buf.getInt(dataDirStart + 36)
            secVa > 0 && secSize > 0
        } else {
            false
        }

        val latin = String(data, StandardCharsets.ISO_8859_1)
        val framework = FRAMEWORK_MARKERS.firstOrNull { (marker, _) -> latin.contains(marker) }?.second
            ?: if (containsUtf16Le(data, "Inno Setup")) "Inno Setup" else null
        val silentDisabled = latin.contains("SilentModeDisabled") || latin.contains("RequireGUI")

        return BinaryHeaderInspection(
            filePath = filePath,
            fileName = fileName,
            format = "pe",
            architecture = arch,
            installerFramework = framework,
            productName = readVersionString(data, "ProductName"),
            productVersion = readVersionString(data, "ProductVersion"),
            fileVersion = readVersionString(data, "FileVersion"),
            companyName = readVersionString(data, "CompanyName"),
            isSigned = isSigned,
            silentDisabled = silentDisabled,
        )
    }

    internal fun readVersionString(data: ByteArray, key: String): String? {
        val needle = (key + "\u0000").toByteArray(StandardCharsets.UTF_16LE)
        val idx = indexOf(data, needle)
        if (idx < 0) return null
        var pos = idx + needle.size
        // Align to 4-byte boundary where StringTable value typically starts
        val rem = pos % 4
        if (rem != 0 && pos + (4 - rem) < data.size && data[pos].toInt() == 0 && data[pos + 1].toInt() == 0) {
            pos += (4 - rem)
        }
        while (pos + 1 < data.size && data[pos].toInt() == 0 && data[pos + 1].toInt() == 0) {
            pos += 2
            if (pos - (idx + needle.size) > 12) return null
        }
        val start = pos
        val maxEnd = minOf(data.size - 1, start + 256)
        while (pos < maxEnd) {
            if (data[pos].toInt() == 0 && data[pos + 1].toInt() == 0) break
            pos += 2
        }
        if (pos <= start) return null
        return String(data, start, pos - start, StandardCharsets.UTF_16LE)
            .trim()
            .takeIf { it.isNotEmpty() && it.all { ch -> ch.code in 0x20..0x7E || ch.code >= 0xA0 } }
    }

    private fun startsWith(data: ByteArray, prefix: ByteArray): Boolean {
        if (data.size < prefix.size) return false
        for (i in prefix.indices) if (data[i] != prefix[i]) return false
        return true
    }

    private fun containsUtf16Le(data: ByteArray, text: String): Boolean =
        indexOf(data, text.toByteArray(StandardCharsets.UTF_16LE)) >= 0

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        val limit = haystack.size - needle.size
        outer@ for (i in 0..limit) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }
}
