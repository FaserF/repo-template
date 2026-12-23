// SPDX-License-Identifier: MIT
package de.faserf.updater

import java.io.File
import java.util.zip.ZipFile

/**
 * Unpacks single `.apk` or split-APK bundles (`.apkm`, `.xapk`, `.apks`) with
 * zip-slip path validation and ABI filtering so installers can commit multi-APK sessions.
 */
object SplitApkInstaller {
    private val BUNDLE_EXTENSIONS = setOf("apkm", "xapk", "apks", "zip")

    fun isSplitBundle(file: File): Boolean {
        val ext = file.extension.lowercase()
        if (ext in BUNDLE_EXTENSIONS) return true
        return false
    }

    /**
     * Extracts compatible `.apk` splits from a bundle into [workDir], or returns `listOf(file)`
     * for a plain single APK. Throws [SecurityException] on path traversal entries.
     */
    fun extractSplits(
        file: File,
        workDir: File,
        supportedAbis: List<String> = listOf("arm64-v8a", "armeabi-v7a"),
    ): List<File> {
        if (!isSplitBundle(file)) return listOf(file)
        require(file.isFile) { "Bundle file does not exist: ${file.name}" }

        if (workDir.exists()) workDir.deleteRecursively()
        if (!workDir.mkdirs()) error("Unable to create split staging directory")

        val canonicalRoot = workDir.canonicalPath + File.separator
        val extracted = mutableListOf<File>()

        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val entryName = entry.name.replace('\\', '/')
                if (!entryName.lowercase().endsWith(".apk")) continue
                if (entryName.startsWith("/") || entryName.split('/').any { it == ".." }) {
                    throw SecurityException("Unsafe bundle entry: $entryName")
                }
                val baseName = entryName.substringAfterLast('/')
                if (baseName.isBlank()) {
                    throw SecurityException("Unsafe bundle entry: $entryName")
                }
                val outFile = File(workDir, baseName)
                if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                    throw SecurityException("Bundle path traversal blocked: $entryName")
                }
                zip.getInputStream(entry).use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                extracted.add(outFile)
            }
        }

        val filtered = filterCompatibleAbis(extracted, supportedAbis)
        require(filtered.isNotEmpty()) { "No compatible APK splits found in ${file.name}" }
        return filtered.sortedBy { it.name }
    }

    internal fun filterCompatibleAbis(
        apks: List<File>,
        supportedAbis: List<String>,
    ): List<File> {
        val abiTokens = listOf("arm64_v8a", "arm64-v8a", "armeabi_v7a", "armeabi-v7a", "x86_64", "x86")
        val normalizedSupported = supportedAbis.map { it.lowercase().replace('-', '_') }.toSet()
        val abiSplits = apks.filter { f ->
            val low = f.name.lowercase()
            abiTokens.any { low.contains(it) }
        }
        if (abiSplits.isEmpty() || normalizedSupported.isEmpty()) return apks

        val nonAbiSplits = apks - abiSplits.toSet()
        val chosenAbi = supportedAbis.firstNotNullOfOrNull { sup ->
            val norm = sup.lowercase().replace('-', '_')
            val dashed = norm.replace('_', '-')
            abiSplits.firstOrNull { f ->
                val low = f.name.lowercase()
                low.contains(norm) || low.contains(dashed)
            }
        }
        return if (chosenAbi != null) nonAbiSplits + chosenAbi else apks
    }
}
