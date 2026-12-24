package de.faserf.cast.googlecast

import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget

/**
 * Pure JVM parser for `_googlecast._tcp` DNS-SD TXT records.
 *
 * Google Cast capability bitmask (`ca=`):
 * - `0x01` (`1`): video output supported (Chromecast, Google TV, Nest Hub)
 * - `0x04` (`4`): audio output supported (speakers, displays, TVs)
 * - `0x20` (`32`): multizone group
 */
object GoogleCastTxtParser {
    const val SERVICE_TYPE = "_googlecast._tcp."
    const val DEFAULT_CAST_PORT = 8009

    const val CAP_VIDEO_OUT = 0x01
    const val CAP_VIDEO_IN = 0x02
    const val CAP_AUDIO_OUT = 0x04
    const val CAP_AUDIO_IN = 0x08
    const val CAP_DEV_MODE = 0x10
    const val CAP_MULTIZONE_GROUP = 0x20

    private val AUDIO_ONLY_MODEL_HINTS = listOf(
        "google home mini",
        "nest mini",
        "nest audio",
        "google home",
        "chromecast audio",
        "sonos",
        "speaker",
    )

    private val VIDEO_MODEL_HINTS = listOf(
        "chromecast",
        "google tv",
        "android tv",
        "nest hub",
        "smart display",
        "streamer",
        "shield",
        "tv",
    )

    fun parse(
        serviceName: String,
        host: String,
        port: Int = DEFAULT_CAST_PORT,
        txtAttributes: Map<String, String>,
    ): HandoffTarget? {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) return null
        val norm = txtAttributes.entries.associate { (k, v) -> k.trim().lowercase() to v.trim() }

        val id = norm["id"].orEmpty().ifBlank { serviceName.trim() }
        if (id.isEmpty()) return null
        val model = norm["md"].orEmpty()
        val friendlyName = norm["fn"].orEmpty().ifBlank { model.ifBlank { serviceName.trim() } }
        val status = norm["rs"].orEmpty()
        val ca = norm["ca"]?.toIntOrNull() ?: 0
        val lowerModel = model.lowercase()

        val isGroup = (ca and CAP_MULTIZONE_GROUP) != 0 ||
            lowerModel.contains("cast group") ||
            lowerModel.contains("speaker group")
        val videoFromCa = (ca and CAP_VIDEO_OUT) != 0
        val audioFromCa = (ca and CAP_AUDIO_OUT) != 0
        val isExplicitAudioOnly = isGroup || (AUDIO_ONLY_MODEL_HINTS.any { lowerModel.contains(it) } && !lowerModel.contains("chromecast with google tv") && !lowerModel.contains("ultra"))

        val supportsVideo = when {
            isGroup -> false
            ca > 0 -> videoFromCa
            isExplicitAudioOnly -> false
            else -> VIDEO_MODEL_HINTS.any { lowerModel.contains(it) }
        }
        val supportsAudio = when {
            ca > 0 -> audioFromCa || videoFromCa
            else -> true
        }
        val category = when {
            isGroup -> HandoffDeviceCategory.SPEAKER_GROUP
            supportsVideo -> HandoffDeviceCategory.TV_DISPLAY
            else -> HandoffDeviceCategory.SPEAKER
        }
        return HandoffTarget(
            id = "gcast:$id",
            name = friendlyName,
            protocol = HandoffProtocol.GOOGLE_CAST,
            category = category,
            host = cleanHost,
            port = port.takeIf { it > 0 } ?: DEFAULT_CAST_PORT,
            supportsAudio = supportsAudio,
            supportsVideo = supportsVideo,
            modelName = model.ifBlank { null },
            isActiveOutput = status.isNotBlank(),
        )
    }
}
