package de.faserf.videobridge

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.util.Log
import androidx.tvprovider.media.tv.TvContractCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads Android TV Preview Channels from installed video backends and dispatches
 * silent background refresh broadcasts to Tier 1 SmartTube when available.
 */
object VideoBridgeFeedRepository {
    private const val TAG = "VideoBridgeFeedRepo"

    private val CHANNEL_PROJECTION = arrayOf(
        TvContractCompat.Channels._ID,
        TvContractCompat.Channels.COLUMN_PACKAGE_NAME,
        TvContractCompat.Channels.COLUMN_DISPLAY_NAME,
        TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID,
    )

    private val PROGRAM_PROJECTION = arrayOf(
        TvContractCompat.PreviewPrograms._ID,
        TvContractCompat.PreviewPrograms.COLUMN_TITLE,
        TvContractCompat.PreviewPrograms.COLUMN_SHORT_DESCRIPTION,
        TvContractCompat.PreviewPrograms.COLUMN_AUTHOR,
        TvContractCompat.PreviewPrograms.COLUMN_POSTER_ART_URI,
        TvContractCompat.PreviewPrograms.COLUMN_THUMBNAIL_URI,
        TvContractCompat.PreviewPrograms.COLUMN_INTENT_URI,
        TvContractCompat.PreviewPrograms.COLUMN_DURATION_MILLIS,
        TvContractCompat.PreviewPrograms.COLUMN_LIVE,
    )

    fun classifyFeedKind(displayName: String?, providerId: String?): VideoFeedKind {
        val combined = "${displayName.orEmpty()} ${providerId.orEmpty()}".lowercase()
        return when {
            combined.contains("subscri") || combined.contains("abonnement") -> VideoFeedKind.SUBSCRIPTIONS
            combined.contains("history") ||
                combined.contains("verlauf") ||
                combined.contains("watch again") ||
                combined.contains("recently") -> VideoFeedKind.HISTORY
            combined.contains("playlist") -> VideoFeedKind.PLAYLISTS
            combined.contains("channel") || combined.contains("kanal") -> VideoFeedKind.CHANNEL
            else -> VideoFeedKind.RECOMMENDED
        }
    }

    suspend fun loadShelves(
        context: Context,
        backend: InstalledVideoBackend? = null,
        includeFallbackTvBackends: Boolean = true,
        maxItemsPerShelf: Int = 30,
    ): List<VideoFeedShelf> = withContext(Dispatchers.IO) {
        val primary = backend ?: VideoBridgeResolver.resolveActiveBackend(context)
            ?: return@withContext emptyList()
        val targetPackages = linkedSetOf(primary.packageName)
        if (includeFallbackTvBackends) {
            VideoBridgeResolver.discoverInstalledBackends(context)
                .filter { it.isTvVariant }
                .forEach { targetPackages.add(it.packageName) }
        }
        val channels = queryChannels(context, targetPackages)
        if (channels.isEmpty()) return@withContext emptyList()

        val shelves = mutableListOf<VideoFeedShelf>()
        for (channel in channels) {
            val items = queryPrograms(
                context = context,
                channel = channel,
                maxItems = maxItemsPerShelf.coerceAtLeast(1),
            )
            if (items.isNotEmpty()) {
                shelves.add(
                    VideoFeedShelf(
                        id = "${channel.packageName}:${channel.id}",
                        title = channel.displayName,
                        kind = channel.kind,
                        sourcePackage = channel.packageName,
                        items = items,
                    ),
                )
            }
        }
        shelves.sortedWith(
            compareBy<VideoFeedShelf> { it.sourcePackage != primary.packageName }
                .thenBy { it.kind.ordinal }
                .thenBy { it.title.lowercase() },
        )
    }

    fun triggerSilentRefresh(context: Context, backend: InstalledVideoBackend): Boolean {
        if (backend.tier != VideoBackendTier.SMARTTUBE || !backend.supportsChannelsRefresh) {
            return false
        }
        return try {
            val intent = Intent(VideoBridgePackages.SMARTTUBE_CHANNELS_ACTION).apply {
                component = ComponentName(
                    backend.packageName,
                    VideoBridgePackages.SMARTTUBE_CHANNELS_RECEIVER,
                )
                setPackage(backend.packageName)
            }
            context.sendBroadcast(intent)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Permission denied broadcasting channel refresh to ${backend.packageName}", e)
            false
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed broadcasting channel refresh to ${backend.packageName}", e)
            false
        }
    }

    private data class ChannelRow(
        val id: Long,
        val packageName: String,
        val displayName: String,
        val kind: VideoFeedKind,
    )

