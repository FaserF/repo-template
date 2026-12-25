// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.network.FaserfHttpPool

import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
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
    httpClient: OkHttpClient = FaserfHttpPool.baseClient,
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
    val liveTvDvr = LiveTvDvrApi(transport)
    val metadataEdit = MetadataEditApi(transport)
    val personAndFilters = PersonAndFiltersApi(transport)
    val faserfPlugins = FaserfPluginsApi(transport)
    val music = MusicApi(transport)
    val search = SearchApi(transport)
    val events = LibraryEventsSocket(transport)

    /**
     * Resolves the authenticated user ID via `/Users/Me`, falling back to `/Users`
     * (first active administrator, then first active user).
     */
    suspend fun resolveTokenUserId(): String? {
        try {
            val me = transport.getJsonObject("/Users/Me")
            me.optNonBlankString("Id")?.let { return it }
        } catch (_: CinemaHttpException) {
            // Fall through to /Users lookup for API keys or Emby tokens without /Users/Me.
        }
        val users = transport.getJsonArray("/Users").toObjectList()
            .filter { !it.optNonBlankString("Id").isNullOrBlank() }
        val activeAdmin = users.firstOrNull { u ->
            val p = u.optJSONObject("Policy")
            p?.optBoolOrNull("IsDisabled") != true && p?.optBoolOrNull("IsAdministrator") == true
        }
        val activeUser = users.firstOrNull { u ->
            u.optJSONObject("Policy")?.optBoolOrNull("IsDisabled") != true
        }
        return (activeAdmin ?: activeUser ?: users.firstOrNull())?.optNonBlankString("Id")
    }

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
