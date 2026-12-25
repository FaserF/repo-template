// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle

/** Shared JDK 25 Foreign Function & Memory (FFM) utilities for Win32 interop. */
internal object Win32Ffm {
    fun isWindowsOs(osName: String = System.getProperty("os.name").orEmpty()): Boolean =
        osName.startsWith("Windows", ignoreCase = true)

    fun loadLibraryOrNull(name: String): SymbolLookup? =
        if (!isWindowsOs()) null else runCatching {
            SymbolLookup.libraryLookup(name, Arena.global())
        }.getOrNull()

    fun SymbolLookup.bind(
        symbol: String,
        descriptor: FunctionDescriptor,
        vararg options: Linker.Option,
    ): MethodHandle = Linker.nativeLinker().downcallHandle(findOrThrow(symbol), descriptor, *options)

    /** Allocates a null-terminated UTF-16LE wide string (Win32 LPCWSTR) inside [arena]. */
    fun allocateWideString(arena: Arena, text: String): MemorySegment {
        val chars = text.toCharArray()
        val seg = arena.allocate(ValueLayout.JAVA_CHAR, (chars.size + 1).toLong())
        for (i in chars.indices) {
            seg.setAtIndex(ValueLayout.JAVA_CHAR, i.toLong(), chars[i])
        }
        seg.setAtIndex(ValueLayout.JAVA_CHAR, chars.size.toLong(), '\u0000')
        return seg
    }

    /** Writes a null-terminated UTF-16LE string into a fixed-size WCHAR buffer at [byteOffset]. */
    fun writeWideBuffer(
        segment: MemorySegment,
        byteOffset: Long,
        maxChars: Int,
        text: String,
    ) {
        val limit = minOf(text.length, maxChars - 1)
        for (i in 0 until limit) {
            segment.set(ValueLayout.JAVA_CHAR, byteOffset + i * 2L, text[i])
        }
        segment.set(ValueLayout.JAVA_CHAR, byteOffset + limit * 2L, '\u0000')
    }
}
