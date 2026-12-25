// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.http

import okhttp3.OkHttpClient

/**
 * Compatibility facade delegating to [de.faserf.network.FaserfHttpPool] so existing callers
 * (including Smart Home Launcher) keep compiling without source changes while sharing a single
 * process-wide OkHttp connection pool and dispatcher.
 */
object FaserfHttpPool {
    val baseClient: OkHttpClient
        get() = de.faserf.network.FaserfHttpPool.baseClient

    fun client(
        connectTimeoutMs: Long = 5_000L,
        readTimeoutMs: Long = 8_000L,
        writeTimeoutMs: Long = 8_000L,
        callTimeoutMs: Long = 0L,
        pingIntervalMs: Long = 0L,
        followRedirects: Boolean = true,
        followSslRedirects: Boolean = true,
        retryOnConnectionFailure: Boolean = true,
    ): OkHttpClient = de.faserf.network.FaserfHttpPool.client(
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        writeTimeoutMs = writeTimeoutMs,
        callTimeoutMs = callTimeoutMs,
        pingIntervalMs = pingIntervalMs,
        followRedirects = followRedirects,
        followSslRedirects = followSslRedirects,
        retryOnConnectionFailure = retryOnConnectionFailure,
    )

    fun websocketClient(pingIntervalMs: Long = 20_000L): OkHttpClient =
        de.faserf.network.FaserfHttpPool.websocketClient(pingIntervalMs = pingIntervalMs)

    fun evictAll() {
        de.faserf.network.FaserfHttpPool.evictAll()
    }
}
