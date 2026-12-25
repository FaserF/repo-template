// SPDX-License-Identifier: MIT
import java.io.File
import org.gradle.api.Project

internal fun Project.resolveRepoVersion(): String =
    File(rootDir, "../VERSION")
        .takeIf { it.exists() }
        ?.readText(Charsets.UTF_8)
        ?.trim()
        .orEmpty()
        .ifEmpty { "11.0.0" }
