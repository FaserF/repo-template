// SPDX-License-Identifier: MIT
package de.faserf.profiles

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Storage-agnostic lockout tracker for PIN brute-force protection.
 */
interface PinLockoutStore {
    fun getFailures(): Int
    fun setFailures(count: Int)
    fun getLockedUntilMs(): Long
    fun setLockedUntilMs(timestampMs: Long)
}

/**
 * Pure-JVM in-memory [PinLockoutStore] suitable for tests and ephemeral hosts.
 */
class InMemoryPinLockoutStore : PinLockoutStore {
    @Volatile private var failures: Int = 0

    @Volatile private var lockedUntilMs: Long = 0L

    override fun getFailures(): Int = failures

    override fun setFailures(count: Int) {
        failures = count
    }

    override fun getLockedUntilMs(): Long = lockedUntilMs

    override fun setLockedUntilMs(timestampMs: Long) {
        lockedUntilMs = timestampMs
    }
}

/**
 * Pure-JVM PBKDF2-HMAC-SHA256 PIN hashing, constant-time verification,
 * and 5-failure 60-second lockout policy shared across Cevlon surfaces.
 */
object ProfileSecurityCore {
    const val MAX_FAILED_ATTEMPTS: Int = 5
    const val LOCKOUT_DURATION_MS: Long = 60_000L
    const val PBKDF2_ITERATIONS: Int = 100_000
    const val KEY_LENGTH_BITS: Int = 256
    private val PIN_REGEX = Regex("[0-9]{4}")

    fun isValidPin(pin: String): Boolean = PIN_REGEX.matches(pin)

    fun protect(profile: Profile, pin: String, random: SecureRandom = SecureRandom()): Profile {
        require(isValidPin(pin)) { "Use a PIN with exactly four digits" }
        val salt = ByteArray(16).also(random::nextBytes).toHex()
        return profile.copy(pinSalt = salt, pinHash = derive(pin, salt).toHex())
    }

    fun matchesPin(profile: Profile, pin: String): Boolean {
        if (!isValidPin(pin) || profile.pinSalt == null || profile.pinHash == null) return false
        return MessageDigest.isEqual(derive(pin, profile.pinSalt), fromHex(profile.pinHash))
    }

    fun verify(
        profile: Profile,
        pin: String,
        lockoutStore: PinLockoutStore,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (profile.child || profile.pinHash == null) return true
        check(lockoutStore.getLockedUntilMs() <= nowMs) { "Please wait before trying the PIN again" }
        val accepted = matchesPin(profile, pin)
        val failures = if (accepted) 0 else lockoutStore.getFailures() + 1
        if (failures >= MAX_FAILED_ATTEMPTS) {
            lockoutStore.setFailures(0)
            lockoutStore.setLockedUntilMs(nowMs + LOCKOUT_DURATION_MS)
        } else {
            lockoutStore.setFailures(failures)
            lockoutStore.setLockedUntilMs(0L)
        }
        return accepted
    }

    fun derive(pin: String, saltHex: String): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), fromHex(saltHex), PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun fromHex(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
