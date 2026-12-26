// SPDX-License-Identifier: MIT
package de.faserf.switchcraft

import java.net.URI

/**
 * Classifies shared files, URLs, and WinGet commands so Android Share Target,
 * Desktop Handoff, and Universal Search route installers directly into SwitchCraft.
 */
object InstallerLinkClassifier {
    val INSTALLER_EXTENSIONS: Set<String> = setOf(
        "exe", "msi", "msix", "appx", "msixbundle", "appxbundle",
        "intunewin", "intunemac", "pkg", "dmg", "wsb", "ps1",
    )

    private val INSTALLER_MIME_TYPES: Set<String> = setOf(
        "application/x-msdownload",
        "application/x-msi",
        "application/x-msdos-program",
        "application/vnd.microsoft.portable-executable",
        "application/x-apple-diskimage",
    )

    private val WINGET_URI_RE = Regex("""^winget://([A-Za-z0-9._-]+)$""", RegexOption.IGNORE_CASE)
    private val WINGET_CMD_RE = Regex("""\bwinget\s+install\s+(?:--id\s+|-e\s+)?([A-Za-z0-9][A-Za-z0-9._-]+\.[A-Za-z0-9._-]+)""", RegexOption.IGNORE_CASE)
    private val URL_RE = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

    fun isInstallerFile(fileName: String, mimeType: String? = null): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in INSTALLER_EXTENSIONS) return true
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return mime in INSTALLER_MIME_TYPES
    }

    fun classifyFile(fileName: String, mimeType: String? = null, downloadUrl: String? = null): InstallerShareTarget? {
        if (!isInstallerFile(fileName, mimeType)) return null
        val ext = fileName.substringAfterLast('.', "").lowercase().ifBlank { null }
        return InstallerShareTarget(
            kind = InstallerShareKind.BINARY_FILE,
            label = fileName.ifBlank { "Installer" },
            fileName = fileName,
            url = downloadUrl,
            extension = ext,
        )
    }

    fun classifyText(rawText: String): InstallerShareTarget? {
        val text = rawText.trim()
        if (text.isEmpty()) return null
        WINGET_URI_RE.find(text)?.groupValues?.getOrNull(1)?.let { id ->
            return InstallerShareTarget(
                kind = InstallerShareKind.WINGET_PACKAGE,
                label = id,
                wingetId = id,
            )
        }
        WINGET_CMD_RE.find(text)?.groupValues?.getOrNull(1)?.let { id ->
            return InstallerShareTarget(
                kind = InstallerShareKind.WINGET_PACKAGE,
                label = id,
                wingetId = id,
            )
        }
        val url = URL_RE.find(text)?.value?.trimEnd('.', ',', ')', ']') ?: return null
        val path = runCatching { URI(url).path }.getOrNull().orEmpty()
        val fileName = path.substringAfterLast('/').trim()
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in INSTALLER_EXTENSIONS) {
            return InstallerShareTarget(
                kind = InstallerShareKind.INSTALLER_URL,
                label = fileName.ifBlank { url },
                fileName = fileName.ifBlank { null },
                url = url,
                extension = ext,
            )
        }
        if (url.contains("github.com/", ignoreCase = true) && url.contains("/releases/download/", ignoreCase = true)) {
            return InstallerShareTarget(
                kind = InstallerShareKind.INSTALLER_URL,
                label = fileName.ifBlank { "GitHub Release Asset" },
                fileName = fileName.ifBlank { null },
                url = url,
                extension = ext.ifBlank { null },
            )
        }
        return null
    }
}
