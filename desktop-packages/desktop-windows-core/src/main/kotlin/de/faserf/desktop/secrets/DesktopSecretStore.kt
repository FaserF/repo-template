// SPDX-License-Identifier: MIT
package de.faserf.desktop.secrets

import de.faserf.desktop.windows.WindowsFfm
import de.faserf.desktop.windows.WindowsFfm.bind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Encrypted key-value credential store abstraction. Never logs raw secret values. */
interface SecretStore {
    suspend fun get(key: String): ByteArray?
    suspend fun put(key: String, value: ByteArray)
    suspend fun delete(key: String)
    suspend fun deleteAll(prefix: String)
    val unprotectedFile: String? get() = null
}

/**
 * Pure JDK 25 FFM Windows DPAPI-backed credential store (`crypt32.dll` `CryptProtectData` / `CryptUnprotectData`).
 */
class WindowsDpapiSecretStore(
    private val directory: Path,
    private val protect: (ByteArray) -> ByteArray = Win32DpapiFfm::protect,
    private val unprotect: (ByteArray) -> ByteArray = Win32DpapiFfm::unprotect,
) : SecretStore {
    private val secretsDir: Path = directory.resolve("secrets")
    private val indexFile: Path = secretsDir.resolve("index.txt")

    override suspend fun get(key: String): ByteArray? = withContext(Dispatchers.IO) {
        val blob = fileFor(key)
        if (!Files.isRegularFile(blob)) return@withContext null
        try {
            unprotect(Files.readAllBytes(blob))
        } catch (_: RuntimeException) {
            null
        } catch (_: IOException) {
            null
        }
    }

    override suspend fun put(key: String, value: ByteArray) = withContext(Dispatchers.IO) {
        Files.createDirectories(secretsDir)
        Files.write(fileFor(key), protect(value))
        writeIndex(readIndex() + key)
    }

    override suspend fun delete(key: String) = withContext(Dispatchers.IO) {
        Files.deleteIfExists(fileFor(key))
        writeIndex(readIndex() - key)
    }

    override suspend fun deleteAll(prefix: String) = withContext(Dispatchers.IO) {
        val keys = readIndex()
        val matching = keys.filter { it.startsWith(prefix) }
        for (key in matching) Files.deleteIfExists(fileFor(key))
        if (matching.isNotEmpty()) writeIndex(keys - matching.toSet())
    }

    private fun fileFor(key: String): Path {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return secretsDir.resolve("${digest.joinToString("") { "%02x".format(it) }}.dpapi")
    }

    private fun readIndex(): Set<String> =
        if (Files.isRegularFile(indexFile)) {
            Files.readAllLines(indexFile, Charsets.UTF_8).filter { it.isNotBlank() }.toSet()
        } else emptySet()

    private fun writeIndex(keys: Set<String>) {
        Files.createDirectories(secretsDir)
        Files.write(indexFile, keys.sorted().joinToString("\n").toByteArray(Charsets.UTF_8))
    }
}

/** In-memory secret store for tests and non-Windows headless sessions. */
class InMemorySecretStore : SecretStore {
    private val map = ConcurrentHashMap<String, ByteArray>()
    override suspend fun get(key: String): ByteArray? = map[key]?.copyOf()
    override suspend fun put(key: String, value: ByteArray) { map[key] = value.copyOf() }
    override suspend fun delete(key: String) { map.remove(key) }
    override suspend fun deleteAll(prefix: String) { map.keys.removeIf { it.startsWith(prefix) } }
}

/** Selects DPAPI on Windows, in-memory fallback elsewhere. */
fun desktopSecretStore(directory: Path): SecretStore =
    if (WindowsFfm.isWindowsOs()) WindowsDpapiSecretStore(directory) else InMemorySecretStore()

internal object Win32DpapiFfm {
    private val crypt32 by lazy { WindowsFfm.loadLibraryOrNull("crypt32") }
    private val kernel32 by lazy { WindowsFfm.loadLibraryOrNull("kernel32") }
    private val cryptProtectData by lazy {
        crypt32?.bind("CryptProtectData", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS))
    }
    private val cryptUnprotectData by lazy {
        crypt32?.bind("CryptUnprotectData", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS))
    }
    private val localFree by lazy {
        kernel32?.bind("LocalFree", FunctionDescriptor.of(ADDRESS, ADDRESS))
    }

    fun protect(plain: ByteArray): ByteArray = invokeBlob(cryptProtectData, plain, "CryptProtectData")
    fun unprotect(cipher: ByteArray): ByteArray = invokeBlob(cryptUnprotectData, cipher, "CryptUnprotectData")

    private fun invokeBlob(fn: java.lang.invoke.MethodHandle?, input: ByteArray, name: String): ByteArray {
        val handle = fn ?: error("$name unavailable on this OS")
        return Arena.ofConfined().use { arena ->
            val inData = if (input.isEmpty()) arena.allocate(1L) else arena.allocateFrom(JAVA_BYTE, *input)
            val inBlob = arena.allocate(16L, 8L).apply {
                set(JAVA_INT, 0L, input.size)
                set(ADDRESS, 8L, inData)
            }
            val outBlob = arena.allocate(16L, 8L)
            val ok = (handle.invokeExact(
                inBlob, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL, 0, outBlob,
            ) as Int) != 0
            check(ok) { "$name failed" }
            val outLen = outBlob.get(JAVA_INT, 0L)
            val outPtr = outBlob.get(ADDRESS, 8L)
            try {
                if (outLen <= 0 || outPtr.address() == 0L) ByteArray(0)
                else outPtr.reinterpret(outLen.toLong()).toArray(JAVA_BYTE)
            } finally {
                if (outPtr.address() != 0L) localFree?.invokeExact(outPtr)
            }
        }
    }
}
