// SPDX-License-Identifier: MIT
package de.faserf.desktop.updates

import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Ed25519 signature & SHA-256/`SHA256SUMS.txt` verification for desktop updates. */
object UpdateSignature {
    private val X509_HEADER = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00)

    fun verify(file: Path, signature: String, publicKey: String): Boolean {
        val bytes = Base64.getDecoder().decode(signature.trim())
        require(bytes.size == 64) { "An Ed25519 signature must be 64 bytes, not ${bytes.size}" }
        val verifier = Signature.getInstance("Ed25519")
        verifier.initVerify(parsePublicKey(publicKey))
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                verifier.update(buffer, 0, read)
            }
        }
        return verifier.verify(bytes)
    }

    fun sha256Hex(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifySha256(file: Path, expectedHex: String): Boolean =
        sha256Hex(file).equals(expectedHex.trim().removePrefix("sha256:"), ignoreCase = true)

    fun parseSha256Sums(content: String): Map<String, String> = buildMap {
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val match = Regex("""^([0-9a-fA-F]{64})\s+\*?(.+)$""").matchEntire(line) ?: continue
            put(match.groupValues[2].trim(), match.groupValues[1].lowercase())
        }
    }

    private fun parsePublicKey(base64: String): PublicKey {
        val raw = Base64.getDecoder().decode(base64.trim())
        require(raw.size == 32) { "An Ed25519 public key must be 32 bytes, not ${raw.size}" }
        return KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(X509_HEADER + raw))
    }
}
