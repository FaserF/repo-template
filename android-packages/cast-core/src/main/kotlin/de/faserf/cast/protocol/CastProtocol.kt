package de.faserf.cast.protocol

/** Centralized Cast protocol v1 constants shared across Android and JVM Desktop runtimes. */
object CastProtocol {
    const val PROTOCOL_VERSION: Int = 1
    const val DEFAULT_PORT: Int = 48640
    const val DEFAULT_WS_PATH: String = "/cast"
    const val DNS_SD_SERVICE_TYPE: String = "_faserf-cast._tcp."
    const val HEARTBEAT_INTERVAL_MS: Long = 10_000L
    const val HEARTBEAT_TIMEOUT_MS: Long = 30_000L
    const val MAX_FRAME_BYTES: Int = 1 * 1024 * 1024
    const val NONCE_BYTES: Int = 32
    const val AUTH_ROLE_RECEIVER: String = "faserf-cast-auth-r"
    const val AUTH_ROLE_SENDER: String = "faserf-cast-auth-s"
}

/** Wire direction byte authenticated in AES-256-GCM AAD headers. */
enum class CastDirection(val wire: Byte) {
    SENDER_TO_RECEIVER(1),
    RECEIVER_TO_SENDER(2),
}
