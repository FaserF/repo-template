// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/**
 * Persistent AES-256-GCM secret store for Linux desktop & TV OS.
 * Protects synced plugin secrets using a per-machine `0600` keyfile under [storeDir].
 */
class LinuxSecretStore(
    private val storeDir: Path,
) {
    private val keyFile: Path = storeDir.resolve("vault.key")
    private val dataFile: Path = storeDir.resolve("vault.enc.json")
    private val lock = Any()
    private val random = SecureRandom()

    fun get(key: String): ByteArray? = synchronized(lock) {
        val entries = loadMapLocked()
        val encoded = entries.optString(key, "")
        if (encoded.isEmpty()) return null
        val blob = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return null
        decrypt(blob, loadOrCreateKeyLocked())
    }

    fun put(key: String, value: ByteArray) = synchronized(lock) {
        ensurePrivateDir()
        val entries = loadMapLocked()
        val encrypted = encrypt(value, loadOrCreateKeyLocked())
        entries.put(key, Base64.getEncoder().encodeToString(encrypted))
        saveMapLocked(entries)
    }

    fun delete(key: String) {
        synchronized(lock) {
            val entries = loadMapLocked()
            if (!entries.has(key)) return
            entries.remove(key)
            saveMapLocked(entries)
        }
    }

    private fun ensurePrivateDir() {
        Files.createDirectories(storeDir)
        runCatching {
            Files.setPosixFilePermissions(storeDir, PosixFilePermissions.fromString("rwx------"))
        }
    }

    private fun loadOrCreateKeyLocked(): SecretKeySpec {
        ensurePrivateDir()
        if (Files.isRegularFile(keyFile)) {
            val raw = Files.readAllBytes(keyFile)
            if (raw.size == KEY_BYTES) return SecretKeySpec(raw, "AES")
            val derived = MessageDigest.getInstance("SHA-256").digest(raw)
            return SecretKeySpec(derived, "AES")
        }
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        Files.write(keyFile, key)
        runCatching {
            Files.setPosixFilePermissions(keyFile, PosixFilePermissions.fromString("rw-------"))
        }
        return SecretKeySpec(key, "AES")
    }

    private fun loadMapLocked(): JSONObject {
        if (!Files.isRegularFile(dataFile)) return JSONObject()
        return runCatching {
            JSONObject(Files.readString(dataFile, StandardCharsets.UTF_8))
        }.getOrDefault(JSONObject())
    }

    private fun saveMapLocked(map: JSONObject) {
        ensurePrivateDir()
        val tmp = storeDir.resolve("vault.enc.json.tmp")
        Files.writeString(tmp, map.toString(2), StandardCharsets.UTF_8)
        runCatching {
            Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"))
        }
        Files.move(
            tmp,
            dataFile,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        )
    }

    private fun encrypt(plain: ByteArray, key: SecretKeySpec): ByteArray {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(plain)
        return iv + ct
    }

    private fun decrypt(blob: ByteArray, key: SecretKeySpec): ByteArray? {
        if (blob.size <= IV_BYTES) return null
        return runCatching {
            val iv = blob.copyOfRange(0, IV_BYTES)
            val ct = blob.copyOfRange(IV_BYTES, blob.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(ct)
        }.getOrNull()
    }

    private companion object {
        const val KEY_BYTES = 32
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
