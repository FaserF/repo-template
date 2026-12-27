// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsSwitchCraftEnhancementsTest {
    @Test
    fun sapAdminArgsUseAuthenticFlags() {
        val sfu = WindowsPackagingBridge.buildNwSapSetupAdminArgs(
            command = SapPackageCommand.SingleFileInstaller(
                sourceServerDir = "C:\\SapServer",
                outputPath = "C:\\Out\\SapGui.exe",
                packages = listOf("SAPGUI"),
                silent = true,
            ),
        )
        assertTrue(sfu.contains("/CreateSFU:C:\\Out\\SapGui.exe"))
        assertTrue(sfu.contains("/Package:SAPGUI"))
        assertTrue(sfu.contains("/Silent"))

        val merge = WindowsPackagingBridge.buildNwSapSetupAdminArgs(
            command = SapPackageCommand.MergeUpdates("C:\\Patch", "C:\\SapServer"),
        )
        assertTrue(merge.contains("/UpdateServer"))
        assertTrue(merge.contains("/dest=C:\\SapServer"))
        assertTrue(merge.contains("/source=C:\\Patch"))
    }

    @Test
    fun powerShellDetectionRuleRunsViaEncodedCommand() {
        var seenArgs: List<String> = emptyList()
        val fakeRunner = object : WindowsCommandRunner {
            override fun run(command: List<String>, timeoutMillis: Long): CommandExecutionResult {
                seenArgs = command
                return CommandExecutionResult(exitCode = 0, stdout = "Installed", stderr = "")
            }
        }
        val bridge = WindowsPackagingBridge(commandRunner = fakeRunner, isWindows = true)
        val res = bridge.evaluateDetectionRule(DetectionRule.PowerShellDetectionRule("Write-Output Installed"))
        assertTrue(res is PackagingResult.Ok)
        assertTrue((res as PackagingResult.Ok).value.detected)
        assertTrue(seenArgs.contains("-EncodedCommand"))
    }
}
