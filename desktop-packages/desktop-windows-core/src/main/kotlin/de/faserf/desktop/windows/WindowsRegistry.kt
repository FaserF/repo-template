// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.allocateWideString
import de.faserf.desktop.windows.WindowsFfm.bind
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * Pure JDK 25 FFM Windows Registry helper (`advapi32.dll`).
 * Safe no-op off Windows (reads return `null`/`false`, writes return `false`).
 */
object WindowsRegistry {
    enum class Root(internal val handle: Long) {
        CLASSES_ROOT(0x80000000L.toInt().toLong()),
        CURRENT_USER(0x80000001L.toInt().toLong()),
        LOCAL_MACHINE(0x80000002L.toInt().toLong()),
    }

    private const val ERROR_SUCCESS = 0
    private const val ERROR_FILE_NOT_FOUND = 2
    private const val ERROR_UNSUPPORTED_TYPE = 1630
    private const val REG_SZ = 1
    private const val REG_BINARY = 3
    private const val REG_DWORD = 4
    private const val RRF_RT_REG_SZ = 0x2
    private const val RRF_RT_REG_BINARY = 0x8
    private const val RRF_RT_REG_DWORD = 0x10
    private const val RRF_RT_ANY = 0xFFFF

    private val advapi32 by lazy { WindowsFfm.loadLibraryOrNull("advapi32") }
    private val regGetValueW by lazy {
        advapi32?.bind(
            "RegGetValueW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS),
        )
    }
    private val regSetKeyValueW by lazy {
        advapi32?.bind(
            "RegSetKeyValueW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT),
        )
    }
    private val regDeleteKeyValueW by lazy {
        advapi32?.bind(
            "RegDeleteKeyValueW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS),
        )
    }

    fun string(root: Root, key: String, value: String): String? {
        val fn = regGetValueW ?: return null
        return Arena.ofConfined().use { arena ->
            val hkey = MemorySegment.ofAddress(root.handle)
            val subKey = allocateWideString(arena, key)
            val valName = allocateWideString(arena, value)
            val size = arena.allocate(JAVA_INT)
            val rc1 = fn.invokeExact(hkey, subKey, valName, RRF_RT_REG_SZ, MemorySegment.NULL, MemorySegment.NULL, size) as Int
            if (!found(rc1)) return@use null
            val byteLen = size.get(JAVA_INT, 0L).coerceAtLeast(2)
            val buf = arena.allocate(byteLen.toLong(), 2L)
            val rc2 = fn.invokeExact(hkey, subKey, valName, RRF_RT_REG_SZ, MemorySegment.NULL, buf, size) as Int
            if (!found(rc2)) return@use null
            val actual = size.get(JAVA_INT, 0L).coerceIn(0, byteLen)
            val bytes = buf.asSlice(0L, actual.toLong()).toArray(JAVA_BYTE)
            String(bytes, Charsets.UTF_16LE).trimEnd('\u0000').takeIf { it.isNotEmpty() }
        }
    }

    fun dword(root: Root, key: String, value: String): Long? {
        val fn = regGetValueW ?: return null
        return Arena.ofConfined().use { arena ->
            val hkey = MemorySegment.ofAddress(root.handle)
            val buf = arena.allocate(JAVA_INT)
            val size = arena.allocate(JAVA_INT).apply { set(JAVA_INT, 0L, 4) }
            val rc = fn.invokeExact(
                hkey, allocateWideString(arena, key), allocateWideString(arena, value),
                RRF_RT_REG_DWORD, MemorySegment.NULL, buf, size,
            ) as Int
            if (!found(rc)) null else buf.get(JAVA_INT, 0L).toUInt().toLong()
        }
    }

    fun binary(root: Root, key: String, value: String): ByteArray? {
        val fn = regGetValueW ?: return null
        return Arena.ofConfined().use { arena ->
            val hkey = MemorySegment.ofAddress(root.handle)
            val subKey = allocateWideString(arena, key)
            val valName = allocateWideString(arena, value)
            val size = arena.allocate(JAVA_INT)
            val rc1 = fn.invokeExact(hkey, subKey, valName, RRF_RT_REG_BINARY, MemorySegment.NULL, MemorySegment.NULL, size) as Int
            if (!found(rc1)) return@use null
            val byteLen = size.get(JAVA_INT, 0L).coerceAtLeast(1)
            val buf = arena.allocate(byteLen.toLong(), 1L)
            val rc2 = fn.invokeExact(hkey, subKey, valName, RRF_RT_REG_BINARY, MemorySegment.NULL, buf, size) as Int
            if (!found(rc2)) return@use null
            val actual = size.get(JAVA_INT, 0L).coerceIn(0, byteLen)
            buf.asSlice(0L, actual.toLong()).toArray(JAVA_BYTE)
        }
    }

    fun exists(root: Root, key: String, value: String): Boolean {
        val fn = regGetValueW ?: return false
        return Arena.ofConfined().use { arena ->
            val rc = fn.invokeExact(
                MemorySegment.ofAddress(root.handle),
                allocateWideString(arena, key),
                allocateWideString(arena, value),
                RRF_RT_ANY,
                MemorySegment.NULL,
                MemorySegment.NULL,
                MemorySegment.NULL,
            ) as Int
            found(rc)
        }
    }

    fun setDword(root: Root, key: String, value: String, data: Long): Boolean {
        val fn = regSetKeyValueW ?: return false
        return Arena.ofConfined().use { arena ->
            val buf = arena.allocate(JAVA_INT).apply { set(JAVA_INT, 0L, data.toInt()) }
            val rc = fn.invokeExact(
                MemorySegment.ofAddress(root.handle),
                allocateWideString(arena, key),
                allocateWideString(arena, value),
                REG_DWORD,
                buf,
                4,
            ) as Int
            rc == ERROR_SUCCESS
        }
    }

    fun setString(root: Root, key: String, value: String, data: String): Boolean {
        val fn = regSetKeyValueW ?: return false
        return Arena.ofConfined().use { arena ->
            val str = allocateWideString(arena, data)
            val rc = fn.invokeExact(
                MemorySegment.ofAddress(root.handle),
                allocateWideString(arena, key),
                allocateWideString(arena, value),
                REG_SZ,
                str,
                str.byteSize().toInt(),
            ) as Int
            rc == ERROR_SUCCESS
        }
    }

    fun setBinary(root: Root, key: String, value: String, data: ByteArray): Boolean {
        val fn = regSetKeyValueW ?: return false
        return Arena.ofConfined().use { arena ->
            val seg = if (data.isEmpty()) MemorySegment.NULL else arena.allocateFrom(JAVA_BYTE, *data)
            val rc = fn.invokeExact(
                MemorySegment.ofAddress(root.handle),
                allocateWideString(arena, key),
                allocateWideString(arena, value),
                REG_BINARY,
                seg,
                data.size,
            ) as Int
            rc == ERROR_SUCCESS
        }
    }

    fun delete(root: Root, key: String, value: String): Boolean {
        val fn = regDeleteKeyValueW ?: return false
        return Arena.ofConfined().use { arena ->
            val rc = fn.invokeExact(
                MemorySegment.ofAddress(root.handle),
                allocateWideString(arena, key),
                allocateWideString(arena, value),
            ) as Int
            rc == ERROR_SUCCESS || rc == ERROR_FILE_NOT_FOUND
        }
    }

    private fun found(result: Int): Boolean = when (result) {
        ERROR_SUCCESS -> true
        ERROR_FILE_NOT_FOUND, ERROR_UNSUPPORTED_TYPE -> false
        else -> false
    }
}
