// SPDX-License-Identifier: MIT
package de.faserf.network

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Process-wide shared OkHttp pool eliminating duplicate thread pools and TLS handshakes
 * across all FaserF Android, TV, and pure-JVM libraries.
 *
 * OkHttp automatically negotiates `Accept-Encoding: gzip` and transparently decompresses
 * responses unless callers explicitly set the header.
 */
object FaserfHttpPool {
    private val sharedConnectionPool = ConnectionPool(
        maxIdleConnections = 12,
        keepAliveDuration = 2,
        timeUnit = TimeUnit.MINUTES,
    )

    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 32
        maxRequestsPerHost = 6
    }

    val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(sharedConnectionPool)
        .dispatcher(sharedDispatcher)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Derives a lightweight [OkHttpClient] sharing [sharedConnectionPool] and [sharedDispatcher].
     */
    fun client(
        connectTimeoutMs: Long = 5_000L,
        readTimeoutMs: Long = 8_000L,
        writeTimeoutMs: Long = 8_000L,
        callTimeoutMs: Long = 0L,
        pingIntervalMs: Long = 0L,
        followRedirects: Boolean = true,
        followSslRedirects: Boolean = true,
        retryOnConnectionFailure: Boolean = true,
    ): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(writeTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        .pingInterval(pingIntervalMs, TimeUnit.MILLISECONDS)
        .followRedirects(followRedirects)
        .followSslRedirects(followSslRedirects)
        .retryOnConnectionFailure(retryOnConnectionFailure)
        .build()

    /** WebSocket-configured client sharing the process pool with keep-alive pings. */
    fun websocketClient(pingIntervalMs: Long = 20_000L): OkHttpClient = client(
        connectTimeoutMs = 5_000L,
        readTimeoutMs = 0L,
        writeTimeoutMs = 8_000L,
        callTimeoutMs = 0L,
        pingIntervalMs = pingIntervalMs,
    )

    /** Releases idle pooled connections in response to OS memory-pressure callbacks. */
    fun evictAll() {
        sharedConnectionPool.evictAll()
    }
}
