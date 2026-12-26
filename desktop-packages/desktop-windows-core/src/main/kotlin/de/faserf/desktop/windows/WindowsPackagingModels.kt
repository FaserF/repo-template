// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Result of executing a local Windows command via [WindowsCommandRunner]. */
data class CommandExecutionResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
) {
    val isSuccess: Boolean get() = !timedOut && exitCode == 0
}

/** Structured outcome returned by [WindowsPackagingBridge] operations. */
sealed interface PackagingResult<out T> {
    data class Ok<T>(val value: T) : PackagingResult<T>

    data class UnsupportedPlatform(
        val operation: String,
        val message: String = "Operation '$operation' requires Windows",
    ) : PackagingResult<Nothing>

    data class Failure(
        val operation: String,
        val message: String,
        val exitCode: Int? = null,
        val detail: String = "",
    ) : PackagingResult<Nothing>
}

/** Abstraction over subprocess execution for deterministic unit testing. */
interface WindowsCommandRunner {
    fun run(command: List<String>, timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS): CommandExecutionResult

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 30_000L
    }
}

/** Default [WindowsCommandRunner] backed by [ProcessBuilder] with UTF-8 decoding and timeouts. */
class ProcessBuilderCommandRunner : WindowsCommandRunner {
    override fun run(command: List<String>, timeoutMillis: Long): CommandExecutionResult {
        require(command.isNotEmpty()) { "Command must not be empty" }
        require(timeoutMillis > 0L) { "Timeout must be positive" }
        return try {
            val process = ProcessBuilder(command).start()
            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()
            val outThread = Thread({
                process.inputStream.bufferedReader(StandardCharsets.UTF_8).use {
                    stdoutBuf.append(it.readText())
                }
            }, "win-pkg-stdout").apply { isDaemon = true; start() }
            val errThread = Thread({
                process.errorStream.bufferedReader(StandardCharsets.UTF_8).use {
                    stderrBuf.append(it.readText())
                }
            }, "win-pkg-stderr").apply { isDaemon = true; start() }

            val finished = process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                outThread.join(1_000L)
                errThread.join(1_000L)
                return CommandExecutionResult(
                    exitCode = -1,
                    stdout = stdoutBuf.toString(),
                    stderr = stderrBuf.toString().ifBlank { "Command timed out after ${timeoutMillis}ms" },
                    timedOut = true,
                )
            }
            outThread.join(2_000L)
            errThread.join(2_000L)
            CommandExecutionResult(
                exitCode = process.exitValue(),
                stdout = stdoutBuf.toString(),
                stderr = stderrBuf.toString(),
            )
        } catch (ex: IOException) {
            CommandExecutionResult(exitCode = -1, stdout = "", stderr = ex.message ?: "IO failure")
        }
    }
}

/** Thin lookup adapter backed by [WindowsRegistry] so tests never touch native DLLs. */
interface WindowsRegistryLookup {
    fun exists(root: WindowsRegistry.Root, key: String, value: String): Boolean
    fun string(root: WindowsRegistry.Root, key: String, value: String): String?
    fun dword(root: WindowsRegistry.Root, key: String, value: String): Long?
}

/** Default [WindowsRegistryLookup] delegating directly to [WindowsRegistry]. */
object LiveWindowsRegistryLookup : WindowsRegistryLookup {
    override fun exists(root: WindowsRegistry.Root, key: String, value: String): Boolean =
        WindowsRegistry.exists(root, key, value)

    override fun string(root: WindowsRegistry.Root, key: String, value: String): String? =
        WindowsRegistry.string(root, key, value)

    override fun dword(root: WindowsRegistry.Root, key: String, value: String): Long? =
        WindowsRegistry.dword(root, key, value)
}

/** Adapter for file existence and version inspection in [FileDetectionRule] tests. */
interface FileInspectionProvider {
    fun exists(path: String): Boolean
    fun fileVersion(path: String): String?
}

/** Default [FileInspectionProvider] checking local filesystem existence and PE version info. */
object LocalFileInspectionProvider : FileInspectionProvider {
    override fun exists(path: String): Boolean = runCatching { Files.exists(Path.of(path)) }.getOrDefault(false)
    override fun fileVersion(path: String): String? =
        runCatching { de.faserf.switchcraft.PeAndMsiBinaryHeaderInspector.inspect(Path.of(path).toFile()).fileVersion }
            .getOrNull()
}

/** Live installer detection rule specification. */
sealed interface DetectionRule {
    data class FileDetectionRule(
        val path: String,
        val exactVersion: String? = null,
        val minVersion: String? = null,
    ) : DetectionRule

    data class RegistryDetectionRule(
        val root: WindowsRegistry.Root,
        val keyPath: String,
        val valueName: String,
        val expectedValue: String? = null,
        val checkExistsOnly: Boolean = false,
    ) : DetectionRule

    data class MsiProductCodeRule(
        val productCode: String,
    ) : DetectionRule

    data class PowerShellDetectionRule(
        val script: String,
        val timeoutMillis: Long = 15_000L,
    ) : DetectionRule
}

/** Result of evaluating a single [DetectionRule]. */
data class DetectionEvaluation(
    val detected: Boolean,
    val detail: String,
    val observedValue: String? = null,
)

/** Supported PowerShell certificate store locations for Authenticode signing. */
enum class CertStoreLocation(val psDrivePrefix: String) {
    CURRENT_USER("Cert:\\CurrentUser\\My"),
    LOCAL_MACHINE("Cert:\\LocalMachine\\My"),
}

/** Parameters for PowerShell `Set-AuthenticodeSignature`. */
data class AuthenticodeSignRequest(
    val scriptPath: String,
    val certThumbprint: String? = null,
    val certStoreLocation: CertStoreLocation = CertStoreLocation.CURRENT_USER,
    val pfxPath: String? = null,
    val pfxPassword: String? = null,
    val timestampUrl: String? = null,
) {
    override fun toString(): String =
        "AuthenticodeSignRequest(scriptPath=$scriptPath, certThumbprint=$certThumbprint, " +
            "certStoreLocation=$certStoreLocation, pfxPath=$pfxPath, " +
            "pfxPassword=${if (pfxPassword != null) "***" else "null"}, timestampUrl=$timestampUrl)"
}

/** Scope option for `winget install --scope`. */
enum class WingetScope(val cliValue: String) {
    USER("user"),
    MACHINE("machine"),
}

/** Captured output for a single help-switch probe. */
data class HelpSwitchCapture(
    val flag: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean,
) {
    val hasOutput: Boolean get() = stdout.isNotBlank() || stderr.isNotBlank()
}

/** Mapped host-to-sandbox directory entry for a `.wsb` configuration file. */
data class WsbMappedFolder(
    val hostFolder: String,
    val sandboxFolder: String? = null,
    val readOnly: Boolean = true,
)

/** Windows Sandbox (`.wsb`) XML configuration model. */
data class WsbConfig(
    val mappedFolders: List<WsbMappedFolder> = emptyList(),
    val networking: Boolean = false,
    val vGpu: Boolean = true,
    val memoryInMb: Int? = null,
    val logonCommand: String? = null,
)

/** Supported SAP `NwSapSetupAdmin` operations. */
sealed interface SapPackageCommand {
    data class SingleFileInstaller(
        val sourceServerDir: String,
        val outputPath: String,
        val packages: List<String> = emptyList(),
        val silent: Boolean = false,
    ) : SapPackageCommand

    data class MergeUpdates(
        val sourceUpdateDir: String,
        val targetServerDir: String,
    ) : SapPackageCommand

    data class ListPackages(
        val serverDir: String,
    ) : SapPackageCommand
}
