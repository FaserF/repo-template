// SPDX-License-Identifier: MIT
package de.faserf.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssetSelectorTest {
    private val sampleSums = """
        1111111111111111111111111111111111111111111111111111111111111111  SmartHomeLauncher-windows-x64.exe
        2222222222222222222222222222222222222222222222222222222222222222  SmartHomeLauncher-windows-arm64.zip
        3333333333333333333333333333333333333333333333333333333333333333  SmartHomeLauncher-win-aarch64.exe
        4444444444444444444444444444444444444444444444444444444444444444  app-release-x86_64.apk
    """.trimIndent()

    private val release = ReleaseInfo(
        tagName = "v8.6.0",
        assets = listOf(
            ReleaseAsset("app-release-arm64-v8a.apk", 10L, "sha256:${"a".repeat(64)}", "https://example.com/arm64.apk"),
            ReleaseAsset("app-release-armeabi-v7a.apk", 10L, "sha256:${"b".repeat(64)}", "https://example.com/armv7.apk"),
            ReleaseAsset("app-release-x86_64.apk", 10L, null, "https://example.com/x86_64.apk"),
            ReleaseAsset("SmartHomeLauncher-darwin-x64.zip", 10L, "sha256:${"c".repeat(64)}", "https://example.com/mac.zip"),
            ReleaseAsset("SmartHomeLauncher-windows-x64.exe", 10L, null, "https://example.com/win-x64.exe"),
            ReleaseAsset("SmartHomeLauncher-windows-arm64.zip", 10L, null, "https://example.com/win-arm64.zip"),
            ReleaseAsset("SmartHomeLauncher-win-aarch64.exe", 10L, null, "https://example.com/win-aarch64.exe"),
            ReleaseAsset("SHA256SUMS.txt", 10L, null, "https://example.com/SHA256SUMS.txt"),
        ),
    )

    @Test
    fun selectsAndroidAbiWithoutFalseSubstringMatch() {
        val arm64 = AssetSelector.selectAsset(release, patterns = listOf("*.apk"), abi = "arm64-v8a")
        assertEquals("app-release-arm64-v8a.apk", arm64.asset?.name)
        assertEquals("a".repeat(64), arm64.sha256)

        val x86Only = AssetSelector.selectAsset(release, patterns = listOf("*.apk"), abi = "x86")
        assertNull(x86Only.asset)

        val x8664 = AssetSelector.selectAsset(release, patterns = listOf("*.apk"), abi = "x86_64", sha256SumsText = sampleSums)
        assertEquals("app-release-x86_64.apk", x8664.asset?.name)
        assertEquals("4".repeat(64), x8664.sha256)

        val x86VariantRelease = ReleaseInfo(
            tagName = "v8.6.0",
            assets = listOf(
                ReleaseAsset("app-release-x86_64_debug.apk", 10L, null, "https://example.com/x86_64_debug.apk"),
                ReleaseAsset("app-release-x86-64.apk", 10L, null, "https://example.com/x86-64.apk"),
            ),
        )
        assertNull(AssetSelector.selectAsset(x86VariantRelease, patterns = listOf("*.apk"), abi = "x86").asset)

        val x8632Release = ReleaseInfo(
            tagName = "v8.6.0",
            assets = listOf(
                ReleaseAsset("app-release-x86_64.apk", 10L, null, "https://example.com/x86_64.apk"),
                ReleaseAsset("app-x86-release.apk", 10L, null, "https://example.com/x86.apk"),
            ),
        )
        assertEquals("app-x86-release.apk", AssetSelector.selectAsset(x8632Release, patterns = listOf("*.apk"), abi = "x86").asset?.name)

        val underscoreWinRelease = ReleaseInfo(
            tagName = "v8.6.0",
            assets = listOf(ReleaseAsset("SmartHomeLauncher_windows_x64.exe", 10L, null, "https://example.com/win_x64.exe")),
        )
        assertEquals(
            "SmartHomeLauncher_windows_x64.exe",
            AssetSelector.selectAsset(underscoreWinRelease, patterns = listOf("*.exe"), os = "windows", arch = "x86_64").asset?.name,
        )
    }

    @Test
    fun selectsWindowsDesktopExeAndZipByOsAndArchAliases() {
        val winX64 = AssetSelector.selectAsset(
            release,
            patterns = listOf("*.exe", "*.zip"),
            os = "windows",
            arch = "x86_64",
            sha256SumsText = sampleSums,
        )
        assertEquals("SmartHomeLauncher-windows-x64.exe", winX64.asset?.name)
        assertEquals("1".repeat(64), winX64.sha256)

        val winArmZip = AssetSelector.selectAsset(
            release,
            patterns = listOf("*.zip"),
            os = "windows",
            arch = "arm64",
            sha256SumsText = sampleSums,
        )
        assertEquals("SmartHomeLauncher-windows-arm64.zip", winArmZip.asset?.name)
        assertEquals("2".repeat(64), winArmZip.sha256)

        val winArmExe = AssetSelector.selectAsset(
            release,
            patterns = listOf("*.exe"),
            os = "windows",
            arch = "arm64",
            sha256SumsText = sampleSums,
        )
        assertEquals("SmartHomeLauncher-win-aarch64.exe", winArmExe.asset?.name)
        assertEquals("3".repeat(64), winArmExe.sha256)
    }

    @Test
    fun windowsFilterDoesNotMatchDarwinAsset() {
        val macOnlyRelease = ReleaseInfo(
            tagName = "v8.6.0",
            assets = listOf(ReleaseAsset("SmartHomeLauncher-darwin-x64.zip", 10L, null, "https://example.com/mac.zip")),
        )
        val got = AssetSelector.selectAsset(macOnlyRelease, patterns = listOf("*.zip"), os = "windows", arch = "x86_64")
        assertNull(got.asset)
    }

    @Test
    fun matchesShortAbiAliasesAndFormFactor() {
        val fleetRelease = ReleaseInfo(
            tagName = "v0.5.9",
            assets = listOf(
                ReleaseAsset("SmartHomeLauncher-0.5.7-arm64.apk", 10L, "sha256:${"a".repeat(64)}", "https://example.com/arm64.apk"),
                ReleaseAsset("SmartHomeLauncher-0.5.7-arm64-fullfleet.apk", 10L, "sha256:${"b".repeat(64)}", "https://example.com/fullfleet.apk"),
                ReleaseAsset("SmartHomeLauncher-0.5.7-tv-armv7.apk", 10L, "sha256:${"c".repeat(64)}", "https://example.com/tv.apk"),
            ),
        )
        assertEquals(
            "SmartHomeLauncher-0.5.7-arm64.apk",
            AssetSelector.selectAsset(fleetRelease, patterns = listOf("*.apk"), abi = "arm64-v8a").asset?.name,
        )
        assertEquals(
            "SmartHomeLauncher-0.5.7-arm64-fullfleet.apk",
            AssetSelector.selectAsset(fleetRelease, patterns = listOf("*.apk"), abi = "arm64-v8a", flavor = "fullfleet").asset?.name,
        )
        assertEquals(
            "SmartHomeLauncher-0.5.7-tv-armv7.apk",
            AssetSelector.selectAsset(fleetRelease, patterns = listOf("*.apk"), abi = "armeabi-v7a").asset?.name,
        )
        assertEquals(
            "SmartHomeLauncher-0.5.7-tv-armv7.apk",
            AssetSelector.selectAssetForDevice(fleetRelease, isTv = true, supportedAbis = listOf("armeabi-v7a")).asset?.name,
        )
        assertEquals(
            "SmartHomeLauncher-0.5.7-arm64-fullfleet.apk",
            AssetSelector.selectAssetForDevice(fleetRelease, isTv = false, supportedAbis = listOf("arm64-v8a"), flavor = "fullfleet").asset?.name,
        )
    }

    @Test
    fun excludesWearAndAutomotiveApksAndPrefersFullApp() {
        val haRelease = ReleaseInfo(
            tagName = "2026.12.6",
            assets = listOf(
                ReleaseAsset("wear-release.apk", 8_935_071L, null, "https://example.com/wear-release.apk"),
                ReleaseAsset("app-full-release.apk", 45_126_469L, null, "https://example.com/app-full-release.apk"),
                ReleaseAsset("app-minimal-release.apk", 57_892_052L, null, "https://example.com/app-minimal-release.apk"),
                ReleaseAsset("automotive-full-release.apk", 96_386_220L, null, "https://example.com/automotive-full-release.apk"),
                ReleaseAsset("automotive-minimal-release.apk", 121_472_504L, null, "https://example.com/automotive-minimal-release.apk"),
            ),
        )
        assertEquals(
            "app-full-release.apk",
            AssetSelector.selectAsset(haRelease, patterns = listOf("*.apk")).asset?.name,
        )
        assertEquals(
            "app-full-release.apk",
            AssetSelector.selectAssetForDevice(haRelease, isTv = false, supportedAbis = listOf("arm64-v8a")).asset?.name,
        )
        assertEquals(
            "app-minimal-release.apk",
            AssetSelector.selectAssetForDevice(haRelease, isTv = false, supportedAbis = listOf("arm64-v8a"), flavor = "minimal").asset?.name,
        )
        assertEquals(
            "wear-release.apk",
            AssetSelector.selectAssetForDevice(haRelease, isTv = false, flavor = "wear").asset?.name,
        )
        assertEquals(
            "automotive-full-release.apk",
            AssetSelector.selectAssetForDevice(haRelease, isTv = false, flavor = "automotive").asset?.name,
        )
    }
}
