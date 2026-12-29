// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Request descriptor passed to [InlinePreviewProvider] implementations when a focused
 * TV card dwells long enough to start an inline muted preview.
 */
data class InlinePreviewRequest(
    val itemId: String,
    val sourcePlugin: String = "",
    val mediaKind: String = "movie",
    val episodeId: String? = null,
    val trailerUrl: String = "",
    val resumePositionMs: Long = 0L,
    val maxHeight: Int = 720,
    val metadata: Map<String, String> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("item_id", itemId)
        put("source_plugin", sourcePlugin)
        put("media_kind", mediaKind)
        put("episode_id", episodeId ?: JSONObject.NULL)
        put("trailer_url", trailerUrl)
        put("resume_position_ms", resumePositionMs)
        put("max_height", maxHeight)
        put("metadata", JSONObject(metadata))
    }

    companion object {
        fun fromJson(obj: JSONObject): InlinePreviewRequest? {
            val itemId = obj.optCleanString("item_id") ?: obj.optCleanString("itemId") ?: return null
            return InlinePreviewRequest(
                itemId = itemId,
                sourcePlugin = obj.optCleanString("source_plugin") ?: obj.optCleanString("sourcePlugin").orEmpty(),
                mediaKind = obj.optCleanString("media_kind") ?: obj.optCleanString("mediaKind") ?: "movie",
                episodeId = obj.optCleanString("episode_id") ?: obj.optCleanString("episodeId"),
                trailerUrl = obj.optCleanString("trailer_url") ?: obj.optCleanString("trailerUrl").orEmpty(),
                resumePositionMs = obj.optLong("resume_position_ms", obj.optLong("resumePositionMs", 0L)),
                maxHeight = obj.optInt("max_height", obj.optInt("maxHeight", 720)),
                metadata = obj.optJSONObject("metadata").toStringMap(),
            )
        }
    }
}

/**
 * Resolved preview stream descriptor returned by an [InlinePreviewProvider].
 */
data class InlinePreviewSpec(
    val streamUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val startPositionMs: Long = 0L,
    val isTrailer: Boolean = false,
    val suppressProgressReporting: Boolean = true,
    val fullscreenDeepLink: String = "",
    val handoffToken: String = "",
    val fallbackFrames: List<String> = emptyList(),
    val providerSlug: String = "",
) {
    companion object {
        fun fromJson(obj: JSONObject, defaultProviderSlug: String = ""): InlinePreviewSpec? {
            val streamUrl = obj.optCleanString("stream_url") ?: obj.optCleanString("streamUrl") ?: return null
            return InlinePreviewSpec(
                streamUrl = streamUrl,
                headers = obj.optJSONObject("headers").toStringMap(),
                startPositionMs = obj.optLong("start_position_ms", obj.optLong("startPositionMs", 0L)),
                isTrailer = obj.optBoolean("is_trailer", obj.optBoolean("isTrailer", false)),
                suppressProgressReporting = obj.optBoolean(
                    "suppress_progress_reporting",
                    obj.optBoolean("suppressProgressReporting", true),
                ),
                fullscreenDeepLink = obj.optCleanString("fullscreen_deep_link")
                    ?: obj.optCleanString("fullscreenDeepLink").orEmpty(),
                handoffToken = obj.optCleanString("handoff_token")
                    ?: obj.optCleanString("handoffToken").orEmpty(),
                fallbackFrames = (obj.optJSONArray("fallback_frames") ?: obj.optJSONArray("fallbackFrames"))
                    .toStringList(),
                providerSlug = obj.optCleanString("provider_slug")
                    ?: obj.optCleanString("providerSlug")
                    ?: defaultProviderSlug,
            )
        }
    }
}

/**
 * Facet implemented by plugins that can resolve muted inline preview streams for focused cards.
 */
interface InlinePreviewProvider {
    val providerSlug: String
    fun canHandle(request: InlinePreviewRequest): Boolean
    suspend fun resolvePreview(request: InlinePreviewRequest): InlinePreviewSpec?
}

/**
 * Thread-safe registry resolving [InlinePreviewSpec] across registered [InlinePreviewProvider]s.
 * Prefers the provider matching [InlinePreviewRequest.sourcePlugin] when available.
 */
class InlinePreviewRegistry {
    private val providersBySlug = ConcurrentHashMap<String, InlinePreviewProvider>()

    fun register(provider: InlinePreviewProvider) {
        val slug = provider.providerSlug.trim()
        require(slug.isNotEmpty()) { "InlinePreviewProvider providerSlug must not be blank" }
        providersBySlug[slug] = provider
    }

    fun unregister(providerSlug: String) {
        providersBySlug.remove(providerSlug.trim())
    }

    fun providers(): List<InlinePreviewProvider> =
        providersBySlug.values.sortedBy { it.providerSlug.lowercase() }

    suspend fun resolve(request: InlinePreviewRequest): InlinePreviewSpec? {
        val preferredSlug = request.sourcePlugin.trim()
        val ordered = if (preferredSlug.isNotEmpty()) {
            val preferred = providersBySlug[preferredSlug]
            val rest = providers().filterNot { it.providerSlug.equals(preferredSlug, ignoreCase = false) }
            if (preferred != null) listOf(preferred) + rest else rest
        } else {
            providers()
        }
        for (provider in ordered) {
            val handles = try {
                provider.canHandle(request)
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                false
            }
            if (!handles) continue
            val spec = try {
                provider.resolvePreview(request)
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                null
            }
            if (spec != null && spec.streamUrl.isNotBlank()) {
                return if (spec.providerSlug.isBlank()) spec.copy(providerSlug = provider.providerSlug) else spec
            }
        }
        return null
    }
}
