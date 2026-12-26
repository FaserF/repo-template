// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Windows packaging automation bridge with strict argument validation, safe PowerShell/XML
 * escaping, injectable subprocess/registry adapters, and clean non-Windows guards.
 */
class WindowsPackagingBridge(
    private val commandRunner: WindowsCommandRunner = ProcessBuilderCommandRunner(),
    private val registryLookup: WindowsRegistryLookup = LiveWindowsRegistryLookup,
    private val fileInspector: FileInspectionProvider = LocalFileInspectionProvider,
    private val isWindows: Boolean = WindowsFfm.isWindowsOs(),
) {
    /** Evaluates a live [DetectionRule]; returns [PackagingResult.UnsupportedPlatform] off Windows. */
    fun evaluateDetectionRule(rule: DetectionRule): PackagingResult<DetectionEvaluation> {
        if (!isWindows) return PackagingResult.UnsupportedPlatform("evaluateDetectionRule")
        return when (rule) {
            is DetectionRule.FileDetectionRule -> evaluateFileRule(rule)
            is DetectionRule.RegistryDetectionRule -> evaluateRegistryRule(rule)
            is DetectionRule.MsiProductCodeRule -> evaluateMsiRule(rule)
            is DetectionRule.PowerShellDetectionRule -> evaluatePowerShellRule(rule)
        }
    }

    private fun evaluatePowerShellRule(rule: DetectionRule.PowerShellDetectionRule): PackagingResult<DetectionEvaluation> {
        if (rule.script.isBlank()) {
            return PackagingResult.Failure("evaluateDetectionRule", "PowerShell detection script must not be blank")
        }
        val encoded = java.util.Base64.getEncoder().encodeToString(rule.script.toByteArray(StandardCharsets.UTF_16LE))
        val res = commandRunner.run(
            listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-EncodedCommand", encoded),
            timeoutMillis = rule.timeoutMillis.coerceIn(1_000L, 120_000L),
        )
        val detected = res.isSuccess && res.stdout.isNotBlank()
        val detail = if (detected) "PowerShell detection matched" else "PowerShell detection did not match (exit=${res.exitCode})"
        return PackagingResult.Ok(DetectionEvaluation(detected, detail, res.stdout.trim().take(200).ifBlank { null }))
    }

    private fun evaluateFileRule(rule: DetectionRule.FileDetectionRule): PackagingResult<DetectionEvaluation> {
        if (rule.path.isBlank() || hasControlChars(rule.path)) {
            return PackagingResult.Failure("evaluateDetectionRule", "Invalid file path")
        }
        if (!fileInspector.exists(rule.path)) return PackagingResult.Ok(DetectionEvaluation(false, "File not found: ${rule.path}"))
        if (rule.exactVersion == null && rule.minVersion == null) return PackagingResult.Ok(DetectionEvaluation(true, "File exists: ${rule.path}"))
        val observed = fileInspector.fileVersion(rule.path)
            ?: return PackagingResult.Ok(DetectionEvaluation(false, "File version unavailable: ${rule.path}"))
        val (target, expectedOp) = if (rule.exactVersion != null) rule.exactVersion to 0 else rule.minVersion!! to 1
        val cmp = compareVersions(observed, target)
            ?: return PackagingResult.Failure("evaluateDetectionRule", "Invalid version comparison: $observed vs $target")
        val ok = if (expectedOp == 0) cmp == 0 else cmp >= 0
        val label = if (expectedOp == 0) "Exact version check ($observed == $target)" else "Minimum version check ($observed >= $target)"
        return PackagingResult.Ok(DetectionEvaluation(ok, label, observed))
    }

    private fun evaluateRegistryRule(rule: DetectionRule.RegistryDetectionRule): PackagingResult<DetectionEvaluation> {
        if (rule.keyPath.isBlank() || hasControlChars(rule.keyPath) || hasControlChars(rule.valueName)) {
            return PackagingResult.Failure("evaluateDetectionRule", "Invalid registry path or value name")
        }
        val exists = registryLookup.exists(rule.root, rule.keyPath, rule.valueName)
        if (!exists) {
            return PackagingResult.Ok(DetectionEvaluation(false, "Registry value missing: ${rule.root}\\${rule.keyPath}\\${rule.valueName}"))
        }
        if (rule.checkExistsOnly || rule.expectedValue == null) {
            return PackagingResult.Ok(DetectionEvaluation(true, "Registry value exists"))
        }
        val observed = registryLookup.string(rule.root, rule.keyPath, rule.valueName)
            ?: registryLookup.dword(rule.root, rule.keyPath, rule.valueName)?.toString()
        val match = observed == rule.expectedValue
        return PackagingResult.Ok(
            DetectionEvaluation(match, if (match) "Registry value matched" else "Registry value mismatch", observed),
        )
    }

    private fun evaluateMsiRule(rule: DetectionRule.MsiProductCodeRule): PackagingResult<DetectionEvaluation> {
        val normalized = rule.productCode.trim()
        if (!MSI_GUID_REGEX.matches(normalized)) {
            return PackagingResult.Failure("evaluateDetectionRule", "Invalid MSI product code GUID: $normalized")
        }
        val hives = listOf(
            WindowsRegistry.Root.LOCAL_MACHINE to "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\$normalized",
            WindowsRegistry.Root.LOCAL_MACHINE to "SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\$normalized",
            WindowsRegistry.Root.CURRENT_USER to "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\$normalized",
        )
        val probeValues = listOf("DisplayName", "DisplayVersion", "UninstallString", "InstallLocation", "")
        for ((root, keyPath) in hives) {
            val found = probeValues.any { value -> registryLookup.exists(root, keyPath, value) }
            if (found) {
                val displayName = registryLookup.string(root, keyPath, "DisplayName")
                return PackagingResult.Ok(
                    DetectionEvaluation(true, "MSI product code found in $root\\$keyPath", displayName ?: normalized),
                )
            }
        }
        return PackagingResult.Ok(DetectionEvaluation(false, "MSI product code not registered: $normalized"))
    }

    /** Executes `Set-AuthenticodeSignature` via PowerShell; guarded off Windows. */
    fun signScript(request: AuthenticodeSignRequest): PackagingResult<CommandExecutionResult> {
        if (!isWindows) return PackagingResult.UnsupportedPlatform("signScript")
        val cmd = try {
            buildAuthenticodeCommand(request)
        } catch (ex: IllegalArgumentException) {
            return PackagingResult.Failure("signScript", ex.message ?: "Invalid signing request")
        }
        val res = commandRunner.run(cmd)
        return if (res.isSuccess) PackagingResult.Ok(res)
        else PackagingResult.Failure("signScript", "Authenticode signing failed", res.exitCode, res.stderr.ifBlank { res.stdout })
    }

    /** Runs `winget.exe install` using strict argument arrays. */
    fun wingetInstall(id: String, silent: Boolean = true, scope: WingetScope? = null): PackagingResult<CommandExecutionResult> =
        runWinget("wingetInstall") { buildWingetInstallArgs(id = id, silent = silent, scope = scope) }

    /** Runs `winget.exe list` using strict argument arrays. */
    fun wingetList(query: String? = null): PackagingResult<CommandExecutionResult> =
        runWinget("wingetList") { buildWingetListArgs(query = query) }

    /** Runs `winget.exe validate` using strict argument arrays. */
    fun wingetValidate(manifestDir: String): PackagingResult<CommandExecutionResult> =
        runWinget("wingetValidate") { buildWingetValidateArgs(manifestDir = manifestDir) }

    private fun runWinget(operation: String, buildArgs: () -> List<String>): PackagingResult<CommandExecutionResult> {
        if (!isWindows) return PackagingResult.UnsupportedPlatform(operation)
        val args = try {
            buildArgs()
        } catch (ex: IllegalArgumentException) {
            return PackagingResult.Failure(operation, ex.message ?: "Invalid winget arguments")
        }
        return PackagingResult.Ok(commandRunner.run(args))
    }

    /** Probes all 15 standard help/silent flags sequentially with a strict per-flag timeout. */
    fun discoverHelpSwitches(
        executablePath: String,
        perFlagTimeoutMillis: Long = DEFAULT_HELP_FLAG_TIMEOUT_MILLIS,
    ): PackagingResult<List<HelpSwitchCapture>> {
        if (!isWindows) return PackagingResult.UnsupportedPlatform("discoverHelpSwitches")
        if (executablePath.isBlank() || hasControlChars(executablePath)) {
            return PackagingResult.Failure("discoverHelpSwitches", "Invalid executable path")
        }
        if (perFlagTimeoutMillis <= 0L) {
            return PackagingResult.Failure("discoverHelpSwitches", "perFlagTimeoutMillis must be positive")
        }
        val captures = HELP_SWITCH_CANDIDATES.map { flag ->
            val res = commandRunner.run(listOf(executablePath, flag), timeoutMillis = perFlagTimeoutMillis)
            HelpSwitchCapture(flag, res.exitCode, res.stdout, res.stderr, res.timedOut)
        }
        return PackagingResult.Ok(captures)
    }

    /** Writes a `.wsb` XML file as UTF-8 and launches `WindowsSandbox.exe`. */
    fun launchSandbox(wsbPath: String): PackagingResult<CommandExecutionResult> {
        if (!isWindows) return PackagingResult.UnsupportedPlatform("launchSandbox")
        if (wsbPath.isBlank() || hasControlChars(wsbPath) || !wsbPath.endsWith(".wsb", ignoreCase = true)) {
            return PackagingResult.Failure("launchSandbox", "Path must be a valid .wsb file")
        }
        return PackagingResult.Ok(commandRunner.run(listOf("WindowsSandbox.exe", wsbPath)))
    }

    /** Executes an SAP `NwSapSetupAdmin` operation using validated argument arrays. */
    fun runNwSapSetupAdmin(
        command: SapPackageCommand,
        executablePath: String = DEFAULT_SAP_ADMIN_EXE,
        timeoutMillis: Long = DEFAULT_SAP_TIMEOUT_MILLIS,
    ): PackagingResult<CommandExecutionResult> {
        if (!isWindows) return PackagingResult.UnsupportedPlatform("runNwSapSetupAdmin")
        val args = try {
            buildNwSapSetupAdminArgs(executablePath = executablePath, command = command)
        } catch (ex: IllegalArgumentException) {
            return PackagingResult.Failure("runNwSapSetupAdmin", ex.message ?: "Invalid NwSapSetupAdmin arguments")
        }
        return PackagingResult.Ok(commandRunner.run(args, timeoutMillis = timeoutMillis))
    }

    companion object {
        const val DEFAULT_HELP_FLAG_TIMEOUT_MILLIS = 5_000L
        const val DEFAULT_SAP_TIMEOUT_MILLIS = 120_000L
        const val DEFAULT_SAP_ADMIN_EXE = "NwSapSetupAdmin.exe"

        val MSI_GUID_REGEX = Regex("^\\{[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}\\}$")
        private val THUMBPRINT_REGEX = Regex("^[0-9A-Fa-f]{40}([0-9A-Fa-f]{24})?$")
        private val WINGET_ID_REGEX = Regex("^[A-Za-z0-9._-]+$")
        private val SAP_PACKAGE_REGEX = Regex("^[A-Za-z0-9._-]+$")
        private val VERSION_REGEX = Regex("^[0-9]+(\\.[0-9]+)*$")

        val HELP_SWITCH_CANDIDATES: List<String> = listOf(
            "/?", "-?", "/h", "-h", "/help", "--help", "-help",
            "/s", "-s", "/S", "/silent", "--silent", "/verysilent", "/q", "/qn",
        )

        /** Escapes a value for use inside a PowerShell single-quoted literal and rejects control chars. */
        fun escapePowerShellSingleQuoted(value: String): String {
            require(!hasControlChars(value)) { "Value contains illegal control characters" }
            return value.replace("'", "''")
        }

        /** Builds a safe `powershell.exe` command array invoking `Set-AuthenticodeSignature`. */
        fun buildAuthenticodeCommand(request: AuthenticodeSignRequest): List<String> {
            require(request.scriptPath.isNotBlank()) { "scriptPath must not be blank" }
            val hasThumb = !request.certThumbprint.isNullOrBlank()
            val hasPfx = !request.pfxPath.isNullOrBlank()
            require(hasThumb xor hasPfx) { "Provide exactly one of certThumbprint or pfxPath" }

            val escapedScript = escapePowerShellSingleQuoted(request.scriptPath)
            val d = '$'
            val certSnippet = if (hasThumb) {
                val cleaned = request.certThumbprint.replace(" ", "").trim()
                require(THUMBPRINT_REGEX.matches(cleaned)) { "Invalid certificate thumbprint format" }
                "${d}cert = Get-Item -LiteralPath '${request.certStoreLocation.psDrivePrefix}\\$cleaned' -ErrorAction Stop"
            } else {
                val escapedPfx = escapePowerShellSingleQuoted(request.pfxPath!!)
                if (request.pfxPassword != null) {
                    val escapedPwd = escapePowerShellSingleQuoted(request.pfxPassword)
                    "${d}sec = ConvertTo-SecureString -String '$escapedPwd' -AsPlainText -Force; " +
                        "${d}cert = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2('$escapedPfx', ${d}sec)"
                } else {
                    "${d}cert = New-Object System.Security.Cryptography.X509Certificates.X509Certificate2('$escapedPfx')"
                }
            }

            val timestampClause = if (!request.timestampUrl.isNullOrBlank()) {
                val url = validateTimestampUrl(request.timestampUrl)
                " -TimestampServer '${escapePowerShellSingleQuoted(url)}'"
            } else {
                ""
            }

            val psScript = "${d}ErrorActionPreference = 'Stop'; $certSnippet; " +
                "Set-AuthenticodeSignature -FilePath '$escapedScript' -Certificate ${d}cert$timestampClause"
            return listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", psScript)
        }

        /** Builds strict `winget.exe install` argument array. */
        fun buildWingetInstallArgs(id: String, silent: Boolean = true, scope: WingetScope? = null): List<String> {
            val trimmed = id.trim()
            require(trimmed.isNotEmpty() && !trimmed.startsWith("-") && WINGET_ID_REGEX.matches(trimmed)) {
                "Invalid winget package id: $id"
            }
            return buildList {
                addAll(listOf("winget.exe", "install", "--id", trimmed, "--exact", "--accept-package-agreements", "--accept-source-agreements"))
                if (silent) add("--silent")
                if (scope != null) addAll(listOf("--scope", scope.cliValue))
            }
        }

        /** Builds strict `winget.exe list` argument array. */
        fun buildWingetListArgs(query: String? = null): List<String> = buildList {
            addAll(listOf("winget.exe", "list", "--accept-source-agreements"))
            if (!query.isNullOrBlank()) {
                val trimmed = query.trim()
                require(!hasControlChars(trimmed) && !trimmed.startsWith("-")) { "Invalid winget query" }
                addAll(listOf("--query", trimmed))
            }
        }

        /** Builds strict `winget.exe validate` argument array. */
        fun buildWingetValidateArgs(manifestDir: String): List<String> {
            require(manifestDir.isNotBlank() && !hasControlChars(manifestDir) && !manifestDir.trim().startsWith("-")) {
                "Invalid winget manifest directory"
            }
            return listOf("winget.exe", "validate", "--manifest", manifestDir)
        }

        /** Serializes a [WsbConfig] into a properly XML-escaped Windows Sandbox `.wsb` document. */
        fun buildWsbXml(config: WsbConfig): String {
            config.memoryInMb?.let { require(it > 0) { "memoryInMb must be positive" } }
            return buildString {
                appendLine("<Configuration>")
                appendLine("  <VGpu>${if (config.vGpu) "Enable" else "Disable"}</VGpu>")
                appendLine("  <Networking>${if (config.networking) "Enable" else "Disable"}</Networking>")
                config.memoryInMb?.let { appendLine("  <MemoryInMB>$it</MemoryInMB>") }
                if (config.mappedFolders.isNotEmpty()) {
                    appendLine("  <MappedFolders>")
                    for (folder in config.mappedFolders) {
                        require(folder.hostFolder.isNotBlank() && !hasControlChars(folder.hostFolder)) {
                            "Mapped folder hostFolder must be non-blank without control characters"
                        }
                        appendLine("    <MappedFolder>")
                        appendLine("      <HostFolder>${WindowsToastBridge.escapeXml(folder.hostFolder)}</HostFolder>")
                        if (!folder.sandboxFolder.isNullOrBlank()) {
                            require(!hasControlChars(folder.sandboxFolder)) { "Invalid sandboxFolder" }
                            appendLine("      <SandboxFolder>${WindowsToastBridge.escapeXml(folder.sandboxFolder)}</SandboxFolder>")
                        }
                        appendLine("      <ReadOnly>${folder.readOnly}</ReadOnly>")
                        appendLine("    </MappedFolder>")
                    }
                    appendLine("  </MappedFolders>")
                }
                if (!config.logonCommand.isNullOrBlank()) {
                    require(!hasControlChars(config.logonCommand)) { "Invalid logonCommand" }
                    appendLine("  <LogonCommand>")
                    appendLine("    <Command>${WindowsToastBridge.escapeXml(config.logonCommand)}</Command>")
                    appendLine("  </LogonCommand>")
                }
                append("</Configuration>")
            }
        }

        /** Writes [buildWsbXml] output to [path] using explicit UTF-8 encoding. */
        fun writeWsbFile(path: Path, config: WsbConfig): Path {
            path.parent?.let { Files.createDirectories(it) }
            Files.writeString(path, buildWsbXml(config), StandardCharsets.UTF_8)
            return path
        }

        /** Builds validated argument arrays for authentic SAP `NwSapSetupAdmin` CLI flags. */
        fun buildNwSapSetupAdminArgs(
            executablePath: String = DEFAULT_SAP_ADMIN_EXE,
            command: SapPackageCommand,
        ): List<String> {
            validateSafePath(executablePath, "executablePath")
            return when (command) {
                is SapPackageCommand.SingleFileInstaller -> {
                    validateSafePath(command.sourceServerDir, "sourceServerDir")
                    validateSafePath(command.outputPath, "outputPath")
                    command.packages.forEach { require(SAP_PACKAGE_REGEX.matches(it)) { "Invalid SAP package name: $it" } }
                    buildList {
                        add(executablePath)
                        add("/CreateSFU:${command.outputPath}")
                        if (command.packages.isNotEmpty()) add("/Package:${command.packages.joinToString(",")}")
                        add("/Source=${command.sourceServerDir}")
                        if (command.silent) add("/Silent")
                    }
                }
                is SapPackageCommand.MergeUpdates -> {
                    validateSafePath(command.sourceUpdateDir, "sourceUpdateDir")
                    validateSafePath(command.targetServerDir, "targetServerDir")
                    listOf(
                        executablePath,
                        "/UpdateServer",
                        "/dest=${command.targetServerDir}",
                        "/source=${command.sourceUpdateDir}",
                        "/Silent",
                    )
                }
                is SapPackageCommand.ListPackages -> {
                    validateSafePath(command.serverDir, "serverDir")
                    listOf(executablePath, "/checkserver", "/server=${command.serverDir}")
                }
            }
        }

        /** Compares dotted numeric versions; returns `null` if either string is malformed. */
        fun compareVersions(left: String, right: String): Int? {
            val l = left.trim()
            val r = right.trim()
            if (!VERSION_REGEX.matches(l) || !VERSION_REGEX.matches(r)) return null
            val lp = l.split('.').map { it.toLongOrNull() ?: return null }
            val rp = r.split('.').map { it.toLongOrNull() ?: return null }
            val maxLen = maxOf(lp.size, rp.size)
            for (i in 0 until maxLen) {
                val lv = lp.getOrElse(i) { 0L }
                val rv = rp.getOrElse(i) { 0L }
                if (lv != rv) return lv.compareTo(rv)
            }
            return 0
        }

        private fun validateTimestampUrl(raw: String): String {
            val trimmed = raw.trim()
            require(!hasControlChars(trimmed) && !trimmed.contains(";") && !trimmed.contains("`") && !trimmed.contains("$")) {
                "Invalid characters in timestampUrl"
            }
            val uri = runCatching { URI(trimmed) }.getOrNull()
                ?: throw IllegalArgumentException("Malformed timestampUrl: $raw")
            require(uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) {
                "timestampUrl must use http or https scheme"
            }
            require(!uri.host.isNullOrBlank()) { "timestampUrl must include a host" }
            return trimmed
        }

        private fun validateSafePath(value: String, label: String) {
            require(value.isNotBlank() && !hasControlChars(value) && !value.contains("\"")) {
                "Invalid $label"
            }
        }

        private fun hasControlChars(value: String): Boolean =
            value.any { it == '\u0000' || it == '\r' || it == '\n' }
    }
}
