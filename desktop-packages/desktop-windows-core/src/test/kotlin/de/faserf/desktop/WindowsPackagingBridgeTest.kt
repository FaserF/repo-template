// SPDX-License-Identifier: MIT
package de.faserf.desktop

import de.faserf.desktop.windows.AuthenticodeSignRequest
import de.faserf.desktop.windows.CertStoreLocation
import de.faserf.desktop.windows.CommandExecutionResult
import de.faserf.desktop.windows.DetectionRule
import de.faserf.desktop.windows.FileInspectionProvider
import de.faserf.desktop.windows.PackagingResult
import de.faserf.desktop.windows.ProcessBuilderCommandRunner
import de.faserf.desktop.windows.SapPackageCommand
import de.faserf.desktop.windows.WindowsCommandRunner
import de.faserf.desktop.windows.WindowsPackagingBridge
import de.faserf.desktop.windows.WindowsRegistry
import de.faserf.desktop.windows.WindowsRegistryLookup
import de.faserf.desktop.windows.WingetScope
import de.faserf.desktop.windows.WsbConfig
import de.faserf.desktop.windows.WsbMappedFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class WindowsPackagingBridgeTest {
    @get:Rule
    val tempDir = TemporaryFolder()

    private class FakeCommandRunner(
        private val handler: (List<String>, Long) -> CommandExecutionResult = { _, _ ->
            CommandExecutionResult(0, "ok", "")
        },
    ) : WindowsCommandRunner {
        val calls = mutableListOf<Pair<List<String>, Long>>()

        override fun run(command: List<String>, timeoutMillis: Long): CommandExecutionResult {
            calls += command to timeoutMillis
            return handler(command, timeoutMillis)
        }
    }

    private class FakeRegistryLookup : WindowsRegistryLookup {
        val strings = mutableMapOf<Triple<WindowsRegistry.Root, String, String>, String>()
        val dwords = mutableMapOf<Triple<WindowsRegistry.Root, String, String>, Long>()

        override fun exists(root: WindowsRegistry.Root, key: String, value: String): Boolean {
            val k = Triple(root, key, value)
            return k in strings || k in dwords
        }

        override fun string(root: WindowsRegistry.Root, key: String, value: String): String? =
            strings[Triple(root, key, value)]

        override fun dword(root: WindowsRegistry.Root, key: String, value: String): Long? =
            dwords[Triple(root, key, value)]
    }

    private class FakeFileInspector(
        private val files: Map<String, String?> = emptyMap(),
    ) : FileInspectionProvider {
        override fun exists(path: String): Boolean = path in files
        override fun fileVersion(path: String): String? = files[path]
    }

    @Test
    fun `non-windows host returns UnsupportedPlatform for all OS-gated operations`() {
        val runner = FakeCommandRunner()
        val bridge = WindowsPackagingBridge(commandRunner = runner, isWindows = false)

        assertTrue(bridge.evaluateDetectionRule(DetectionRule.FileDetectionRule("C:\\app.exe")) is PackagingResult.UnsupportedPlatform)
        assertTrue(bridge.evaluateDetectionRule(DetectionRule.MsiProductCodeRule("{12345678-1234-1234-1234-1234567890AB}")) is PackagingResult.UnsupportedPlatform)
        assertTrue(
            bridge.signScript(
                AuthenticodeSignRequest(
                    scriptPath = "C:\\sign.ps1",
                    certThumbprint = "0123456789ABCDEF0123456789ABCDEF01234567",
                ),
            ) is PackagingResult.UnsupportedPlatform,
        )
        assertTrue(bridge.wingetInstall("Vendor.App") is PackagingResult.UnsupportedPlatform)
        assertTrue(bridge.wingetList("Vendor") is PackagingResult.UnsupportedPlatform)
        assertTrue(bridge.wingetValidate("C:\\manifest") is PackagingResult.UnsupportedPlatform)
        assertTrue(bridge.discoverHelpSwitches("C:\\setup.exe") is PackagingResult.UnsupportedPlatform)
        assertTrue(bridge.launchSandbox("C:\\test.wsb") is PackagingResult.UnsupportedPlatform)
        assertTrue(bridge.runNwSapSetupAdmin(SapPackageCommand.ListPackages("C:\\sap")) is PackagingResult.UnsupportedPlatform)
        assertTrue("No subprocesses should execute on non-Windows", runner.calls.isEmpty())
    }

    @Test
    fun `file detection rules check existence exact version and min version`() {
        val files = FakeFileInspector(mapOf("C:\\App\\app.exe" to "2.10.1"))
        val bridge = WindowsPackagingBridge(fileInspector = files, isWindows = true)

        val missing = bridge.evaluateDetectionRule(DetectionRule.FileDetectionRule("C:\\App\\missing.exe")) as PackagingResult.Ok
        assertFalse(missing.value.detected)

        val existsOnly = bridge.evaluateDetectionRule(DetectionRule.FileDetectionRule("C:\\App\\app.exe")) as PackagingResult.Ok
        assertTrue(existsOnly.value.detected)

        val exactOk = bridge.evaluateDetectionRule(DetectionRule.FileDetectionRule("C:\\App\\app.exe", exactVersion = "2.10.1.0")) as PackagingResult.Ok
        assertTrue(exactOk.value.detected)

        val exactFail = bridge.evaluateDetectionRule(DetectionRule.FileDetectionRule("C:\\App\\app.exe", exactVersion = "2.9.0")) as PackagingResult.Ok
        assertFalse(exactFail.value.detected)

        val minOk = bridge.evaluateDetectionRule(DetectionRule.FileDetectionRule("C:\\App\\app.exe", minVersion = "2.9.9")) as PackagingResult.Ok
        assertTrue(minOk.value.detected)

        val minFail = bridge.evaluateDetectionRule(DetectionRule.FileDetectionRule("C:\\App\\app.exe", minVersion = "3.0")) as PackagingResult.Ok
        assertFalse(minFail.value.detected)

        val badVersion = bridge.evaluateDetectionRule(DetectionRule.FileDetectionRule("C:\\App\\app.exe", minVersion = "not-a-ver"))
        assertTrue(badVersion is PackagingResult.Failure)
    }

    @Test
    fun `registry and msi detection rules validate guid and check uninstall hives`() {
        val reg = FakeRegistryLookup()
        val guid = "{12345678-1234-1234-1234-1234567890AB}"
        reg.strings[Triple(WindowsRegistry.Root.LOCAL_MACHINE, "SOFTWARE\\Vendor\\App", "Version")] = "1.4.2"
        reg.dwords[Triple(WindowsRegistry.Root.CURRENT_USER, "SOFTWARE\\Vendor\\App", "Enabled")] = 1L
        reg.strings[Triple(
            WindowsRegistry.Root.LOCAL_MACHINE,
            "SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\$guid",
            "DisplayName",
        )] = "Demo Package"

        val bridge = WindowsPackagingBridge(registryLookup = reg, isWindows = true)

        val regMatch = bridge.evaluateDetectionRule(
            DetectionRule.RegistryDetectionRule(WindowsRegistry.Root.LOCAL_MACHINE, "SOFTWARE\\Vendor\\App", "Version", "1.4.2"),
        ) as PackagingResult.Ok
        assertTrue(regMatch.value.detected)

        val regDword = bridge.evaluateDetectionRule(
            DetectionRule.RegistryDetectionRule(WindowsRegistry.Root.CURRENT_USER, "SOFTWARE\\Vendor\\App", "Enabled", "1"),
        ) as PackagingResult.Ok
        assertTrue(regDword.value.detected)

        val regMissing = bridge.evaluateDetectionRule(
            DetectionRule.RegistryDetectionRule(WindowsRegistry.Root.LOCAL_MACHINE, "SOFTWARE\\Vendor\\App", "Missing"),
        ) as PackagingResult.Ok
        assertFalse(regMissing.value.detected)

        val msiFound = bridge.evaluateDetectionRule(DetectionRule.MsiProductCodeRule(guid)) as PackagingResult.Ok
        assertTrue(msiFound.value.detected)
        assertEquals("Demo Package", msiFound.value.observedValue)

        val msiNotFound = bridge.evaluateDetectionRule(
            DetectionRule.MsiProductCodeRule("{AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE}"),
        ) as PackagingResult.Ok
        assertFalse(msiNotFound.value.detected)

        val msiInvalid = bridge.evaluateDetectionRule(DetectionRule.MsiProductCodeRule("not-a-guid; calc.exe"))
        assertTrue(msiInvalid is PackagingResult.Failure)
    }

    @Test
    fun `authenticode command escapes single quotes and rejects injection`() {
        val thumb = "0123 4567 89AB CDEF 0123 4567 89AB CDEF 0123 4567"
        val cmdStore = WindowsPackagingBridge.buildAuthenticodeCommand(
            AuthenticodeSignRequest(
                scriptPath = "C:\\Users\\O'Reilly\\deploy.ps1",
                certThumbprint = thumb,
                certStoreLocation = CertStoreLocation.LOCAL_MACHINE,
                timestampUrl = "https://timestamp.example.com/rfc3161",
            ),
        )
        val psStore = cmdStore.last()
        assertEquals("powershell.exe", cmdStore.first())
        assertTrue(psStore.contains("Cert:\\LocalMachine\\My\\0123456789ABCDEF0123456789ABCDEF01234567"))
        assertTrue(psStore.contains("C:\\Users\\O''Reilly\\deploy.ps1"))
        assertTrue(psStore.contains("-TimestampServer 'https://timestamp.example.com/rfc3161'"))

        val pfxReq = AuthenticodeSignRequest(
            scriptPath = "C:\\sign.ps1",
            pfxPath = "C:\\certs\\team's.pfx",
            pfxPassword = "p'ass",
        )
        assertFalse(pfxReq.toString().contains("p'ass"))
        val psPfx = WindowsPackagingBridge.buildAuthenticodeCommand(pfxReq).last()
        assertTrue(psPfx.contains("C:\\certs\\team''s.pfx"))
        assertTrue(psPfx.contains("-String 'p''ass' -AsPlainText -Force"))

        assertThrowsIllegalArgument {
            WindowsPackagingBridge.buildAuthenticodeCommand(AuthenticodeSignRequest("C:\\a.ps1"))
        }
        assertThrowsIllegalArgument {
            WindowsPackagingBridge.buildAuthenticodeCommand(
                AuthenticodeSignRequest("C:\\a.ps1", certThumbprint = "INVALID;Remove-Item"),
            )
        }
        assertThrowsIllegalArgument {
            WindowsPackagingBridge.buildAuthenticodeCommand(
                AuthenticodeSignRequest("C:\\a.ps1\nwhoami", pfxPath = "C:\\a.pfx"),
            )
        }
        assertThrowsIllegalArgument {
            WindowsPackagingBridge.buildAuthenticodeCommand(
                AuthenticodeSignRequest(
                    scriptPath = "C:\\a.ps1",
                    pfxPath = "C:\\a.pfx",
                    timestampUrl = "https://ts.example.com;calc.exe",
                ),
            )
        }

        val runner = FakeCommandRunner { _, _ -> CommandExecutionResult(0, "Status : Valid", "") }
        val bridge = WindowsPackagingBridge(commandRunner = runner, isWindows = true)
        assertTrue(bridge.signScript(pfxReq) is PackagingResult.Ok)
        assertEquals(1, runner.calls.size)
    }

    @Test
    fun `winget builders produce strict argument arrays and reject flag injection`() {
        assertEquals(
            listOf(
                "winget.exe", "install", "--id", "Vendor.MyApp", "--exact",
                "--accept-package-agreements", "--accept-source-agreements",
                "--silent", "--scope", "machine",
            ),
            WindowsPackagingBridge.buildWingetInstallArgs("Vendor.MyApp", silent = true, scope = WingetScope.MACHINE),
        )
        assertEquals(
            listOf("winget.exe", "list", "--accept-source-agreements", "--query", "My App"),
            WindowsPackagingBridge.buildWingetListArgs("My App"),
        )
        assertEquals(
            listOf("winget.exe", "validate", "--manifest", "C:\\manifests\\Vendor.MyApp"),
            WindowsPackagingBridge.buildWingetValidateArgs("C:\\manifests\\Vendor.MyApp"),
        )
        assertThrowsIllegalArgument { WindowsPackagingBridge.buildWingetInstallArgs("--override evil") }
        assertThrowsIllegalArgument { WindowsPackagingBridge.buildWingetListArgs("--source evil") }
        assertThrowsIllegalArgument { WindowsPackagingBridge.buildWingetValidateArgs("-manifest") }

        val runner = FakeCommandRunner()
        val bridge = WindowsPackagingBridge(commandRunner = runner, isWindows = true)
        assertTrue(bridge.wingetInstall("Vendor.MyApp", scope = WingetScope.USER) is PackagingResult.Ok)
        assertTrue(bridge.wingetList() is PackagingResult.Ok)
        assertTrue(bridge.wingetValidate("C:\\manifests") is PackagingResult.Ok)
        assertEquals(3, runner.calls.size)
    }

    @Test
    fun `help switch discovery probes all 15 flags with timeout handling`() {
        assertEquals(15, WindowsPackagingBridge.HELP_SWITCH_CANDIDATES.size)
        val runner = FakeCommandRunner { cmd, _ ->
            when (cmd[1]) {
                "/?" -> CommandExecutionResult(0, "Usage: setup.exe [options]", "")
                "/s" -> CommandExecutionResult(-1, "", "", timedOut = true)
                else -> CommandExecutionResult(1, "", "")
            }
        }
        val bridge = WindowsPackagingBridge(commandRunner = runner, isWindows = true)
        val result = bridge.discoverHelpSwitches("C:\\Temp\\setup.exe", perFlagTimeoutMillis = 2_500L) as PackagingResult.Ok

        assertEquals(15, result.value.size)
        assertEquals(WindowsPackagingBridge.HELP_SWITCH_CANDIDATES, result.value.map { it.flag })
        assertTrue(runner.calls.all { it.second == 2_500L })
        assertTrue(result.value.first { it.flag == "/?" }.hasOutput)
        assertTrue(result.value.first { it.flag == "/s" }.timedOut)
        assertFalse(result.value.first { it.flag == "/s" }.hasOutput)
    }

    @Test
    fun `wsb xml escapes special characters writes utf8 and launches sandbox`() {
        val config = WsbConfig(
            mappedFolders = listOf(
                WsbMappedFolder(
                    hostFolder = "C:\\Pkg & Test <1>",
                    sandboxFolder = "C:\\Users\\WDAGUtilityAccount\\Desktop\\In",
                    readOnly = true,
                ),
            ),
            networking = false,
            vGpu = true,
            memoryInMb = 4096,
            logonCommand = "cmd /c \"C:\\In\\run.cmd\" & exit",
        )
        val xml = WindowsPackagingBridge.buildWsbXml(config)
        assertTrue(xml.contains("<VGpu>Enable</VGpu>"))
        assertTrue(xml.contains("<Networking>Disable</Networking>"))
        assertTrue(xml.contains("<MemoryInMB>4096</MemoryInMB>"))
        assertTrue(xml.contains("<HostFolder>C:\\Pkg &amp; Test &lt;1&gt;</HostFolder>"))
        assertTrue(xml.contains("<ReadOnly>true</ReadOnly>"))
        assertTrue(xml.contains("<Command>cmd /c &quot;C:\\In\\run.cmd&quot; &amp; exit</Command>"))

        val wsbFile = tempDir.root.toPath().resolve("sandbox/test.wsb")
        WindowsPackagingBridge.writeWsbFile(wsbFile, config)
        assertEquals(xml, Files.readString(wsbFile, StandardCharsets.UTF_8))

        val runner = FakeCommandRunner()
        val bridge = WindowsPackagingBridge(commandRunner = runner, isWindows = true)
        assertTrue(bridge.launchSandbox("C:\\Temp\\test.wsb") is PackagingResult.Ok)
        assertEquals(listOf("WindowsSandbox.exe", "C:\\Temp\\test.wsb"), runner.calls.single().first)
        assertTrue(bridge.launchSandbox("C:\\Temp\\not-wsb.txt") is PackagingResult.Failure)
    }

    @Test
    fun `sap NwSapSetupAdmin builds validated command arrays and executes`() {
        val singleArgs = WindowsPackagingBridge.buildNwSapSetupAdminArgs(
            command = SapPackageCommand.SingleFileInstaller(
                sourceServerDir = "C:\\SAP\\Server",
                outputPath = "C:\\SAP\\Out\\client.exe",
                packages = listOf("SAPGUI", "BI_AddOn"),
                silent = true,
            ),
        )
        assertEquals(
            listOf(
                "NwSapSetupAdmin.exe", "/create",
                "/source=C:\\SAP\\Server", "/target=C:\\SAP\\Out\\client.exe",
                "/package=SAPGUI,BI_AddOn", "/silent",
            ),
            singleArgs,
        )
        assertEquals(
            listOf("NwSapSetupAdmin.exe", "/merge", "/source=C:\\SAP\\Patch", "/target=C:\\SAP\\Server"),
            WindowsPackagingBridge.buildNwSapSetupAdminArgs(
                command = SapPackageCommand.MergeUpdates("C:\\SAP\\Patch", "C:\\SAP\\Server"),
            ),
        )
        assertEquals(
            listOf("NwSapSetupAdmin.exe", "/listpackages", "/server=C:\\SAP\\Server"),
            WindowsPackagingBridge.buildNwSapSetupAdminArgs(
                command = SapPackageCommand.ListPackages("C:\\SAP\\Server"),
            ),
        )
        assertThrowsIllegalArgument {
            WindowsPackagingBridge.buildNwSapSetupAdminArgs(
                command = SapPackageCommand.SingleFileInstaller("C:\\a", "C:\\b", packages = listOf("bad pkg;id")),
            )
        }
        assertThrowsIllegalArgument {
            ProcessBuilderCommandRunner().run(emptyList(), 1_000L)
        }

        val runner = FakeCommandRunner()
        val bridge = WindowsPackagingBridge(commandRunner = runner, isWindows = true)
        assertTrue(bridge.runNwSapSetupAdmin(SapPackageCommand.ListPackages("C:\\SAP\\Server")) is PackagingResult.Ok)
        assertEquals(listOf("NwSapSetupAdmin.exe", "/listpackages", "/server=C:\\SAP\\Server"), runner.calls.single().first)
    }

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException", threw)
    }
}