    private fun queryChannels(
        context: Context,
        targetPackages: Set<String>,
    ): List<ChannelRow> {
        val result = mutableListOf<ChannelRow>()
        val cursor: Cursor? = try {
            context.contentResolver.query(
                TvContractCompat.Channels.CONTENT_URI,
                CHANNEL_PROJECTION,
                null,
                null,
                null,
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing READ_EPG_DATA permission while querying preview channels", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Preview channel provider rejected query", e)
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unexpected error querying preview channels", e)
            null
        }

        cursor?.use { c ->
            val idIdx = c.getColumnIndex(TvContractCompat.Channels._ID)
            val pkgIdx = c.getColumnIndex(TvContractCompat.Channels.COLUMN_PACKAGE_NAME)
            val nameIdx = c.getColumnIndex(TvContractCompat.Channels.COLUMN_DISPLAY_NAME)
            val providerIdx = c.getColumnIndex(TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID)
            while (c.moveToNext()) {
                val pkg = if (pkgIdx >= 0) c.getString(pkgIdx).orEmpty() else ""
                if (pkg !in targetPackages) continue
                val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                val displayName = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else ""
                val providerId = if (providerIdx >= 0) c.getString(providerIdx) else null
                val kind = classifyFeedKind(displayName, providerId)
                result.add(
                    ChannelRow(
                        id = id,
                        packageName = pkg,
                        displayName = displayName.ifBlank { kind.name },
                        kind = kind,
                    ),
                )
            }
        }
        return result
    }

    private fun queryPrograms(
        context: Context,
        channel: ChannelRow,
        maxItems: Int,
    ): List<VideoFeedItem> {
        val uri = TvContractCompat.buildPreviewProgramsUriForChannel(channel.id)
        val cursor: Cursor? = try {
            context.contentResolver.query(uri, PROGRAM_PROJECTION, null, null, null)
        } catch (e: SecurityException) {
            Log.w(TAG, "Permission denied reading preview programs for channel ${channel.id}", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Invalid preview program URI for channel ${channel.id}", e)
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unexpected error reading preview programs for channel ${channel.id}", e)
            null
        }

        val items = mutableListOf<VideoFeedItem>()
        cursor?.use { c ->
            val idIdx = c.getColumnIndex(TvContractCompat.PreviewPrograms._ID)
            val titleIdx = c.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_TITLE)
            val descIdx = c.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_SHORT_DESCRIPTION)
            val authorIdx = c.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_AUTHOR)
            val posterIdx = c.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_POSTER_ART_URI)
            val thumbIdx = c.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_THUMBNAIL_URI)
            val intentIdx = c.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_INTENT_URI)
            val durationIdx = c.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_DURATION_MILLIS)
            val liveIdx = c.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_LIVE)

            while (c.moveToNext() && items.size < maxItems) {
                val id = if (idIdx >= 0) c.getLong(idIdx).toString() else continue
                val title = if (titleIdx >= 0) c.getString(titleIdx).orEmpty().trim() else ""
                val rawIntent = if (intentIdx >= 0) c.getString(intentIdx).orEmpty().trim() else ""
                if (title.isEmpty() || rawIntent.isEmpty()) continue
                val playbackUrl = extractPlaybackUrl(rawIntent) ?: continue
                val videoId = VideoBridgeResolver.extractYouTubeVideoId(playbackUrl)
                val thumb = readFirstNonBlank(c, thumbIdx, posterIdx)
                val duration = if (durationIdx >= 0 && !c.isNull(durationIdx)) {
                    c.getLong(durationIdx).takeIf { it > 0L }
                } else {
                    null
                }
                val isLive = liveIdx >= 0 && !c.isNull(liveIdx) && c.getInt(liveIdx) == 1
                items.add(
                    VideoFeedItem(
                        id = "${channel.packageName}:$id",
                        title = title,
                        subtitle = if (descIdx >= 0) c.getString(descIdx) else null,
                        thumbnailUrl = thumb,
                        playbackUrl = playbackUrl,
                        videoId = videoId,
                        channelName = if (authorIdx >= 0) c.getString(authorIdx) else null,
                        durationMillis = duration,
                        isLive = isLive,
                        kind = channel.kind,
                        sourcePackage = channel.packageName,
                    ),
                )
            }
        }
        return items
    }

    private fun extractPlaybackUrl(rawIntentUri: String): String? {
        if (rawIntentUri.startsWith("http://") || rawIntentUri.startsWith("https://")) {
            return rawIntentUri
        }
        return try {
            val parsed = Intent.parseUri(rawIntentUri, Intent.URI_INTENT_SCHEME)
            parsed.dataString ?: rawIntentUri
        } catch (e: RuntimeException) {
            Log.d(TAG, "Falling back to raw intent URI string: $rawIntentUri", e)
            rawIntentUri
        }
    }

    private fun readFirstNonBlank(cursor: Cursor, firstIdx: Int, secondIdx: Int): String? {
        val first = if (firstIdx >= 0) cursor.getString(firstIdx)?.trim() else null
        if (!first.isNullOrEmpty()) return first
        val second = if (secondIdx >= 0) cursor.getString(secondIdx)?.trim() else null
        return second?.ifEmpty { null }
    }
}
