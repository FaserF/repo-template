// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.switchcraft.WindowsGpoPolicyEntry
import de.faserf.switchcraft.WindowsGpoPolicySnapshot

/**
 * Inspects SwitchCraft enterprise GPO / ADMX policies under
 * `HKLM\Software\Policies\FaserF\SwitchCraft` and `HKCU\Software\Policies\FaserF\SwitchCraft`.
 */
class WindowsGpoPolicyInspector(
    private val commandRunner: WindowsCommandRunner = ProcessBuilderCommandRunner(),
    private val isWindows: Boolean = WindowsFfm.isWindowsOs(),
) {
    fun inspect(policySubKey: String = DEFAULT_POLICY_KEY): WindowsGpoPolicySnapshot {
        if (!isWindows) return WindowsGpoPolicySnapshot()
        val hklm = queryHive("HKLM", "HKLM\\$policySubKey")
        val hkcu = queryHive("HKCU", "HKCU\\$policySubKey")
        val enforced = (hklm.map { it.name } + hkcu.map { it.name }).toSet()
        return WindowsGpoPolicySnapshot(
            hklmPolicies = hklm,
            hkcuPolicies = hkcu,
            enforcedKeys = enforced,
        )
    }

    private fun queryHive(scope: String, fullKey: String): List<WindowsGpoPolicyEntry> {
        val res = commandRunner.run(listOf("reg.exe", "query", fullKey))
        if (!res.isSuccess) return emptyList()
        return parseRegQueryOutput(scope, fullKey, res.stdout)
    }

    companion object {
        const val DEFAULT_POLICY_KEY = "Software\\Policies\\FaserF\\SwitchCraft"
        private val VALUE_LINE_RE = Regex("""^\s+(\S+)\s+(REG_[A-Z_]+)\s*(.*)$""")

        /** Pure-JVM parser for `reg.exe query` stdout (unit-testable on Linux CI). */
        fun parseRegQueryOutput(scope: String, keyPath: String, output: String): List<WindowsGpoPolicyEntry> {
            val entries = mutableListOf<WindowsGpoPolicyEntry>()
            for (line in output.lineSequence()) {
                val match = VALUE_LINE_RE.matchEntire(line) ?: continue
                val name = match.groupValues[1].trim()
                val type = match.groupValues[2].trim()
                val value = match.groupValues[3].trim()
                if (name.isNotBlank() && name != "(Default)") {
                    entries.add(WindowsGpoPolicyEntry(scope, keyPath, name, type, value))
                }
            }
            return entries
        }
    }
}
