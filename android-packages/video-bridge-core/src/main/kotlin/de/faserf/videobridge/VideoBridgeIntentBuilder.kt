package de.faserf.videobridge

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.net.URLEncoder

/**
 * Pure-Kotlin representation of an Android Intent produced by [VideoBridgeIntentBuilder].
 * Exposed so callers and JVM unit tests can inspect exact routing metadata reliably.
 */
data class VideoIntentSpec(
    val action: String,
    val dataUri: String? = null,
    val packageName: String,
    val componentClassName: String? = null,
    val flags: Int = Intent.FLAG_ACTIVITY_NEW_TASK,
    val booleanExtras: Map<String, Boolean> = emptyMap(),
    val stringExtras: Map<String, String> = emptyMap(),
) {
    fun toIntent(): Intent {
        val intent = if (!dataUri.isNullOrBlank()) {
            Intent(action, Uri.parse(dataUri))
        } else {
            Intent(action)
        }
        intent.setPackage(packageName)
        if (!componentClassName.isNullOrBlank()) {
            intent.component = ComponentName(packageName, componentClassName)
        }
        if (flags != 0) {
            intent.addFlags(flags)
        }
        booleanExtras.forEach { (key, value) -> intent.putExtra(key, value) }
        stringExtras.forEach { (key, value) -> intent.putExtra(key, value) }
        return intent
    }
}

/**
 * Builds package-pinned direct playback, playlist, channel, search, section, and setup intents
 * tailored to each of the 4 supported video backend tiers.
 */
object VideoBridgeIntentBuilder {
    private const val TAG = "VideoBridgeIntentBuilder"

    const val EXTRA_FINISH_ON_ENDED = "finish_on_ended"
    const val EXTRA_INCOGNITO_INTENT = "INCOGNITO_INTENT"
    const val EXTRA_INCOGNITO = "incognito"
    const val EXTRA_ADD_TO_QUEUE = "add_to_queue"
    const val EXTRA_VIDEO_ID = "video_id"
    const val EXTRA_POSITION_SEC = "position_sec"
    const val EXTRA_START_TIME_MS = "start_time_ms"

    fun buildVideoPlaySpec(
        backend: InstalledVideoBackend,
        urlOrId: String,
        startSeconds: Long = 0L,
        finishOnEnded: Boolean = true,
        incognito: Boolean = false,
        addToQueue: Boolean = false,
        useVndScheme: Boolean = !backend.isTvVariant && startSeconds <= 0L,
    ): VideoIntentSpec {
        val videoId = VideoBridgeResolver.extractYouTubeVideoId(urlOrId)
        val safeStart = startSeconds.coerceAtLeast(0L)
        val boolExtras = linkedMapOf<String, Boolean>()
        val strExtras = linkedMapOf<String, String>()

        val dataUri = when {
            backend.tier == VideoBackendTier.SMARTTUBE -> {
                if (videoId != null) {
                    val base = "https://www.youtube.com/watch?v=$videoId"
                    if (safeStart > 0L) "$base&t=${safeStart}s" else base
                } else {
                    appendTimestampParam(urlOrId.trim(), safeStart)
                }
            }
            videoId != null && useVndScheme -> "vnd.youtube:$videoId"
            videoId != null -> {
                val base = "https://www.youtube.com/watch?v=$videoId"
                if (safeStart > 0L) "$base&t=${safeStart}s" else base
            }
            else -> appendTimestampParam(urlOrId.trim(), safeStart)
        }

        if (backend.tier == VideoBackendTier.SMARTTUBE || backend.supportsFinishOnEnded) {
            if (finishOnEnded) {
                boolExtras[EXTRA_FINISH_ON_ENDED] = true
            }
            if (incognito) {
                boolExtras[EXTRA_INCOGNITO_INTENT] = true
                boolExtras[EXTRA_INCOGNITO] = true
            }
            if (addToQueue) {
                boolExtras[EXTRA_ADD_TO_QUEUE] = true
            }
        }
        if (videoId != null) {
            strExtras[EXTRA_VIDEO_ID] = videoId
        }
        if (safeStart > 0L) {
            strExtras[EXTRA_POSITION_SEC] = safeStart.toString()
            strExtras[EXTRA_START_TIME_MS] = (safeStart * 1000L).toString()
        }

        return VideoIntentSpec(
            action = Intent.ACTION_VIEW,
            dataUri = dataUri,
            packageName = backend.packageName,
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
            booleanExtras = boolExtras,
            stringExtras = strExtras,
        )
    }

