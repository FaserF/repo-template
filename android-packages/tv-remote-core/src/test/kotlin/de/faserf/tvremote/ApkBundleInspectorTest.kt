// SPDX-License-Identifier: MIT
package de.faserf.tvremote

import de.faserf.tvremote.apps.ApkBundleInstaller
import de.faserf.tvremote.apps.InstallActionKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkBundleInspectorTest {
    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun classifiesNewUpdateAndDowngrade() {
        assertEquals(InstallActionKind.NEW_INSTALL, ApkBundleInstaller.classifyInstallAction(10, null))
        assertEquals(InstallActionKind.UPDATE, ApkBundleInstaller.classifyInstallAction(12, 10))
        assertEquals(InstallActionKind.DOWNGRADE, ApkBundleInstaller.classifyInstallAction(9, 10))
    }

    @Test
    fun inspectsXapkManifestAndDetectsDowngrade() = runTest {
        val xapk = tempDir.newFile("sample.xapk")
        ZipOutputStream(FileOutputStream(xapk)).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write("""{"package_name":"com.example.tv","version_name":"1.0.0","version_code":5}""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("base.apk"))
            zip.write(byteArrayOf(1, 2, 3, 4))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("split_arm64.apk"))
            zip.write(byteArrayOf(5, 6, 7))
            zip.closeEntry()
        }

        val installer = ApkBundleInstaller()
        val inspection = installer.inspectBundle(xapk, installedVersionCode = 8).getOrThrow()

        assertEquals("xapk", inspection.format)
        assertEquals("com.example.tv", inspection.packageName)
        assertEquals(2, inspection.apkEntries.size)
        assertEquals(InstallActionKind.DOWNGRADE, inspection.actionKind)

        val blocked = installer.installFile(FakeTvTransport(), xapk, inspection, allowDowngrade = false)
        assertTrue(blocked.isFailure)

        val allowed = installer.installFile(FakeTvTransport(), xapk, inspection, allowDowngrade = true)
        assertTrue(allowed.isSuccess)
    }
}
