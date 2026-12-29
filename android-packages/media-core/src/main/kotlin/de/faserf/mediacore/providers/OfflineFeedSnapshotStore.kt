// SPDX-License-Identifier: MIT
package de.faserf.mediacore.providers

import de.faserf.mediacore.sync.MediaHubShelf
import de.faserf.mediacore.sync.MediaHubTrack
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Atomic offline-first snapshot of Home shelves, Library tracks, Playlists, and Liked IDs. */
data class OfflineFeedSnapshot(
    val savedAtEpochMs: Long = System.currentTimeMillis(),
    val homeShelves: List<MediaHubShelf> = emptyList(),
    val libraryTracks: List<PlaybackTrack> = emptyList(),
    val playlists: List<DirectPlaylistSummary> = emptyList(),
    val likedTrackIds: Set<String> = emptySet(),
)

/**
 * Atomic UTF-8 JSON persistence backing instant cold-start hydration of the Music Home &
 * Library screens without waiting on network or companion Hub availability.
 */
class OfflineFeedSnapshotStore(private val file: File) {

    fun save(snapshot: OfflineFeedSnapshot): Boolean = runCatching {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(encode(snapshot), Charsets.UTF_8)
        runCatching {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        true
    }.getOrDefault(false)

    fun load(): OfflineFeedSnapshot? {
        if (!file.isFile) return null
        return runCatching { decode(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    fun clear() {
        runCatching { file.delete() }
    }

    private fun encode(snapshot: OfflineFeedSnapshot): String = JSONObject().apply {
        put("savedAtEpochMs", snapshot.savedAtEpochMs)
        put(
            "homeShelves",
            JSONArray().apply {
                snapshot.homeShelves.forEach { shelf ->
                    put(
                        JSONObject().apply {
                            put("id", shelf.id)
                            put("title", shelf.title)
                            put("layout", shelf.layout)
                            put("items", JSONArray().apply { shelf.items.forEach { put(encodeHubTrack(it)) } })
                        },
                    )
                }
            },
        )
        put("libraryTracks", JSONArray().apply { snapshot.libraryTracks.forEach { put(encodePlaybackTrack(it)) } })
        put(
            "playlists",
            JSONArray().apply {
                snapshot.playlists.forEach { pl ->
                    put(
                        JSONObject()
                            .put("id", pl.id)
                            .put("title", pl.title)
                            .put("provider", pl.provider)
                            .put("trackCount", pl.trackCount)
                            .put("artworkUrl", pl.artworkUrl)
                            .put("isEditable", pl.isEditable),
                    )
                }
            },
        )
        put("likedTrackIds", JSONArray(snapshot.likedTrackIds.toList()))
    }.toString()

    private fun decode(raw: String): OfflineFeedSnapshot {
        val root = JSONObject(raw)
        val shelves = root.optJSONArray("homeShelves")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val items = obj.optJSONArray("items")?.let { itemArr ->
                    (0 until itemArr.length()).mapNotNull { decodeHubTrack(itemArr.optJSONObject(it)) }
                }.orEmpty()
                MediaHubShelf(
                    id = obj.optString("id"),
                    title = obj.optString("title"),
                    layout = obj.optString("layout", "horizontal"),
                    items = items,
                )
            }
        }.orEmpty()
        val library = root.optJSONArray("libraryTracks")?.let { arr ->
            (0 until arr.length()).mapNotNull { decodePlaybackTrack(arr.optJSONObject(it)) }
        }.orEmpty()
        val playlists = root.optJSONArray("playlists")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                DirectPlaylistSummary(
                    id = id,
                    title = obj.optString("title"),
                    provider = obj.optString("provider"),
                    trackCount = obj.optInt("trackCount", 0),
                    artworkUrl = obj.optString("artworkUrl"),
                    isEditable = obj.optBoolean("isEditable", true),
                )
            }
        }.orEmpty()
        val liked = root.optJSONArray("likedTrackIds")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
        }.orEmpty()
        return OfflineFeedSnapshot(
            savedAtEpochMs = root.optLong("savedAtEpochMs", 0L),
            homeShelves = shelves,
            libraryTracks = library,
            playlists = playlists,
            likedTrackIds = liked,
        )
    }

    private fun encodeHubTrack(t: MediaHubTrack): JSONObject = JSONObject()
        .put("id", t.id)
        .put("title", t.title)
        .put("artist", t.artist)
        .put("album", t.album)
        .put("artworkUrl", t.artworkUrl)
        .put("durationMs", t.durationMs)
        .put("provider", t.provider.apiKey)
        .put("streamHintUrl", t.streamHintUrl)
        .put("isrc", t.isrc)
        .put("videoId", t.videoId)

    private fun decodeHubTrack(obj: JSONObject?): MediaHubTrack? {
        if (obj == null) return null
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
        return MediaHubTrack(
            id = id,
            title = obj.optString("title"),
            artist = obj.optString("artist"),
            album = obj.optString("album"),
            artworkUrl = obj.optString("artworkUrl"),
            durationMs = obj.optLong("durationMs", 0L),
            provider = MusicSourceProvider.fromRaw(obj.optString("provider")),
            streamHintUrl = obj.optString("streamHintUrl"),
            isrc = obj.optString("isrc"),
            videoId = obj.optString("videoId"),
        )
    }

    private fun encodePlaybackTrack(t: PlaybackTrack): JSONObject = JSONObject()
        .put("id", t.id)
        .put("uri", t.uri)
        .put("title", t.title)
        .put("artist", t.artist)
        .put("album", t.album)
        .put("artworkUrl", t.artworkUrl)
        .put("durationMs", t.durationMs)
        .put("source", t.source)
        .put("streamUrl", t.streamUrl)
        .put("isrc", t.isrc)
        .put("serverId", t.serverId)

    private fun decodePlaybackTrack(obj: JSONObject?): PlaybackTrack? {
        if (obj == null) return null
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
        return PlaybackTrack(
            id = id,
            uri = obj.optString("uri"),
            title = obj.optString("title"),
            artist = obj.optString("artist"),
            album = obj.optString("album"),
            artworkUrl = obj.optString("artworkUrl"),
            durationMs = obj.optLong("durationMs", 0L),
            source = obj.optString("source"),
            streamUrl = obj.optString("streamUrl"),
            isrc = obj.optString("isrc"),
            serverId = obj.optString("serverId"),
        )
    }

    companion object {
        fun defaultFile(filesDir: File): File = File(filesDir, "music_feed_snapshot_v1.json")
    }
}
