// SPDX-License-Identifier: MIT
package de.faserf.cast.transport

import kotlin.math.min
import kotlin.random.Random

/** Connection and pairing state published by [CastSenderClient]. */
sealed interface CastSessionState {
    data object Disconnected : CastSessionState
    data class Connecting(val url: String, val attempt: Int = 1) : CastSessionState
    data class Handshaking(val receiverId: String? = null) : CastSessionState
    data class PairingRequired(
        val receiverId: String,
        val receiverName: String,
        val verificationCode: String,
    ) : CastSessionState
    data class Connected(
        val receiverId: String,
        val receiverName: String,
        val protocolVersion: Int,
        val capabilities: Set<String>,
    ) : CastSessionState
    data class Refused(val reason: String) : CastSessionState
    data class Error(val message: String) : CastSessionState
}

/** Exponential backoff configuration for automatic Cast sender reconnection. */
data class CastReconnectPolicy(
    val enabled: Boolean = true,
    val initialDelayMs: Long = 1_000L,
    val maxDelayMs: Long = 30_000L,
    val multiplier: Double = 2.0,
    val jitterRatio: Double = 0.2,
    val maxAttempts: Int = Int.MAX_VALUE,
) {
    fun delayForAttempt(attempt: Int, random: Random = Random.Default): Long {
        var base = initialDelayMs.toDouble()
        repeat((attempt - 1).coerceAtLeast(0)) {
            base = min(base * multiplier, maxDelayMs.toDouble())
        }
        val capped = min(base, maxDelayMs.toDouble())
        val jitter = if (jitterRatio > 0.0) (random.nextDouble(-jitterRatio, jitterRatio) * capped) else 0.0
        return (capped + jitter).toLong().coerceAtLeast(100L)
    }
}
