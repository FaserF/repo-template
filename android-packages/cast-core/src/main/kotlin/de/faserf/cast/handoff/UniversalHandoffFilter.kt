package de.faserf.cast.handoff

/**
 * Strict capability filter, deduplication, and deterministic ranking for cross-device handoff targets.
 * - [HandoffContentKind.MUSIC_AUDIO]: includes audio speakers, speaker groups, TVs, phones, desktops.
 * - Video kinds ([HandoffContentKind.requiresVideo]): video-capable receivers ONLY.
 * - Kinds with `!supportsCastWebFallback`: excludes Cast-only third-party protocols.
 */
object UniversalHandoffFilter {
    private val IPV4_REGEX = Regex(
        """^((25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)$""",
    )
    private val CAST_ONLY_PROTOCOLS = setOf(
        HandoffProtocol.GOOGLE_CAST,
        HandoffProtocol.MATTER_CASTING,
        HandoffProtocol.AIRPLAY_2,
        HandoffProtocol.DLNA_UPNP,
    )
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

    fun filterForContent(
        kind: HandoffContentKind,
        targets: Collection<HandoffTarget>,
        localDeviceId: String? = null,
    ): List<HandoffTarget> {
        val seenIds = LinkedHashSet<String>()
        return targets
            .asSequence()
            .filter { target ->
                isEligible(target, kind, localDeviceId) && seenIds.add(target.id)
            }
            .sortedWith(
                compareByDescending<HandoffTarget> { it.isActiveOutput }
                    .thenByDescending { it.isPaired }
                    .thenByDescending { it.isOnline }
                    .thenBy { it.protocol.priority }
                    .thenBy { categoryRank(it.category, kind) }
                    .thenBy { it.name.lowercase() },
            )
            .toList()
    }

    /**
     * Filters compatible targets, merges endpoints representing the same physical device
     * (matching IPv4 host or normalized device name), and orders routes and groups by
     * `FASERF_PEER > SERVER_RELAY > GOOGLE_CAST > MATTER_CASTING > AIRPLAY_2 > DLNA_UPNP > HOME_ASSISTANT`.
     */
    fun deduplicateAndRank(
        kind: HandoffContentKind,
        targets: Collection<HandoffTarget>,
        localDeviceId: String? = null,
    ): List<HandoffDeviceGroup> {
        val compatible = filterForContent(kind, targets, localDeviceId)
        if (compatible.isEmpty()) return emptyList()

        // Union-Find so targets sharing either IPv4 host OR normalized name merge transitively.
        val parent = IntArray(compatible.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        val byHost = HashMap<String, Int>()
        val byName = HashMap<String, Int>()
        compatible.forEachIndexed { idx, target ->
            val ipv4 = normalizedIpv4(target.host)
            if (ipv4 != null) {
                val existing = byHost.putIfAbsent(ipv4, idx)
                if (existing != null) union(existing, idx)
            }
            val normName = normalizeName(target.name)
            if (normName.isNotEmpty()) {
                val existing = byName.putIfAbsent(normName, idx)
                if (existing != null) union(existing, idx)
            }
        }

        val clusters = LinkedHashMap<Int, MutableList<HandoffTarget>>()
        compatible.forEachIndexed { idx, target ->
            clusters.getOrPut(find(idx)) { mutableListOf() }.add(target)
        }

        return clusters.values
            .map { cluster -> buildDeviceGroup(cluster, kind) }
            .sortedWith(
                compareByDescending<HandoffDeviceGroup> { it.isActiveOutput }
                    .thenByDescending { it.isPaired }
                    .thenByDescending { it.isOnline }
                    .thenBy { it.primaryRoute.protocol.priority }
                    .thenBy { categoryRank(it.category, kind) }
                    .thenBy { it.name.lowercase() },
            )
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

    private fun isEligible(
        target: HandoffTarget,
        kind: HandoffContentKind,
        localDeviceId: String?,
    ): Boolean {
        if (target.id.isBlank() || target.name.isBlank()) return false
        if (!localDeviceId.isNullOrBlank() && target.id.equals(localDeviceId, ignoreCase = true)) {
            return false
        }
        if (kind.requiresVideo && !target.supportsVideo) return false
        if (!kind.requiresVideo && !(target.supportsAudio || target.supportsVideo)) return false
        if (!kind.supportsCastWebFallback && target.protocol in CAST_ONLY_PROTOCOLS) return false
        return true
    }

    private fun buildDeviceGroup(
        cluster: List<HandoffTarget>,
        kind: HandoffContentKind,
    ): HandoffDeviceGroup {
        val sortedTargets = cluster.sortedWith(
            compareBy<HandoffTarget> { it.protocol.priority }
                .thenByDescending { it.isActiveOutput }
                .thenByDescending { it.isPaired }
                .thenByDescending { it.isOnline },
        )
        val routes = sortedTargets.map { target ->
            HandoffTargetRoute(
                targetId = target.id,
                protocol = target.protocol,
                host = target.host,
                port = target.port,
                haEntityId = target.haEntityId,
                supportsAudio = target.supportsAudio,
                supportsVideo = target.supportsVideo,
                isPaired = target.isPaired,
                isActiveOutput = target.isActiveOutput,
                isOnline = target.isOnline,
                rawTarget = target,
            )
        }
        val primary = routes.first()
        val primaryTarget = sortedTargets.first()
        val host = sortedTargets.firstNotNullOfOrNull { normalizedIpv4(it.host) }
            ?: sortedTargets.firstNotNullOfOrNull { it.host?.trim()?.takeIf(String::isNotEmpty) }
        val roomName = sortedTargets.firstNotNullOfOrNull { it.roomName?.trim()?.takeIf(String::isNotEmpty) }
        val modelName = sortedTargets.firstNotNullOfOrNull { it.modelName?.trim()?.takeIf(String::isNotEmpty) }
        val normName = normalizeName(primaryTarget.name)
        val groupId = when {
            host != null -> "host:$host"
            normName.isNotEmpty() -> "name:$normName"
            else -> primaryTarget.id
        }
        val bestCategory = sortedTargets
            .minBy { categoryRank(it.category, kind) }
            .category

        return HandoffDeviceGroup(
            groupId = groupId,
            name = primaryTarget.name,
            category = bestCategory,
            roomName = roomName,
            host = host,
            modelName = modelName,
            primaryRoute = primary,
            routes = routes,
            supportsAudio = sortedTargets.any { it.supportsAudio },
            supportsVideo = sortedTargets.any { it.supportsVideo },
            isOnline = sortedTargets.any { it.isOnline },
            isActiveOutput = sortedTargets.any { it.isActiveOutput },
            isPaired = sortedTargets.any { it.isPaired },
        )
    }

    private fun normalizedIpv4(host: String?): String? {
        val candidate = host?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return candidate.takeIf { IPV4_REGEX.matches(it) }
    }

    private fun normalizeName(name: String): String =
        name.trim().lowercase().replace(NON_ALNUM_REGEX, " ").trim()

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
