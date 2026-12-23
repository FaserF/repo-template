package de.faserf.updater

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/** Mandatory APK verification before handing off to any Installer. */
object ApkVerifier {
    data class VerifyResult(val ok: Boolean, val reason: String? = null)

    @Suppress("DEPRECATION")
    private fun extractSigners(info: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.signingCertificateHistory ?: info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        } ?: return emptySet()
        return sigs.map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    @Suppress("DEPRECATION")
    fun verifyApk(context: Context, apkFile: File, expectedSha256: String, expectedSize: Long = 0L): VerifyResult {
        if (!apkFile.isFile) return VerifyResult(false, "APK file missing")
        if (expectedSize > 0L && apkFile.length() != expectedSize) {
            return VerifyResult(false, "Size mismatch")
        }
        val md = MessageDigest.getInstance("SHA-256")
        apkFile.inputStream().use { ins ->
            val buf = ByteArray(65536)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        val actual = md.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) {
            return VerifyResult(false, "SHA-256 mismatch")
        }

        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return VerifyResult(false, "Unreadable APK archive")
        if (archive.packageName != context.packageName) {
            return VerifyResult(false, "Package name mismatch: ${archive.packageName}")
        }
        val installed = pm.getPackageInfo(context.packageName, flags)
        val archCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) archive.longVersionCode else archive.versionCode.toLong()
        val instCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) installed.longVersionCode else installed.versionCode.toLong()
        if (archCode <= instCode) {
            return VerifyResult(false, "versionCode $archCode is not newer than installed $instCode")
        }
        val minSdk = archive.applicationInfo?.minSdkVersion ?: 0
        if (minSdk > Build.VERSION.SDK_INT) {
            return VerifyResult(false, "APK requires API $minSdk (device is API ${Build.VERSION.SDK_INT})")
        }
        val instSigners = extractSigners(installed)
        val archSigners = extractSigners(archive)
        if (instSigners.isNotEmpty() && instSigners.intersect(archSigners).isEmpty()) {
            return VerifyResult(false, "Signing certificate lineage mismatch")
        }
        return VerifyResult(true)
    }
}
