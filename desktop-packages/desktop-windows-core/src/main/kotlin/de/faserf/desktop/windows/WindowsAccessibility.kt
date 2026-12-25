// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.bind
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT

/** Host accessibility settings exposed to the desktop UI. */
data class SystemAccessibility(
    val reducedMotion: Boolean = false,
    val screenReader: Boolean = false,
    val textScale: Float = 1f,
)

/**
 * Pure JDK 25 FFM reader for Windows accessibility settings (`SystemParametersInfoW` + `TextScaleFactor`).
 * Returns neutral defaults off Windows.
 */
object WindowsAccessibility {
    private const val SPI_GETSCREENREADER = 0x0046
    private const val SPI_GETCLIENTAREAANIMATION = 0x1042
    private const val ACCESSIBILITY_KEY = "Software\\Microsoft\\Accessibility"

    private val user32 by lazy { WindowsFfm.loadLibraryOrNull("user32") }
    private val systemParametersInfoW by lazy {
        user32?.bind(
            "SystemParametersInfoW",
            FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT),
        )
    }

    fun read(): SystemAccessibility {
        if (!WindowsFfm.isWindowsOs()) return SystemAccessibility()
        val animationsEnabled = flag(SPI_GETCLIENTAREAANIMATION, default = true)
        val screenReader = flag(SPI_GETSCREENREADER, default = false)
        val scale = (WindowsRegistry.dword(WindowsRegistry.Root.CURRENT_USER, ACCESSIBILITY_KEY, "TextScaleFactor") ?: 100L) / 100f
        return SystemAccessibility(
            reducedMotion = !animationsEnabled,
            screenReader = screenReader,
            textScale = scale.coerceIn(0.75f, 2.5f),
        )
    }

    private fun flag(action: Int, default: Boolean): Boolean {
        val fn = systemParametersInfoW ?: return default
        return runCatching {
            Arena.ofConfined().use { arena ->
                val value = arena.allocate(JAVA_INT)
                val ok = (fn.invokeExact(action, 0, value, 0) as Int) != 0
                if (ok) value.get(JAVA_INT, 0L) != 0 else default
            }
        }.getOrDefault(default)
    }
}
