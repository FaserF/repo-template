// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

/** Single per-user HKCU registry write entry emitted by [WindowsFileAndProtocolRegistrar]. */
data class RegistryEntrySpec(
    val key: String,
    val valueName: String,
    val value: String,
)

/** File association registration descriptor (e.g. `.m3u8` → `SmartHomeLauncher.Media`). */
data class FileAssociationSpec(
    val extension: String,
    val progId: String,
    val description: String,
    val executablePath: String,
    val iconPath: String = executablePath,
)

/** Custom URI protocol scheme registration descriptor (e.g. `smarthome-launcher://`). */
data class ProtocolSchemeSpec(
    val scheme: String,
    val displayName: String,
    val executablePath: String,
    val iconPath: String = executablePath,
)

/**
 * Per-user HKCU registrar for Windows custom URI schemes (`smarthome-launcher://`, `faserf-app://`)
 * and media file associations (`.m3u`, `.m3u8`, `.pls`, `.flac`, `.mp3`, `.mp4`, `.mkv`).
 *
 * Requires no administrator elevation (writes exclusively under `HKCU\Software\Classes`).
 */
object WindowsFileAndProtocolRegistrar {
    val DEFAULT_MEDIA_EXTENSIONS = listOf(".m3u", ".m3u8", ".pls", ".flac", ".mp3", ".mp4", ".mkv")

    /** Builds the HKCU registry plan for a custom URI protocol scheme. */
    fun planProtocolEntries(spec: ProtocolSchemeSpec): List<RegistryEntrySpec> {
        val cleanScheme = spec.scheme.trim().lowercase().removeSuffix("://").removeSuffix(":")
        require(cleanScheme.matches(Regex("[a-z][a-z0-9+.-]{1,31}"))) { "Invalid URI scheme: ${spec.scheme}" }
        val base = "Software\\Classes\\$cleanScheme"
        val exe = spec.executablePath.trim()
        return listOf(
            RegistryEntrySpec(base, "", "URL:${spec.displayName}"),
            RegistryEntrySpec(base, "URL Protocol", ""),
            RegistryEntrySpec("$base\\DefaultIcon", "", "\"${spec.iconPath}\",0"),
            RegistryEntrySpec("$base\\shell\\open\\command", "", "\"$exe\" \"%1\""),
        )
    }

    /** Builds the HKCU registry plan for a file extension + ProgID `"Open With"` entry. */
    fun planFileAssociationEntries(spec: FileAssociationSpec): List<RegistryEntrySpec> {
        val ext = spec.extension.trim().lowercase().let { if (it.startsWith(".")) it else ".$it" }
        require(ext.matches(Regex("\\.[a-z0-9]{1,12}"))) { "Invalid extension: ${spec.extension}" }
        val progKey = "Software\\Classes\\${spec.progId}"
        val extKey = "Software\\Classes\\$ext\\OpenWithProgids"
        val exe = spec.executablePath.trim()
        return listOf(
            RegistryEntrySpec(progKey, "", spec.description),
            RegistryEntrySpec("$progKey\\DefaultIcon", "", "\"${spec.iconPath}\",0"),
            RegistryEntrySpec("$progKey\\shell\\open\\command", "", "\"$exe\" \"%1\""),
            RegistryEntrySpec(extKey, spec.progId, ""),
        )
    }

    /** Registers a custom URI protocol under `HKCU\Software\Classes`. Returns false off Windows. */
    fun registerProtocol(spec: ProtocolSchemeSpec): Boolean {
        val entries = planProtocolEntries(spec)
        if (!WindowsFfm.isWindowsOs()) return false
        return applyEntries(entries)
    }

    /** Registers a file extension association under `HKCU\Software\Classes`. Returns false off Windows. */
    fun registerFileAssociation(spec: FileAssociationSpec): Boolean {
        val entries = planFileAssociationEntries(spec)
        if (!WindowsFfm.isWindowsOs()) return false
        return applyEntries(entries)
    }

    /** Convenience helper registering standard media extensions for [appName]. */
    fun registerDefaultMediaAssociations(
        appName: String,
        progIdPrefix: String,
        executablePath: String,
        extensions: List<String> = DEFAULT_MEDIA_EXTENSIONS,
    ): Int {
        var registered = 0
        for (ext in extensions) {
            val cleanExt = ext.trim().removePrefix(".").uppercase()
            val ok = registerFileAssociation(
                FileAssociationSpec(
                    extension = ext,
                    progId = "$progIdPrefix.$cleanExt",
                    description = "$appName $cleanExt Media File",
                    executablePath = executablePath,
                ),
            )
            if (ok) registered++
        }
        return registered
    }

    /** Checks whether a custom URI scheme is registered under `HKCU\Software\Classes`. */
    fun isProtocolRegistered(scheme: String): Boolean {
        if (!WindowsFfm.isWindowsOs()) return false
        val clean = scheme.trim().lowercase().removeSuffix("://").removeSuffix(":")
        return WindowsRegistry.exists(WindowsRegistry.Root.CURRENT_USER, "Software\\Classes\\$clean", "URL Protocol")
    }

    /** Removes a file association's `OpenWithProgids` value under `HKCU\Software\Classes`. */
    fun unregisterFileAssociation(extension: String, progId: String): Boolean {
        if (!WindowsFfm.isWindowsOs()) return false
        val ext = extension.trim().lowercase().let { if (it.startsWith(".")) it else ".$it" }
        return WindowsRegistry.delete(
            WindowsRegistry.Root.CURRENT_USER,
            "Software\\Classes\\$ext\\OpenWithProgids",
            progId,
        )
    }

    private fun applyEntries(entries: List<RegistryEntrySpec>): Boolean {
        var allOk = true
        for (entry in entries) {
            val ok = WindowsRegistry.setString(WindowsRegistry.Root.CURRENT_USER, entry.key, entry.valueName, entry.value)
            if (!ok) allOk = false
        }
        return allOk
    }
}
