// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.toObjectList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Combined search results spanning media items and people (actors/directors).
 */
data class SearchResult(
    val query: String,
    val items: List<MediaItem>,
    val people: List<MediaPerson>,
)

/**
 * Cross-server aggregated search results with deduplicated multi-copy media items.
 */
data class CrossServerSearchResult(
    val query: String,
    val items: List<DeduplicatedItem<MediaItem>>,
    val people: List<MediaPerson>,
    val failedServerIds: List<String> = emptyList(),
)

/**
 * Single-server and cross-server search for movies, series, episodes, music, and people.
 */
class SearchApi(
    private val transport: MediaServerHttpTransport,
) {
    private val serverId get() = transport.config.id
    private val serverKind get() = transport.config.kind

    suspend fun search(
        query: String,
        limit: Int = 30,
        includeItemTypes: List<String> = listOf("Movie", "Series", "Episode", "MusicArtist", "MusicAlbum", "Audio"),
    ): SearchResult = coroutineScope {
        val term = query.trim()
        if (term.isEmpty()) return@coroutineScope SearchResult(query, emptyList(), emptyList())

        val itemsDeferred = async {
            val json = transport.getJsonObject(
                "/Users/${transport.userId}/Items",
                mapOf(
                    "SearchTerm" to term,
                    "Recursive" to "true",
                    "Limit" to limit.toString(),
                    "IncludeItemTypes" to includeItemTypes.joinToString(","),
                    "Fields" to BrowseQueryOptions.DEFAULT_FIELDS.joinToString(","),
                ),
            )
            json.optJSONArray("Items").toObjectList().mapNotNull {
                MediaItemParser.parseItem(it, serverId, serverKind, transport.currentBaseUrl)
            }
        }
        val peopleDeferred = async {
            val json = transport.getJsonObject(
                "/Persons",
                mapOf(
                    "SearchTerm" to term,
                    "Limit" to limit.coerceAtMost(20).toString(),
                    "UserId" to transport.userId,
                ),
            )
            json.optJSONArray("Items").toObjectList().mapNotNull {
                MediaItemParser.parsePerson(it, serverId, transport.currentBaseUrl)
            }
        }
        SearchResult(query = term, items = itemsDeferred.await(), people = peopleDeferred.await())
    }

    companion object {
        /**
         * Fans out a search across multiple connected servers and deduplicates media items by external ID.
         */
        suspend fun searchAcrossServers(
            clients: List<MediaServerApiClient>,
            query: String,
            limitPerServer: Int = 25,
            preferredServerId: String? = null,
        ): CrossServerSearchResult = coroutineScope {
            val outcomes = clients.map { client ->
                async {
                    try {
                        Result.success(client.serverId to client.search.search(query, limitPerServer))
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Result.failure(ServerSearchFailure(client.serverId, ex))
                    }
                }
            }.awaitAll()

            val allItems = mutableListOf<MediaItem>()
            val allPeople = LinkedHashMap<String, MediaPerson>()
            val failed = mutableListOf<String>()

            for (outcome in outcomes) {
                outcome.onSuccess { (_, result) ->
                    allItems.addAll(result.items)
                    for (person in result.people) {
                        allPeople.putIfAbsent(person.name.lowercase(), person)
                    }
                }.onFailure { err ->
                    if (err is ServerSearchFailure) failed.add(err.serverId)
                }
            }

            CrossServerSearchResult(
                query = query.trim(),
                items = MediaItemParser.dedupeByExternalId(allItems, preferredServerId),
                people = allPeople.values.toList(),
                failedServerIds = failed,
            )
        }
    }
}

private class ServerSearchFailure(
    val serverId: String,
    cause: Throwable,
) : RuntimeException("Search failed on server $serverId", cause)
