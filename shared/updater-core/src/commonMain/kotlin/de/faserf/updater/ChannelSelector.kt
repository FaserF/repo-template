package de.faserf.updater

object ChannelSelector {
    private val DEV_TAG = Regex("""(^|[-.])dev([-.]|\d|$)""", RegexOption.IGNORE_CASE)
    private val BETA_TAG = Regex("""-(alpha|a|beta|b|rc)([-.]?\d+)?""", RegexOption.IGNORE_CASE)

    fun classify(release: ReleaseInfo): UpdateChannel {
        val norm = VersionPrecedence.normalize(release.tagName)
        return when {
            VersionPrecedence.isDevSha(norm) || DEV_TAG.containsMatchIn(norm) -> UpdateChannel.DEV
            release.prerelease || BETA_TAG.containsMatchIn(norm) -> UpdateChannel.BETA
            else -> UpdateChannel.STABLE
        }
    }

    fun allows(channel: UpdateChannel, releaseChannel: UpdateChannel): Boolean = when (channel) {
        UpdateChannel.DEV -> true
        UpdateChannel.BETA -> releaseChannel == UpdateChannel.STABLE || releaseChannel == UpdateChannel.BETA
        UpdateChannel.STABLE -> releaseChannel == UpdateChannel.STABLE
    }

    data class Selection(
        val target: ReleaseInfo?,
        val between: List<ReleaseInfo>,
        val skippedVersion: String?,
    )

    fun selectCandidate(
        releases: List<ReleaseInfo>,
        channel: UpdateChannel = UpdateChannel.STABLE,
        installedVersion: String = "",
        installedPublished: String? = null,
        requireAsset: Boolean = false,
        skipVersion: String? = null,
    ): Selection {
        val eligible = releases.filter { rel ->
            if (rel.draft || VersionPrecedence.isMutableTag(rel.tagName)) return@filter false
            if (!allows(channel, classify(rel))) return@filter false
            if (requireAsset && rel.assets.isEmpty()) return@filter false
            if (installedVersion.isNotBlank()) {
                val cmp = VersionPrecedence.compare(rel.tagName, installedVersion, rel.publishedAt, installedPublished)
                if (cmp == null || cmp <= 0) return@filter false
            }
            true
        }.sortedWith { a, b ->
            val cmp = VersionPrecedence.compare(b.tagName, a.tagName, b.publishedAt, a.publishedAt)
            if (cmp != null && cmp != 0) cmp else b.publishedAt.compareTo(a.publishedAt)
        }
        if (eligible.isEmpty()) return Selection(null, emptyList(), null)
        val target = eligible.first()
        if (!skipVersion.isNullOrBlank()) {
            val ns = VersionPrecedence.normalize(skipVersion).lowercase()
            val nt = VersionPrecedence.normalize(target.tagName).lowercase()
            if (ns == nt || VersionPrecedence.compare(target.tagName, skipVersion) == 0) {
                return Selection(null, emptyList(), target.tagName)
            }
        }
        return Selection(target, eligible, null)
    }
}
