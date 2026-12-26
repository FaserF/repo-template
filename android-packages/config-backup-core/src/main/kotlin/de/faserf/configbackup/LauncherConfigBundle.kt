// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Dual-format bundle reader/writer supporting both raw `.json` and `.zip` archives
 * (`config.json` + `media/<sha256>`), plus legacy `flick.backup` v1 ZIPs (`manifest.json`).
 */
object LauncherConfigBundle {
    const val MAX_ARCHIVE_BYTES = 128L * 1024 * 1024
    const val MAX_CONFIG_BYTES = 2L * 1024 * 1024
    const val MAX_IMAGE_BYTES = 16L * 1024 * 1024
    const val MAX_IMAGES = 600
    const val ENTRY_CONFIG_JSON = "config.json"
    const val ENTRY_LEGACY_MANIFEST = "manifest.json"

    private val MEDIA_PATH = Regex("^media/([a-f0-9]{64})$")

    data class ReadBundleResult(
        val document: LauncherConfigDocument,
        val mediaFiles: Map<String, File>,
        val sourceFormat: String,
    )

    fun writeJson(output: OutputStream, doc: LauncherConfigDocument, pretty: Boolean = true) {
        output.write(LauncherConfigCodec.encode(doc, pretty).toByteArray(Charsets.UTF_8))
    }

    fun writeZip(output: OutputStream, doc: LauncherConfigDocument, assets: Map<String, File> = emptyMap()) {
        val expected = doc.assets.toSet()
        require(assets.keys == expected) { "Asset map does not match document asset list" }
        require(assets.size <= MAX_IMAGES) { "Too many backup images" }
        var total = 0L
        ZipOutputStream(output).use { zip ->
            val configBytes = LauncherConfigCodec.encode(doc, pretty = false).toByteArray(Charsets.UTF_8)
            require(configBytes.size <= MAX_CONFIG_BYTES) { "Config JSON exceeds 2 MiB limit" }
            zip.putNextEntry(ZipEntry(ENTRY_CONFIG_JSON))
            zip.write(configBytes)
            zip.closeEntry()
            total += configBytes.size
            for ((id, file) in assets.toSortedMap()) {
                require(file.isFile && file.length() in 1..MAX_IMAGE_BYTES) { "Invalid backup image: $id" }
                total += file.length()
                require(total <= MAX_ARCHIVE_BYTES) { "Backup archive exceeds 128 MiB limit" }
                zip.putNextEntry(ZipEntry("media/$id"))
                file.inputStream().use { copyBounded(it, zip, MAX_IMAGE_BYTES) }
                zip.closeEntry()
            }
        }
    }

    /** Auto-detects raw JSON vs ZIP (`PK\x03\x04`) and verifies checksums and bounds. */
    fun read(bytes: ByteArray, mediaStagingDir: File? = null): ReadBundleResult {
        require(bytes.isNotEmpty() && bytes.size.toLong() <= MAX_ARCHIVE_BYTES) { "Backup empty or exceeds limit" }
        val isZip = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()
        return if (isZip) {
            readZip(bytes.inputStream(), mediaStagingDir)
        } else {
            require(bytes.size.toLong() <= MAX_CONFIG_BYTES) { "Config JSON exceeds 2 MiB limit" }
            val text = String(bytes, Charsets.UTF_8)
            ReadBundleResult(LauncherConfigCodec.decode(text), emptyMap(), "json")
        }
    }

    fun readZip(input: InputStream, mediaStagingDir: File? = null): ReadBundleResult {
        var doc: LauncherConfigDocument? = null
        var total = 0L
        val seenNames = mutableSetOf<String>()
        val extracted = linkedMapOf<String, File>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                require(!entry.isDirectory && seenNames.add(name) && seenNames.size <= MAX_IMAGES + 1) {
                    "Invalid or duplicate archive entry: $name"
                }
                require(!name.contains("..") && !name.startsWith('/')) { "Unsafe archive path: $name" }
                if (name == ENTRY_CONFIG_JSON || name == ENTRY_LEGACY_MANIFEST) {
                    require(doc == null) { "Multiple config manifests in archive" }
                    val buf = ByteArrayOutputStream()
                    total += copyBounded(zip, buf, minOf(MAX_CONFIG_BYTES, MAX_ARCHIVE_BYTES - total))
                    doc = LauncherConfigCodec.decode(String(buf.toByteArray(), Charsets.UTF_8))
                } else {
                    val id = MEDIA_PATH.matchEntire(name)?.groupValues?.get(1)
                        ?: error("Unexpected archive entry: $name")
                    val digest = MessageDigest.getInstance("SHA-256")
                    val targetDir = mediaStagingDir ?: File(System.getProperty("java.io.tmpdir"), "faserf_backup_media")
                    require(targetDir.isDirectory || targetDir.mkdirs()) { "Cannot create media staging dir" }
                    val outFile = File(targetDir, id)
                    total += outFile.outputStream().use { out ->
                        copyBounded(zip, out, minOf(MAX_IMAGE_BYTES, MAX_ARCHIVE_BYTES - total)) { b, c ->
                            digest.update(b, 0, c)
                        }
                    }
                    val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                    require(outFile.length() > 0L && actual == id) { "Checksum mismatch for media/$id" }
                    extracted[id] = outFile
                }
                require(total <= MAX_ARCHIVE_BYTES) { "Uncompressed backup exceeds 128 MiB limit" }
                zip.closeEntry()
            }
        }
        val parsed = requireNotNull(doc) { "Archive missing config.json or manifest.json" }
        require(parsed.assets.toSet() == extracted.keys) { "Archive media files do not match config assets" }
        return ReadBundleResult(parsed, extracted, "zip")
    }

    private fun copyBounded(
        input: InputStream,
        output: OutputStream,
        limit: Long,
        onChunk: (ByteArray, Int) -> Unit = { _, _ -> },
    ): Long {
        var total = 0L
        val buf = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buf)
            if (count < 0) return total
            total += count
            require(total <= limit) { "Backup content exceeds limit" }
            onChunk(buf, count)
            output.write(buf, 0, count)
        }
    }
}
