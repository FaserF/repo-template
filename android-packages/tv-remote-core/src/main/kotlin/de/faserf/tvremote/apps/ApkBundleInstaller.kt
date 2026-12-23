// SPDX-License-Identifier: MIT
package de.faserf.tvremote.apps

import de.faserf.ecosystem.logging.FaserfLogger
import de.faserf.tvremote.transport.TvTransport
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

enum class InstallActionKind {
    NEW_INSTALL,
    UPDATE,
    DOWNGRADE,
}

data class ApkBundleInspection(
    val fileName: String,
    val format: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val installedVersionCode: Long?,
    val apkEntries: List<String>,
    val totalSizeBytes: Long,
    val actionKind: InstallActionKind,
)

/**
 * Inspects `.apk`, split bundles, `.apks`, `.xapk`, and `.apkm` archives before install,
 * classifying New vs Update vs Older Version downgrade, and installs via streaming ADB session
 * with guaranteed `/data/local/tmp` cleanup.
 */
class ApkBundleInstaller {
    fun inspectBundle(
        file: File,
        installedVersionCode: Long? = null,
        hintPackageName: String = "",
        hintVersionName: String = "",
        hintVersionCode: Long = 0L,
    ): Result<ApkBundleInspection> = runCatching {
        val ext = file.extension.lowercase()
        val format = when (ext) {
            "apk" -> "apk"
            "apks" -> "apks"
            "xapk" -> "xapk"
            "apkm" -> "apkm"
            else -> error("Unsupported package extension: .$ext")
        }

        if (format == "apk") {
            val action = classifyInstallAction(hintVersionCode, installedVersionCode)
            return@runCatching ApkBundleInspection(
                fileName = file.name,
                format = format,
                packageName = hintPackageName.ifBlank { file.nameWithoutExtension },
                versionName = hintVersionName,
                versionCode = hintVersionCode,
                installedVersionCode = installedVersionCode,
                apkEntries = listOf(file.name),
                totalSizeBytes = file.length(),
                actionKind = action,
            )
        }

        ZipFile(file).use { zip ->
            val entries = zip.entries().toList()
            val apkEntries = entries
                .map { it.name }
                .filter { it.endsWith(".apk", ignoreCase = true) }
                .sorted()
            if (apkEntries.isEmpty()) error("No APK splits found inside ${file.name}")

            val meta = parseBundleMetadata(zip, format)
            val pkg = meta.packageName.ifBlank { hintPackageName.ifBlank { file.nameWithoutExtension } }
            val vName = meta.versionName.ifBlank { hintVersionName }
            val vCode = if (meta.versionCode > 0L) meta.versionCode else hintVersionCode
            val totalSize = apkEntries.sumOf { name -> zip.getEntry(name)?.size?.coerceAtLeast(0L) ?: 0L }
            ApkBundleInspection(
                fileName = file.name,
                format = format,
                packageName = pkg,
                versionName = vName,
                versionCode = vCode,
                installedVersionCode = installedVersionCode,
                apkEntries = apkEntries,
                totalSizeBytes = totalSize,
                actionKind = classifyInstallAction(vCode, installedVersionCode),
            )
        }
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Bundle inspection failed for ${file.name}: ${err.message}", err)
    }

    suspend fun installFile(
        transport: TvTransport,
        file: File,
        inspection: ApkBundleInspection,
        allowDowngrade: Boolean = false,
        onProgress: (Float) -> Unit = {},
    ): Result<Unit> {
        if (inspection.actionKind == InstallActionKind.DOWNGRADE && !allowDowngrade) {
            return Result.failure(
                IllegalStateException(
                    "Downgrade blocked: v${inspection.versionCode} is older than installed v${inspection.installedVersionCode}.",
                ),
            )
        }
        if (inspection.format == "apk") {
            return file.inputStream().use { input ->
                transport.installApkStream(
                    streams = listOf(file.name to input),
                    sizes = listOf(file.length()),
                    allowDowngrade = allowDowngrade,
                    onProgress = onProgress,
                )
            }
        }
        val streams = mutableListOf<Pair<String, InputStream>>()
        val sizes = mutableListOf<Long>()
        return ZipFile(file).use { zip ->
            inspection.apkEntries.forEach { entryName ->
                val ze = zip.getEntry(entryName) ?: return@forEach
                val bytes = zip.getInputStream(ze).use { it.readBytes() }
                streams.add(entryName.substringAfterLast("/") to ByteArrayInputStream(bytes))
                sizes.add(bytes.size.toLong())
            }
            transport.installApkStream(
                streams = streams,
                sizes = sizes,
                allowDowngrade = allowDowngrade,
                onProgress = onProgress,
            )
        }
    }

    private data class BundleMeta(val packageName: String = "", val versionName: String = "", val versionCode: Long = 0L)

    private fun parseBundleMetadata(zip: ZipFile, format: String): BundleMeta {
        val metaName = when (format) {
            "xapk" -> "manifest.json"
            "apkm" -> "info.json"
            else -> "toc.json"
        }
        val entry = zip.getEntry(metaName) ?: return BundleMeta()
        return runCatching {
            val raw = zip.getInputStream(entry).bufferedReader().use { it.readText() }
            val o = JSONObject(raw)
            BundleMeta(
                packageName = o.optString("package_name").ifBlank { o.optString("pname") },
                versionName = o.optString("version_name").ifBlank { o.optString("release_version") },
                versionCode = o.optLong("version_code", o.optLong("vcode", 0L)),
            )
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Bundle metadata parse note ($metaName): ${err.message}")
        }.getOrDefault(BundleMeta())
    }

    companion object {
        private const val TAG = "ApkBundleInstaller"

        fun classifyInstallAction(candidateVersionCode: Long, installedVersionCode: Long?): InstallActionKind =
            when {
                installedVersionCode == null || installedVersionCode <= 0L -> InstallActionKind.NEW_INSTALL
                candidateVersionCode > 0L && candidateVersionCode < installedVersionCode -> InstallActionKind.DOWNGRADE
                else -> InstallActionKind.UPDATE
            }
    }
}
