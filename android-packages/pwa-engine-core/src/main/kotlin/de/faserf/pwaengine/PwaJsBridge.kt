// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.webkit.JavascriptInterface
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject

class PwaJsBridge(
    private val context: Context,
    private val pwaId: String,
    private val appName: String,
    private val getNotificationsEnabled: () -> Boolean,
    private val getMediaBridgeEnabled: () -> Boolean,
    private val onNotificationPosted: (Int) -> Unit = {},
    private val onMediaUpdated: (PwaMediaState) -> Unit = {},
) {
    @JavascriptInterface
    fun getNotificationPermission(): String =
        if (getNotificationsEnabled() && hasNotificationPermission()) "granted" else "denied"

    @JavascriptInterface
    fun requestNotificationPermission(): String = getNotificationPermission()

    @JavascriptInterface
    fun showNotification(title: String, body: String, tag: String?, iconUrl: String?) {
        if (!getNotificationsEnabled()) return
        if (!hasNotificationPermission()) {
            Log.w(TAG, "Notification permission not granted for PWA $pwaId")
            return
        }
        ensureNotificationChannel(context)
        val safeTitle = title.ifBlank { appName }
        val safeBody = body.trim()
        val notificationId = if (!tag.isNullOrBlank()) {
            ("$pwaId:$tag").hashCode()
        } else {
            (pwaId + System.currentTimeMillis()).hashCode()
        }
        val launchIntent = Intent(context, PwaHostActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("${PwaHostActivity.DEEP_LINK_SCHEME}://${PwaHostActivity.DEEP_LINK_HOST}?id=${Uri.encode(pwaId)}")
            putExtra(PwaHostActivity.EXTRA_PWA_ID, pwaId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val smallIconRes = arrayOf("flick_notification", "ic_notification", "ic_stat_notification")
            .firstNotNullOfOrNull { name -> context.resources.getIdentifier(name, "drawable", context.packageName).takeIf { it != 0 } }
            ?: android.R.drawable.ic_dialog_info
        val notification = NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(smallIconRes)
            .setContentTitle(safeTitle)
            .setContentText(safeBody)
            .setSubText(appName)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            val count = PwaNotificationCounts.increment(pwaId)
            onNotificationPosted(count)
        } catch (ex: SecurityException) {
            Log.w(TAG, "SecurityException posting notification for $pwaId: ${ex.message}")
        }
    }

    @JavascriptInterface
    fun updateMedia(json: String) {
        if (!getMediaBridgeEnabled()) return
        val state = runCatching {
            val obj = JSONObject(json)
            PwaMediaState(
                pwaId = pwaId,
                title = obj.optString("title", "").ifBlank { appName },
                artist = obj.optString("artist", ""),
                album = obj.optString("album", ""),
                artworkUrl = obj.optStringOrNull("artworkUrl"),
                isPlaying = obj.optBoolean("isPlaying", false),
                durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                updatedAtMs = System.currentTimeMillis(),
            )
        }.onFailure { ex ->
            Log.w(TAG, "Invalid media JSON from PWA $pwaId: ${ex.message}")
        }.getOrNull() ?: return

        PwaMediaBus.publish(state)
        onMediaUpdated(state)
    }

    @JavascriptInterface
    fun clearMedia() {
        PwaMediaBus.clearFor(pwaId)
    }

    @JavascriptInterface
    fun log(level: String, message: String) {
        when (level.lowercase()) {
            "warn", "error" -> Log.w(TAG, "[$pwaId] $message")
            else -> Log.d(TAG, "[$pwaId] $message")
        }
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    companion object {
        private const val TAG = "PwaJsBridge"
        const val JS_INTERFACE_NAME = "FaserfPwa"
        const val NOTIFICATION_CHANNEL_ID = "pwa_notifications"

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(NOTIFICATION_CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Web Apps (PWA)",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Notifications from installed Progressive Web Apps"
            }
            manager.createNotificationChannel(channel)
        }

        val BOOTSTRAP_JS: String = """
            (function() {
              if (window.__faserfPwaBootstrapped || !window.$JS_INTERFACE_NAME) return;
              window.__faserfPwaBootstrapped = true;

              const bridge = window.$JS_INTERFACE_NAME;

              function PwaNotification(title, options) {
                const opts = options || {};
                this.title = String(title || '');
                this.body = String(opts.body || '');
                this.tag = opts.tag ? String(opts.tag) : '';
                this.icon = opts.icon ? String(opts.icon) : '';
                this.onclick = null;
                this.onclose = null;
                bridge.showNotification(this.title, this.body, this.tag, this.icon);
              }
              Object.defineProperty(PwaNotification, 'permission', {
                get: function() { return bridge.getNotificationPermission(); },
                configurable: true
              });
              PwaNotification.requestPermission = function(cb) {
                const perm = bridge.requestNotificationPermission();
                if (typeof cb === 'function') cb(perm);
                return Promise.resolve(perm);
              };
              PwaNotification.prototype.close = function() {
                if (typeof this.onclose === 'function') this.onclose();
              };
              window.Notification = PwaNotification;

              const actionHandlers = {};
              let activeMedia = { title: '', artist: '', album: '', artworkUrl: null, isPlaying: false, durationMs: 0, positionMs: 0 };
              let lastSentAt = 0;

              function emitMedia(force) {
                const now = Date.now();
                if (!force && now - lastSentAt < 900) return;
                lastSentAt = now;
                try { bridge.updateMedia(JSON.stringify(activeMedia)); } catch (e) {}
              }

              window.__faserfPwaMediaAction = function(action) {
                const fn = actionHandlers[action];
                if (typeof fn === 'function') {
                  try { fn({ action: action }); return true; } catch (e) {}
                }
                const el = document.querySelector('video, audio');
                if (!el) return false;
                if (action === 'play') { el.play(); return true; }
                if (action === 'pause') { el.pause(); return true; }
                return false;
              };

              if (navigator.mediaSession) {
                const ms = navigator.mediaSession;
                const origSetHandler = ms.setActionHandler.bind(ms);
                ms.setActionHandler = function(action, handler) {
                  actionHandlers[action] = handler;
                  try { return origSetHandler(action, handler); } catch (e) {}
                };
                const proto = Object.getPrototypeOf(ms);
                const metaDesc = Object.getOwnPropertyDescriptor(proto, 'metadata');
                if (metaDesc && metaDesc.set) {
                  Object.defineProperty(ms, 'metadata', {
                    get: function() { return metaDesc.get.call(ms); },
                    set: function(meta) {
                      metaDesc.set.call(ms, meta);
                      if (meta) {
                        activeMedia.title = meta.title || document.title || '';
                        activeMedia.artist = meta.artist || '';
                        activeMedia.album = meta.album || '';
                        const art = Array.isArray(meta.artwork) && meta.artwork.length > 0 ? meta.artwork[meta.artwork.length - 1] : null;
                        activeMedia.artworkUrl = art && art.src ? art.src : null;
                        emitMedia(true);
                      }
                    },
                    configurable: true
                  });
                }
                const stateDesc = Object.getOwnPropertyDescriptor(proto, 'playbackState');
                if (stateDesc && stateDesc.set) {
                  Object.defineProperty(ms, 'playbackState', {
                    get: function() { return stateDesc.get.call(ms); },
                    set: function(state) {
                      stateDesc.set.call(ms, state);
                      activeMedia.isPlaying = state === 'playing';
                      emitMedia(true);
                    },
                    configurable: true
                  });
                }
              }

              function syncElement(el, playingOverride, force) {
                if (!el || (el.tagName !== 'AUDIO' && el.tagName !== 'VIDEO')) return;
                if (!activeMedia.title) activeMedia.title = document.title || '';
                if (typeof playingOverride === 'boolean') activeMedia.isPlaying = playingOverride;
                activeMedia.durationMs = isFinite(el.duration) ? Math.round(el.duration * 1000) : 0;
                activeMedia.positionMs = isFinite(el.currentTime) ? Math.round(el.currentTime * 1000) : 0;
                emitMedia(force);
              }

              document.addEventListener('play', function(e) { syncElement(e.target, true, true); }, true);
              document.addEventListener('pause', function(e) { syncElement(e.target, false, true); }, true);
              document.addEventListener('ended', function(e) {
                syncElement(e.target, false, true);
                bridge.clearMedia();
              }, true);
              document.addEventListener('timeupdate', function(e) { syncElement(e.target, !e.target.paused, false); }, true);
              document.addEventListener('loadedmetadata', function(e) { syncElement(e.target, !e.target.paused, true); }, true);
            })();
        """.trimIndent()
    }
}
