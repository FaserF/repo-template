package de.faserf.cast.handoff

/**
 * Strict capability filter and deterministic ranking for cross-device handoff targets.
 * - [HandoffContentKind.MUSIC_AUDIO]: includes audio speakers, speaker groups, TVs, phones, desktops.
 * - Video kinds ([VIDEO_YOUTUBE], [CINEMA_VIDEO], [LIVE_TV], [CAMERA_STREAM]): video-capable ONLY.
 */
object UniversalHandoffFilter {
    fun filterForContent(
        kind: HandoffContentKind,
        targets: Collection<HandoffTarget>,
        localDeviceId: String? = null,
    ): List<HandoffTarget> {
        val seenIds = LinkedHashSet<String>()
        return targets
            .asSequence()
            .filter { target ->
                target.id.isNotBlank() &&
                    target.name.isNotBlank() &&
                    (localDeviceId.isNullOrBlank() || !target.id.equals(localDeviceId, ignoreCase = true)) &&
                    seenIds.add(target.id)
            }
            .filter { target ->
                if (kind.requiresVideo) {
                    target.supportsVideo
                } else {
                    target.supportsAudio || target.supportsVideo
                }
            }
            .sortedWith(
                compareByDescending<HandoffTarget> { it.isActiveOutput }
                    .thenByDescending { it.isPaired }
                    .thenBy { protocolRank(it.protocol, kind) }
                    .thenBy { categoryRank(it.category, kind) }
                    .thenBy { it.name.lowercase() },
            )
            .toList()
    }

    /**
     * Classifies a Home Assistant `media_player.*` entity into a capability-accurate [HandoffTarget].
     */
    fun fromHomeAssistantEntity(
        entityId: String,
        friendlyName: String,
        deviceClass: String?,
        state: String?,
        supportedFeatures: Int = 0,
    ): HandoffTarget? {
        if (!entityId.startsWith("media_player.")) return null
        val normState = state?.lowercase().orEmpty()
        if (normState == "unavailable" || normState == "unknown") return null

        val lowerClass = deviceClass?.lowercase().orEmpty()
        val lowerName = "$entityId $friendlyName".lowercase()
        val isTv = lowerClass == "tv" ||
            lowerName.contains("tv") ||
            lowerName.contains("chromecast") ||
            lowerName.contains("shield") ||
            lowerName.contains("projector") ||
            lowerName.contains("beamer")
        val isGroup = lowerName.contains("group") || lowerName.contains("gruppe") || lowerName.contains("all speakers")
        val category = when {
            isTv -> HandoffDeviceCategory.TV_DISPLAY
            isGroup -> HandoffDeviceCategory.SPEAKER_GROUP
            else -> HandoffDeviceCategory.SPEAKER
        }
        return HandoffTarget(
            id = "ha:$entityId",
            name = friendlyName.ifBlank { entityId.removePrefix("media_player.") },
            protocol = HandoffProtocol.HOME_ASSISTANT,
            category = category,
            supportsAudio = true,
            supportsVideo = isTv,
            haEntityId = entityId,
            modelName = deviceClass?.takeIf { it.isNotBlank() },
            isActiveOutput = normState == "playing" || normState == "buffering",
        )
    }

    private fun protocolRank(protocol: HandoffProtocol, kind: HandoffContentKind): Int = when {
        kind.requiresVideo && protocol == HandoffProtocol.FASERF_PEER -> 0
        kind.requiresVideo && protocol == HandoffProtocol.GOOGLE_CAST -> 1
        kind.requiresVideo -> 2
        protocol == HandoffProtocol.FASERF_PEER -> 0
        protocol == HandoffProtocol.GOOGLE_CAST -> 1
        else -> 2
    }

    private fun categoryRank(category: HandoffDeviceCategory, kind: HandoffContentKind): Int =
        if (kind.requiresVideo) {
            when (category) {
                HandoffDeviceCategory.TV_DISPLAY -> 0
                HandoffDeviceCategory.DESKTOP -> 1
                HandoffDeviceCategory.PHONE_TABLET -> 2
                else -> 3
            }
        } else {
            when (category) {
                HandoffDeviceCategory.SPEAKER_GROUP -> 0
                HandoffDeviceCategory.SPEAKER -> 1
                HandoffDeviceCategory.TV_DISPLAY -> 2
                HandoffDeviceCategory.DESKTOP -> 3
                HandoffDeviceCategory.PHONE_TABLET -> 4
            }
        }
}
