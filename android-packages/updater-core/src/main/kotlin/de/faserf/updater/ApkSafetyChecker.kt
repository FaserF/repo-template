// SPDX-License-Identifier: MIT
package de.faserf.updater

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.os.Process
import java.io.File
import java.util.zip.ZipFile

/**
 * APK safety checks immune to ROM-level signature spoofing and ABI mismatches.
 */
object ApkSafetyChecker {
    /** Always prioritizes the primary device ABI so x86 hosts with ARM translation pick native APKs. */
    fun preferredDeviceAbi(): String? = Build.SUPPORTED_ABIS.firstOrNull()?.takeIf { it.isNotBlank() }

    /**
     * Compares signing certificates of [apkFile] against the installed app APK directly from
     * `applicationInfo.sourceDir` (avoiding spoofed results returned by `getPackageInfo()`).
     */
    fun verifySignatureAgainstInstalled(context: Context, apkFile: File): Boolean {
        val pm = context.packageManager
        val installed = context.applicationInfo.sourceDir
            ?.let { readSignatures(pm, null, it) }
            .orEmpty()
            .ifEmpty { readSignatures(pm, context.packageName, null) }
        val candidate = readSignatures(pm, null, apkFile.absolutePath)
        if (installed.isEmpty() || candidate.isEmpty()) return true
        return candidate.any { cand ->
            installed.any { inst -> cand.toByteArray().contentEquals(inst.toByteArray()) }
        }
    }

    /**
     * Returns `true` when running inside a 32-bit process while the installed APK only contains
     * 64-bit `arm64-v8a` native libraries (which causes crashes or missing native loaders).
     */
    fun isArm64OnlyOn32BitProcess(context: Context): Boolean {
        if (Process.is64Bit()) return false
        val apkPath = context.applicationInfo.sourceDir ?: return false
        return runCatching {
            var hasArm64 = false
            var hasArm32 = false
            ZipFile(apkPath).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement().name
                    if (name.startsWith("lib/arm64")) hasArm64 = true
                    if (name.startsWith("lib/armeabi")) hasArm32 = true
                }
            }
            hasArm64 && !hasArm32
        }.getOrElse {
            val libDir = context.applicationInfo.nativeLibraryDir.orEmpty().lowercase()
            libDir.contains("arm64") && !libDir.contains("armeabi")
        }
    }

    private fun readSignatures(pm: PackageManager, packageName: String?, apkPath: String?): List<Signature> =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val flags = PackageManager.GET_SIGNING_CERTIFICATES
                val pkgInfo = if (apkPath != null) {
                    pm.getPackageArchiveInfo(apkPath, flags)
                } else {
                    packageName?.let { pm.getPackageInfo(it, flags) }
                }
                val info = pkgInfo?.signingInfo ?: return@runCatching emptyList()
                if (info.hasMultipleSigners()) info.apkContentsSigners.toList()
                else info.signingCertificateHistory.toList()
            } else {
                @Suppress("DEPRECATION")
                val flags = PackageManager.GET_SIGNATURES
                val pkgInfo = if (apkPath != null) {
                    pm.getPackageArchiveInfo(apkPath, flags)
                } else {
                    packageName?.let { pm.getPackageInfo(it, flags) }
                }
                @Suppress("DEPRECATION")
                pkgInfo?.signatures?.toList().orEmpty()
            }
        }.getOrDefault(emptyList())
}
