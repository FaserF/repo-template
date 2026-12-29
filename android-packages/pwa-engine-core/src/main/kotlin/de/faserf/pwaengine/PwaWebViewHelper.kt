// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Environment
import android.util.Log
import android.view.View
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar

internal object PwaWebViewHelper {
    private const val TAG = "PwaWebViewHelper"

    @SuppressLint("SetJavaScriptEnabled")
    fun configureHardenedSettings(view: WebView) {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }
    }

    fun createWebViewClient(
        context: Context,
        pwa: InstalledPwa,
        progressBar: ProgressBar,
        onHistoryChanged: (Boolean) -> Unit = {},
    ): WebViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            super.onPageStarted(view, url, favicon)
            progressBar.visibility = View.VISIBLE
            onHistoryChanged(view.canGoBack())
            view.evaluateJavascript(PwaJsBridge.BOOTSTRAP_JS, null)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            progressBar.visibility = View.GONE
            onHistoryChanged(view.canGoBack())
            view.evaluateJavascript(PwaJsBridge.BOOTSTRAP_JS, null)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            onHistoryChanged(view.canGoBack())
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url ?: return false
            val scheme = uri.scheme?.lowercase().orEmpty()
            if (scheme == "http" || scheme == "https") {
                val scopeHost = Uri.parse(pwa.scopeUrl).host
                if (scopeHost != null && uri.host.equals(scopeHost, ignoreCase = true)) {
                    return false
                }
            }
            return try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                true
            } catch (ex: ActivityNotFoundException) {
                Log.w(TAG, "No activity to handle URI $uri: ${ex.message}")
                false
            }
        }
    }

    fun enqueueDownload(
        context: Context,
        url: String?,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
    ) {
        val safeUrl = url?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return
        runCatching {
            val fileName = URLUtil.guessFileName(safeUrl, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(safeUrl)).apply {
                setMimeType(mimeType)
                addRequestHeader("User-Agent", userAgent.orEmpty())
                setTitle(fileName)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            dm?.enqueue(request)
        }.onFailure { ex ->
            Log.w(TAG, "Download enqueue failed for $safeUrl: ${ex.message}")
        }
    }

    fun createMediaSession(context: Context, pwa: InstalledPwa, onAction: (String) -> Unit): MediaSession =
        MediaSession(context, "faserf_pwa_${pwa.id}").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = onAction("play")
                override fun onPause() = onAction("pause")
                override fun onSkipToNext() = onAction("nexttrack")
                override fun onSkipToPrevious() = onAction("previoustrack")
            })
            isActive = true
        }

    fun updateMediaSession(session: MediaSession?, state: PwaMediaState) {
        session ?: return
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, state.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, state.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, state.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs)
            .build()
        session.setMetadata(metadata)
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        val playbackState = PlaybackState.Builder()
            .setActions(actions)
            .setState(
                if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                state.positionMs,
                if (state.isPlaying) 1f else 0f,
            )
            .build()
        session.setPlaybackState(playbackState)
    }

    fun parseColorOrDefault(hex: String?, fallback: Int): Int =
        runCatching { hex?.let(Color::parseColor) ?: fallback }.getOrDefault(fallback)

    fun isLightColor(color: Int): Boolean =
        (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0 > 0.62
}
