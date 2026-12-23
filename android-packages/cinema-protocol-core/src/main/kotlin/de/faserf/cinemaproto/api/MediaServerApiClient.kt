// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.vault.MediaServerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient

/**
 * Cohesive Jellyfin & Emby (`MediaBrowser`) API facade composing domain-specific APIs.
 */
class MediaServerApiClient(
    val config: MediaServerConfig,
    httpClient: OkHttpClient = OkHttpClient(),
    clientName: String = "FaserF Cinema",
    deviceName: String = "Client",
    clientVersion: String = "8.6.0",
) {
    val serverId: String get() = config.id
    val transport = MediaServerHttpTransport(
        config = config,
        httpClient = httpClient,
        clientName = clientName,
        deviceName = deviceName,
        clientVersion = clientVersion,
    )

    val browse = BrowseApi(transport)
    val playback = PlaybackApi(transport)
    val liveTv = LiveTvApi(transport)
    val music = MusicApi(transport)
    val search = SearchApi(transport)
    val events = LibraryEventsSocket(transport)

    fun close() {
        events.disconnect()
    }

    companion object {
        /**
         * Aggregates Continue Watching across multiple servers and deduplicates by external ID.
         */
        suspend fun getContinueWatchingMerged(
            clients: List<MediaServerApiClient>,
            limitPerServer: Int = 20,
            preferredServerId: String? = null,
        ): List<DeduplicatedItem<MediaItem>> = coroutineScope {
            val all = clients.map { client ->
                async {
                    try {
                        client.browse.getContinueWatching(limitPerServer)
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
            MediaItemParser.dedupeByExternalId(all, preferredServerId)
        }

        /**
         * Aggregates Next Up across multiple servers and deduplicates by external ID.
         */
        suspend fun getNextUpMerged(
            clients: List<MediaServerApiClient>,
            limitPerServer: Int = 20,
            preferredServerId: String? = null,
        ): List<DeduplicatedItem<MediaItem>> = coroutineScope {
            val all = clients.map { client ->
                async {
                    try {
                        client.browse.getNextUp(limitPerServer)
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
            MediaItemParser.dedupeByExternalId(all, preferredServerId)
        }
    }
}
