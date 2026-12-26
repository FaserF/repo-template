// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import org.json.JSONObject

enum class ConfigPlatform(val wire: String) {
    ANDROID_TV("android_tv"),
    ANDROID_PHONE("android_phone"),
    WINDOWS_DESKTOP("windows_desktop"),
    WEB_PWA("web_pwa"),
    ;

    companion object {
        fun fromWire(raw: String): ConfigPlatform =
            entries.firstOrNull { it.wire.equals(raw.trim(), ignoreCase = true) }
                ?: error("Unsupported config platform: $raw")
    }
}

enum class ConfigSection(val wire: String) {
    LAYOUT("layout"),
    SETTINGS("settings"),
    SERVICES("services"),
    PLUGINS("plugins"),
    WALLPAPER("wallpaper"),
    ;

    companion object {
        val ALL: Set<ConfigSection> = entries.toSet()

        fun parseCsv(raw: String?): Set<ConfigSection> {
            val clean = raw.orEmpty().trim()
            if (clean.isEmpty() || clean.equals("all", ignoreCase = true)) return ALL
            val out = linkedSetOf<ConfigSection>()
            for (token in clean.split(',')) {
                val t = token.trim().lowercase()
                if (t == "all") return ALL
                entries.firstOrNull { it.wire == t }?.let(out::add)
            }
            return out.ifEmpty { ALL }
        }
    }
}

enum class ImportMode(val wire: String) {
    REPLACE_SECTIONS("replace"),
    MERGE("merge"),
    ;

    companion object {
        fun fromWire(raw: String?): ImportMode = when (raw?.trim()?.lowercase()) {
            "merge" -> MERGE
            else -> REPLACE_SECTIONS
        }
    }
}

data class EncryptedSecretsEnvelope(
    val alg: String = ALG_AES_GCM,
    val kdf: String = KDF_PBKDF2,
    val iterations: Int = DEFAULT_ITERATIONS,
    val saltB64: String,
    val ivB64: String,
    val ciphertextB64: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("alg", alg)
        .put("kdf", kdf)
        .put("iterations", iterations)
        .put("saltB64", saltB64)
        .put("ivB64", ivB64)
        .put("ciphertextB64", ciphertextB64)

    companion object {
        const val ALG_AES_GCM = "AES-256-GCM"
        const val KDF_PBKDF2 = "PBKDF2-HMAC-SHA256"
        const val DEFAULT_ITERATIONS = 210_000

        fun fromJson(obj: JSONObject): EncryptedSecretsEnvelope {
            val alg = obj.optString("alg")
            val kdf = obj.optString("kdf")
            val iterations = obj.optInt("iterations", 0)
            require(alg == ALG_AES_GCM) { "Unsupported secrets encryption alg: $alg" }
            require(kdf == KDF_PBKDF2) { "Unsupported secrets KDF: $kdf" }
            require(iterations in 100_000..1_000_000) { "Invalid PBKDF2 iterations: $iterations" }
            val salt = obj.optString("saltB64")
            val iv = obj.optString("ivB64")
            val ct = obj.optString("ciphertextB64")
            require(salt.length >= 16 && iv.length >= 12 && ct.length >= 16) {
                "Incomplete encrypted secrets envelope"
            }
            return EncryptedSecretsEnvelope(alg, kdf, iterations, salt, iv, ct)
        }
    }
}

data class LauncherConfigMeta(
    val format: String = FORMAT_V2,
    val schemaVersion: Int = SCHEMA_VERSION_V2,
    val exportedAtEpochMs: Long = System.currentTimeMillis(),
    val appVersion: String = "",
    val deviceId: String = "default",
    val deviceName: String = "",
    val platform: ConfigPlatform,
    val contentSha256: String = "",
    val redactedSecrets: Boolean = true,
    val includedSections: Set<ConfigSection> = ConfigSection.ALL,
    val legacyMigratedFrom: String = "",
) {
    companion object {
        const val FORMAT_V2 = "faserf.launcher.config"
        const val SCHEMA_VERSION_V2 = 2
    }
}

data class LauncherConfigDocument(
    val meta: LauncherConfigMeta,
    val sections: JSONObject,
    val secretsEnc: EncryptedSecretsEnvelope? = null,
    val secrets: JSONObject? = null,
    val assets: List<String> = emptyList(),
    val notices: List<String> = emptyList(),
)

data class SectionDiffEntry(
    val section: ConfigSection,
    val summary: String,
    val changedKeys: Int,
)

data class ConfigDiffSummary(
    val platform: ConfigPlatform,
    val incomingDeviceId: String,
    val incomingAppVersion: String,
    val phonePages: Int,
    val phoneItems: Int,
    val smartWidgets: Int,
    val osWidgets: Int,
    val tvChannels: Int,
    val pluginCount: Int,
    val assetCount: Int,
    val hasEncryptedSecrets: Boolean,
    val hasPlaintextSecrets: Boolean,
    val sections: List<SectionDiffEntry>,
    val notices: List<String>,
)

data class RemoteBackupMeta(
    val backupId: String,
    val deviceId: String,
    val platform: String,
    val createdAt: Long,
    val lastCheckedAt: Long,
    val sizeBytes: Long,
    val sha256: String,
    val contentSha256: String,
    val format: String,
    val appVersion: String,
    val note: String,
    val auto: Boolean,
)

data class UploadBackupResult(
    val ok: Boolean,
    val unchanged: Boolean,
    val backup: RemoteBackupMeta,
)
