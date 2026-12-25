// SPDX-License-Identifier: MIT
package de.faserf.issuereporter

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/**
 * Pure Java/Android RS256 JWT builder for GitHub App authentication.
 * Supports both PKCS#8 (`BEGIN PRIVATE KEY`) and PKCS#1 (`BEGIN RSA PRIVATE KEY`).
 */
object GitHubAppJwtSigner {
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()
    private val b64Decoder = Base64.getDecoder()

    fun createAppJwt(
        appId: String,
        privateKeyPem: String,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): String {
        val cleanAppId = appId.trim()
        require(cleanAppId.isNotEmpty()) { "GitHub App ID is required" }
        val key = parseRsaPrivateKey(privateKeyPem)
        val header = JSONObject().put("alg", "RS256").put("typ", "JWT").toString()
        val payload = JSONObject()
            .put("iat", nowEpochSeconds - 60L)
            .put("exp", nowEpochSeconds + 540L)
            .put("iss", cleanAppId)
            .toString()
        val signingInput = "${encode(header.toByteArray(Charsets.UTF_8))}.${encode(payload.toByteArray(Charsets.UTF_8))}"
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(key)
        signer.update(signingInput.toByteArray(Charsets.US_ASCII))
        return "$signingInput.${encode(signer.sign())}"
    }

    internal fun parseRsaPrivateKey(pem: String): PrivateKey {
        val trimmed = pem.trim()
        require(trimmed.isNotEmpty()) { "GitHub App private key PEM is required" }
        val isPkcs1 = trimmed.contains("BEGIN RSA PRIVATE KEY")
        val body = trimmed
            .replace(Regex("-----(?:BEGIN|END) [A-Z0-9 ]*PRIVATE KEY-----"), "")
            .replace(Regex("\\s+"), "")
        val rawBytes = b64Decoder.decode(body)
        val pkcs8Bytes = if (isPkcs1) wrapPkcs1InPkcs8(rawBytes) else rawBytes
        return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8Bytes))
    }

    private fun wrapPkcs1InPkcs8(pkcs1: ByteArray): ByteArray {
        val rsaOid = byteArrayOf(
            0x30, 0x0d,
            0x06, 0x09, 0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x01,
            0x05, 0x00,
        )
        val version = byteArrayOf(0x02, 0x01, 0x00)
        val octetString = derWrap(0x04, pkcs1)
        val content = ByteArrayOutputStream().apply {
            write(version)
            write(rsaOid)
            write(octetString)
        }.toByteArray()
        return derWrap(0x30, content)
    }

    private fun derWrap(tag: Int, value: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = value.size
        when {
            len < 0x80 -> out.write(len)
            len <= 0xff -> {
                out.write(0x81)
                out.write(len)
            }
            len <= 0xffff -> {
                out.write(0x82)
                out.write((len shr 8) and 0xff)
                out.write(len and 0xff)
            }
            else -> {
                out.write(0x83)
                out.write((len shr 16) and 0xff)
                out.write((len shr 8) and 0xff)
                out.write(len and 0xff)
            }
        }
        out.write(value)
        return out.toByteArray()
    }

    private fun encode(bytes: ByteArray): String = urlEncoder.encodeToString(bytes)
}