    fun buildPlaylistSpec(
        backend: InstalledVideoBackend,
        playlistIdOrUrl: String,
    ): VideoIntentSpec {
        val trimmed = playlistIdOrUrl.trim()
        val uri = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://www.youtube.com/playlist?list=${encodeQuery(trimmed)}"
        }
        return VideoIntentSpec(
            action = Intent.ACTION_VIEW,
            dataUri = uri,
            packageName = backend.packageName,
            flags = Intent.FLAG_ACTIVITY_NEW_TASK,
        )
    }

    fun buildChannelSpec(
        backend: InstalledVideoBackend,
        channelIdOrUrl: String,
    ): VideoIntentSpec {
        val trimmed = channelIdOrUrl.trim()
        val uri = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("@") -> "https://www.youtube.com/$trimmed"
            else -> "https://www.youtube.com/channel/${encodeQuery(trimmed)}"
        }
        return VideoIntentSpec(
            action = Intent.ACTION_VIEW,
            dataUri = uri,
            packageName = backend.packageName,
            flags = Intent.FLAG_ACTIVITY_NEW_TASK,
        )
    }

    fun buildSearchSpec(
        backend: InstalledVideoBackend,
        query: String,
    ): VideoIntentSpec {
        val encoded = encodeQuery(query.trim())
        return VideoIntentSpec(
            action = Intent.ACTION_VIEW,
            dataUri = "https://www.youtube.com/results?search_query=$encoded",
            packageName = backend.packageName,
            flags = Intent.FLAG_ACTIVITY_NEW_TASK,
        )
    }

    fun buildSectionSpec(
        backend: InstalledVideoBackend,
        kind: VideoFeedKind,
        resolvedActivityClass: String? = null,
    ): VideoIntentSpec {
        if (backend.tier == VideoBackendTier.SMARTTUBE && !resolvedActivityClass.isNullOrBlank()) {
            return VideoIntentSpec(
                action = Intent.ACTION_VIEW,
                dataUri = null,
                packageName = backend.packageName,
                componentClassName = resolvedActivityClass,
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
            )
        }
        val uri = when (kind) {
            VideoFeedKind.SUBSCRIPTIONS -> "https://www.youtube.com/feed/subscriptions"
            VideoFeedKind.HISTORY -> "https://www.youtube.com/feed/history"
            VideoFeedKind.PLAYLISTS -> "https://www.youtube.com/feed/playlists"
            VideoFeedKind.CHANNEL -> "https://www.youtube.com/feed/channels"
            VideoFeedKind.RECOMMENDED -> "https://www.youtube.com/"
        }
        return VideoIntentSpec(
            action = Intent.ACTION_VIEW,
            dataUri = uri,
            packageName = backend.packageName,
            flags = Intent.FLAG_ACTIVITY_NEW_TASK,
        )
    }

    fun buildVideoPlayIntent(
        backend: InstalledVideoBackend,
        urlOrId: String,
        startSeconds: Long = 0L,
        finishOnEnded: Boolean = true,
        incognito: Boolean = false,
        addToQueue: Boolean = false,
        useVndScheme: Boolean = !backend.isTvVariant && startSeconds <= 0L,
    ): Intent = buildVideoPlaySpec(
        backend = backend,
        urlOrId = urlOrId,
        startSeconds = startSeconds,
        finishOnEnded = finishOnEnded,
        incognito = incognito,
        addToQueue = addToQueue,
        useVndScheme = useVndScheme,
    ).toIntent()

    fun buildPlaylistIntent(
        backend: InstalledVideoBackend,
        playlistIdOrUrl: String,
    ): Intent = buildPlaylistSpec(backend, playlistIdOrUrl).toIntent()

    fun buildChannelIntent(
        backend: InstalledVideoBackend,
        channelIdOrUrl: String,
    ): Intent = buildChannelSpec(backend, channelIdOrUrl).toIntent()

    fun buildSearchIntent(
        backend: InstalledVideoBackend,
        query: String,
    ): Intent = buildSearchSpec(backend, query).toIntent()

    fun buildSectionIntent(
        context: Context,
        backend: InstalledVideoBackend,
        kind: VideoFeedKind,
    ): Intent {
        val resolvedClass = if (backend.tier == VideoBackendTier.SMARTTUBE) {
            VideoBridgeResolver.findSectionActivity(context.packageManager, backend.packageName, kind)
        } else {
            null
        }
        return buildSectionSpec(backend, kind, resolvedClass).toIntent()
    }

    fun buildSetupLaunchIntent(
        context: Context,
        backend: InstalledVideoBackend,
    ): Intent? {
        val pm = context.packageManager
        return try {
            val intent = pm.getLeanbackLaunchIntentForPackage(backend.packageName)
                ?: pm.getLaunchIntentForPackage(backend.packageName)
            intent?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to build setup launch intent for ${backend.packageName}", e)
            null
        }
    }

    private fun appendTimestampParam(url: String, startSeconds: Long): String {
        if (startSeconds <= 0L || url.isEmpty()) return url
        if (Regex("[?&]t=").containsMatchIn(url)) return url
        val separator = if (url.contains('?')) '&' else '?'
        return "$url${separator}t=${startSeconds}s"
    }

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name())
}
