package de.faserf.updater

enum class UpdateChannel(val wire: String) {
    STABLE("stable"),
    BETA("beta"),
    DEV("dev");

    companion object {
        fun fromWire(value: String?): UpdateChannel =
            entries.firstOrNull { it.wire.equals(value, ignoreCase = true) } ?: STABLE
    }
}

enum class AutoUpdatePolicy(val wire: String) {
    AUTO_INSTALL("auto_install"),
    DOWNLOAD("download"),
    CHECK_ONLY("check_only"),
    OFF("off");

    fun downloadsOnLaunch(metered: Boolean, wifiOnly: Boolean): Boolean = when (this) {
        AUTO_INSTALL, DOWNLOAD -> !wifiOnly || !metered
        CHECK_ONLY, OFF -> false
    }

    companion object {
        fun fromWire(value: String?): AutoUpdatePolicy =
            entries.firstOrNull { it.wire.equals(value, ignoreCase = true) } ?: DOWNLOAD
    }
}

enum class UpdateSource(val wire: String) {
    API("api"), ATOM("atom"), RAW("raw"), CACHE("cache");
}

enum class InstallPhase {
    IDLE, CHECKING, AVAILABLE, DOWNLOADING, VERIFYING, INSTALLING, RESTART_REQUIRED, DONE, FAILED, ROLLED_BACK
}

data class ReleaseAsset(
    val name: String,
    val size: Long,
    val digest: String?,
    val browserDownloadUrl: String,
)

data class ReleaseInfo(
    val tagName: String,
    val name: String = tagName,
    val prerelease: Boolean = false,
    val draft: Boolean = false,
    val publishedAt: String = "",
    val htmlUrl: String = "",
    val body: String = "",
    val assets: List<ReleaseAsset> = emptyList(),
)

data class AssetSelection(
    val asset: ReleaseAsset?,
    val sha256: String?,
    val checksumUrl: String?,
)

data class ProgressEvent(
    val phase: InstallPhase,
    val pct: Int = 0,
    val bytesDownloaded: Long = 0,
    val bytesTotal: Long = 0,
    val bytesPerSecond: Double = 0.0,
    val message: String = "",
    val retryable: Boolean = false,
)

sealed class AppUpdateCheck {
    data class Available(
        val installedVersion: String,
        val target: ReleaseInfo,
        val between: List<ReleaseInfo>,
        val asset: ReleaseAsset?,
        val sha256: String?,
        val source: UpdateSource,
        val stale: Boolean,
        val checkedAtMs: Long,
    ) : AppUpdateCheck()

    data class UpToDate(
        val installedVersion: String,
        val source: UpdateSource,
        val stale: Boolean,
        val checkedAtMs: Long,
        val skippedVersion: String? = null,
    ) : AppUpdateCheck()

    data class Failed(
        val reason: String,
        val retryable: Boolean,
        val nextAllowedAtMs: Long,
        val lastKnown: ReleaseInfo? = null,
        val checkedAtMs: Long,
    ) : AppUpdateCheck()
}
