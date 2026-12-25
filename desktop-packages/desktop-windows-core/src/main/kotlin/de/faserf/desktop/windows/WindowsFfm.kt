// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle

/** Shared JDK 25 FFM (`java.lang.foreign`) helpers for `desktop-windows-core`. */
internal object WindowsFfm {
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

    fun allocateWideString(arena: Arena, text: String): MemorySegment {
        val chars = text.toCharArray()
        val seg = arena.allocate(ValueLayout.JAVA_CHAR, (chars.size + 1).toLong())
        for (i in chars.indices) {
            seg.setAtIndex(ValueLayout.JAVA_CHAR, i.toLong(), chars[i])
        }
        seg.setAtIndex(ValueLayout.JAVA_CHAR, chars.size.toLong(), '\u0000')
        return seg
    }

    fun readWideString(segment: MemorySegment, byteOffset: Long, maxChars: Int): String {
        val sb = StringBuilder()
        for (i in 0 until maxChars) {
            val ch = segment.get(ValueLayout.JAVA_CHAR, byteOffset + i * 2L)
            if (ch == '\u0000') break
            sb.append(ch)
        }
        return sb.toString()
    }
}
