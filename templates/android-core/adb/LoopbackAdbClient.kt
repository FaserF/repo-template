package de.faserf.androidcore.adb

/**
 * Contract for an on-device local ADB loopback executor (e.g. `dev.mobile:dadb` on 127.0.0.1:5555)
 * that replaces external Home Assistant ADB server connections.
 */
interface LoopbackAdbExecutor {
    fun isConnected(): Boolean
    suspend fun connect(host: String = "127.0.0.1", port: Int = 5555): Boolean
    suspend fun shell(command: String): Result<String>
    suspend fun installApk(localPath: String, replace: Boolean = true, allowDowngrade: Boolean = false): Result<String>
    fun disconnect()
}
