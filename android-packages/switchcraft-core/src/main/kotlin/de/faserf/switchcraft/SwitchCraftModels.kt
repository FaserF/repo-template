// SPDX-License-Identifier: MIT
package de.faserf.switchcraft

/** Canonical SwitchCraft Windows Companion relay actions shared across Hub, Web, Android, and Desktop. */
enum class RelayAction(val wireName: String) {
    DETECT("detect"),
    SIGN("sign"),
    WINGET_INSTALL("winget_install"),
    WINGET_LIST("winget_list"),
    WINGET_VALIDATE("winget_validate"),
    BRUTE_FORCE_HELP("brute_force_help"),
    LAUNCH_SANDBOX("launch_sandbox"),
    SAP_ADMIN("sap_admin"),
    GPO_POLICIES("policies"),
    ;

    companion object {
        val ALL_WIRE_NAMES: List<String> = entries.map { it.wireName }

        fun fromWire(raw: String): RelayAction? =
            entries.firstOrNull { it.wireName.equals(raw.trim(), ignoreCase = true) }
    }
}

sealed interface RelayDetectionSpec {
    data class File(
        val path: String,
        val exactVersion: String? = null,
        val minVersion: String? = null,
    ) : RelayDetectionSpec

    data class Registry(
        val hive: String = "HKLM",
        val keyPath: String,
        val valueName: String,
        val expectedValue: String? = null,
        val checkExistsOnly: Boolean = false,
    ) : RelayDetectionSpec

    data class Msi(val productCode: String) : RelayDetectionSpec

    data class PowerShell(
        val script: String,
        val timeoutMillis: Long = 15_000L,
    ) : RelayDetectionSpec
}

data class RelaySignSpec(
    val scriptPath: String,
    val certThumbprint: String? = null,
    val certStore: String = "CURRENT_USER",
    val pfxPath: String? = null,
    val pfxPassword: String? = null,
    val timestampUrl: String? = null,
)

data class RelayWingetInstallSpec(
    val id: String,
    val silent: Boolean = true,
    val scope: String? = null,
)

data class RelayWingetValidateSpec(val manifestDir: String)

data class RelayBruteForceSpec(
    val executablePath: String,
    val perFlagTimeoutMillis: Long = 5_000L,
)

data class RelaySandboxMappedFolder(
    val hostFolder: String,
    val sandboxFolder: String? = null,
    val readOnly: Boolean = true,
)

data class RelaySandboxSpec(
    val mappedFolders: List<RelaySandboxMappedFolder> = emptyList(),
    val networking: Boolean = false,
    val vGpu: Boolean = true,
    val memoryInMb: Int? = null,
    val logonCommand: String? = null,
    val outputPath: String? = null,
)

sealed interface RelaySapSpec {
    data class CreateSfu(
        val sourceServerDir: String,
        val outputPath: String,
        val packages: List<String> = emptyList(),
        val silent: Boolean = true,
        val executablePath: String? = null,
    ) : RelaySapSpec

    data class MergeUpdates(
        val sourceUpdateDir: String,
        val targetServerDir: String,
        val executablePath: String? = null,
    ) : RelaySapSpec

    data class ListPackages(
        val serverDir: String,
        val executablePath: String? = null,
    ) : RelaySapSpec
}

data class WindowsGpoPolicyEntry(
    val scope: String,
    val keyPath: String,
    val name: String,
    val valueType: String,
    val value: String,
)

data class WindowsGpoPolicySnapshot(
    val hklmPolicies: List<WindowsGpoPolicyEntry> = emptyList(),
    val hkcuPolicies: List<WindowsGpoPolicyEntry> = emptyList(),
    val enforcedKeys: Set<String> = emptySet(),
)

data class BinaryHeaderInspection(
    val filePath: String,
    val fileName: String,
    val format: String,
    val architecture: String? = null,
    val installerFramework: String? = null,
    val productName: String? = null,
    val productVersion: String? = null,
    val fileVersion: String? = null,
    val companyName: String? = null,
    val isSigned: Boolean = false,
    val isCorrupted: Boolean = false,
    val corruptionReason: String? = null,
    val silentDisabled: Boolean = false,
)

enum class InstallerShareKind {
    BINARY_FILE,
    INSTALLER_URL,
    WINGET_PACKAGE,
}

data class InstallerShareTarget(
    val kind: InstallerShareKind,
    val label: String,
    val fileName: String? = null,
    val url: String? = null,
    val wingetId: String? = null,
    val extension: String? = null,
)
