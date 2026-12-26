// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Canonical encoder/decoder, deterministic SHA-256 calculator, section filter,
 * and legacy `flick.backup` v1 migrator for `faserf.launcher.config` v2 documents.
 */
object LauncherConfigCodec {
    private val SAFE_DEVICE_ID = Regex("^[a-zA-Z0-9._-]{1,64}$")
    private val SHA256_HEX = Regex("^[a-f0-9]{64}$")

    fun create(
        platform: ConfigPlatform,
        deviceId: String,
        deviceName: String,
        appVersion: String,
        sections: JSONObject,
        assets: List<String> = emptyList(),
        notices: List<String> = emptyList(),
        includePlaintextSecrets: Boolean = false,
        secretsPassphrase: String? = null,
        exportedAtEpochMs: Long = System.currentTimeMillis(),
        includedSections: Set<ConfigSection> = ConfigSection.ALL,
        legacyMigratedFrom: String = "",
    ): LauncherConfigDocument {
        val safeDev = sanitizeDeviceId(deviceId)
        val cleanSections: JSONObject
        val extractedSecrets: JSONObject
        if (includePlaintextSecrets) {
            cleanSections = JSONObject(sections.toString())
            extractedSecrets = JSONObject()
        } else {
            val pair = SecretCrypto.extractAndScrub(sections)
            cleanSections = pair.first
            extractedSecrets = pair.second
        }
        val encEnvelope = if (!secretsPassphrase.isNullOrBlank() && extractedSecrets.length() > 0) {
            SecretCrypto.encryptSecrets(extractedSecrets, secretsPassphrase)
        } else {
            null
        }
        val cleanAssets = assets.map { it.trim().lowercase() }.filter(SHA256_HEX::matches).distinct().sorted()
        val digest = canonicalSha256(platform, cleanSections, cleanAssets)
        val meta = LauncherConfigMeta(
            format = LauncherConfigMeta.FORMAT_V2,
            schemaVersion = LauncherConfigMeta.SCHEMA_VERSION_V2,
            exportedAtEpochMs = exportedAtEpochMs,
            appVersion = appVersion.take(64),
            deviceId = safeDev,
            deviceName = deviceName.take(120),
            platform = platform,
            contentSha256 = digest,
            redactedSecrets = !includePlaintextSecrets,
            includedSections = includedSections,
            legacyMigratedFrom = legacyMigratedFrom,
        )
        return LauncherConfigDocument(
            meta = meta,
            sections = cleanSections,
            secretsEnc = encEnvelope,
            secrets = if (includePlaintextSecrets && extractedSecrets.length() > 0) extractedSecrets else null,
            assets = cleanAssets,
            notices = notices.map { it.take(240) }.take(50),
        )
    }

    fun encode(doc: LauncherConfigDocument, pretty: Boolean = false): String {
        val metaObj = JSONObject()
            .put("format", doc.meta.format)
            .put("schemaVersion", doc.meta.schemaVersion)
            .put("exportedAtEpochMs", doc.meta.exportedAtEpochMs)
            .put("appVersion", doc.meta.appVersion)
            .put("deviceId", doc.meta.deviceId)
            .put("deviceName", doc.meta.deviceName)
            .put("platform", doc.meta.platform.wire)
            .put("contentSha256", doc.meta.contentSha256.ifBlank {
                canonicalSha256(doc.meta.platform, doc.sections, doc.assets)
            })
            .put("redactedSecrets", doc.meta.redactedSecrets)
            .put("includedSections", JSONArray(doc.meta.includedSections.map { it.wire }.sorted()))
        if (doc.meta.legacyMigratedFrom.isNotBlank()) {
            metaObj.put("legacyMigratedFrom", doc.meta.legacyMigratedFrom)
        }
        val root = JSONObject()
            .put("meta", metaObj)
            .put("sections", doc.sections)
            .put("assets", JSONArray(doc.assets.sorted()))
            .put("notices", JSONArray(doc.notices))
        doc.secretsEnc?.let { root.put("secretsEnc", it.toJson()) }
        doc.secrets?.let { root.put("secrets", it) }
        return if (pretty) root.toString(2) else root.toString()
    }

    fun decode(rawJson: String): LauncherConfigDocument {
        val root = JSONObject(rawJson)
        if (root.optString("format") == "flick.backup" && root.optInt("version") == 1) {
            return migrateLegacyFlickV1(root)
        }
        val metaObj = root.optJSONObject("meta") ?: error("Missing meta object")
        require(metaObj.optString("format") == LauncherConfigMeta.FORMAT_V2) {
            "Unsupported config format: ${metaObj.optString("format")}"
        }
        require(metaObj.optInt("schemaVersion") == LauncherConfigMeta.SCHEMA_VERSION_V2) {
            "Unsupported schema version: ${metaObj.optInt("schemaVersion")}"
        }
        val sections = root.optJSONObject("sections") ?: error("Missing sections object")
        val platform = ConfigPlatform.fromWire(metaObj.optString("platform"))
        val deviceId = sanitizeDeviceId(metaObj.optString("deviceId", "default"))
        val assets = parseStringList(root.optJSONArray("assets")).map { it.lowercase() }.distinct()
        require(assets.size <= 600 && assets.all(SHA256_HEX::matches)) { "Invalid asset SHA-256 list" }
        val notices = parseStringList(root.optJSONArray("notices"))
        val secArr = metaObj.optJSONArray("includedSections")
        val included = if (secArr != null && secArr.length() > 0) {
            ConfigSection.parseCsv(parseStringList(secArr).joinToString(","))
        } else {
            ConfigSection.ALL
        }
        val secretsEnc = root.optJSONObject("secretsEnc")?.let(EncryptedSecretsEnvelope::fromJson)
        val secrets = root.optJSONObject("secrets")
        val meta = LauncherConfigMeta(
            format = LauncherConfigMeta.FORMAT_V2,
            schemaVersion = LauncherConfigMeta.SCHEMA_VERSION_V2,
            exportedAtEpochMs = metaObj.optLong("exportedAtEpochMs", 0L),
            appVersion = metaObj.optString("appVersion"),
            deviceId = deviceId,
            deviceName = metaObj.optString("deviceName"),
            platform = platform,
            contentSha256 = metaObj.optString("contentSha256").ifBlank {
                canonicalSha256(platform, sections, assets)
            },
            redactedSecrets = metaObj.optBoolean("redactedSecrets", true),
            includedSections = included,
            legacyMigratedFrom = metaObj.optString("legacyMigratedFrom"),
        )
        return LauncherConfigDocument(meta, sections, secretsEnc, secrets, assets, notices)
    }

    /** Adapts legacy `flick.backup` v1 manifest JSON into the canonical v2 schema. */
    fun migrateLegacyFlickV1(legacy: JSONObject): LauncherConfigDocument {
        val tv = JSONObject()
        legacy.optJSONObject("settings")?.let { tv.put("launcherSettings", it) }
        val common = JSONObject()
        legacy.optJSONObject("wallpaper")?.let { common.put("wallpaper", it) }
        val sections = JSONObject().put("common", common).put("tv", tv)
        val assets = parseStringList(legacy.optJSONArray("assets")).map { it.lowercase() }
        val notices = parseStringList(legacy.optJSONArray("notices"))
        return create(
            platform = ConfigPlatform.ANDROID_TV,
            deviceId = "legacy-tv",
            deviceName = "Legacy Backup",
            appVersion = "1",
            sections = sections,
            assets = assets,
            notices = notices,
            exportedAtEpochMs = 0L,
            legacyMigratedFrom = "flick.backup.v1",
        )
    }

    /** Filters a document's sections down to the requested subset for selective import/export. */
    fun filterSections(doc: LauncherConfigDocument, selected: Set<ConfigSection>): JSONObject {
        if (selected.containsAll(ConfigSection.ALL)) return JSONObject(doc.sections.toString())
        val out = JSONObject()
        val srcCommon = doc.sections.optJSONObject("common")
        val dstCommon = JSONObject()
        if (srcCommon != null) {
            if (ConfigSection.SERVICES in selected) copyKey(srcCommon, dstCommon, "ecosystem")
            if (ConfigSection.SETTINGS in selected) {
                copyKey(srcCommon, dstCommon, "materialYou")
                copyKey(srcCommon, dstCommon, "tuning")
                copyKey(srcCommon, dstCommon, "locale")
            }
            if (ConfigSection.WALLPAPER in selected) copyKey(srcCommon, dstCommon, "wallpaper")
        }
        if (dstCommon.length() > 0) out.put("common", dstCommon)

        val srcTv = doc.sections.optJSONObject("tv")
        if (srcTv != null) {
            val dstTv = JSONObject()
            if (ConfigSection.LAYOUT in selected) {
                copyKey(srcTv, dstTv, "homeChannels")
                copyKey(srcTv, dstTv, "smartWidgets")
            }
            if (ConfigSection.SETTINGS in selected) {
                copyKey(srcTv, dstTv, "launcherSettings")
                copyKey(srcTv, dstTv, "buttonMapper")
                copyKey(srcTv, dstTv, "notificationHider")
                copyKey(srcTv, dstTv, "eyeCare")
            }
            if (dstTv.length() > 0) out.put("tv", dstTv)
        }

        val srcPhone = doc.sections.optJSONObject("phone")
        if (srcPhone != null) {
            val dstPhone = JSONObject()
            if (ConfigSection.LAYOUT in selected) {
                copyKey(srcPhone, dstPhone, "workspace")
                copyKey(srcPhone, dstPhone, "smartWidgets")
                copyKey(srcPhone, dstPhone, "discover")
                copyKey(srcPhone, dstPhone, "smartSpace")
                copyKey(srcPhone, dstPhone, "aliases")
            }
            if (ConfigSection.SETTINGS in selected) {
                copyKey(srcPhone, dstPhone, "phonePrefs")
                copyKey(srcPhone, dstPhone, "privateDns")
                copyKey(srcPhone, dstPhone, "eyeCare")
                copyKey(srcPhone, dstPhone, "handoffRoomRules")
                copyKey(srcPhone, dstPhone, "clipboardPrefs")
            }
            if (ConfigSection.SERVICES in selected) {
                copyKey(srcPhone, dstPhone, "pcRemoteHosts")
            }
            if (dstPhone.length() > 0) out.put("phone", dstPhone)
        }

        val srcDesktop = doc.sections.optJSONObject("desktop")
        if (srcDesktop != null) {
            val dstDesktop = JSONObject()
            if (ConfigSection.SETTINGS in selected) {
                copyKey(srcDesktop, dstDesktop, "preferences")
                copyKey(srcDesktop, dstDesktop, "trackMemory")
                copyKey(srcDesktop, dstDesktop, "materialYou")
            }
            if (ConfigSection.SERVICES in selected) copyKey(srcDesktop, dstDesktop, "vaultHosts")
            if (dstDesktop.length() > 0) out.put("desktop", dstDesktop)
        }

        val srcWeb = doc.sections.optJSONObject("web")
        if (srcWeb != null) {
            val dstWeb = JSONObject()
            if (ConfigSection.SETTINGS in selected) {
                listOf("theme", "spatialDepth", "language", "activePreset", "hideUnavailableFeatures", "autoBackupEnabled")
                    .forEach { copyKey(srcWeb, dstWeb, it) }
            }
            if (ConfigSection.LAYOUT in selected) copyKey(srcWeb, dstWeb, "pinnedNavRoutes")
            if (ConfigSection.SERVICES in selected) {
                copyKey(srcWeb, dstWeb, "featureOverrides")
                copyKey(srcWeb, dstWeb, "haExclusions")
            }
            if (dstWeb.length() > 0) out.put("web", dstWeb)
        }

        if (ConfigSection.PLUGINS in selected) copyKey(doc.sections, out, "plugins")
        return out
    }

    /** Deterministic SHA-256 over platform, sorted canonical sections JSON, and sorted asset IDs. */
    fun canonicalSha256(platform: ConfigPlatform, sections: JSONObject, assets: List<String>): String {
        val sb = StringBuilder()
        sb.append(platform.wire).append('|')
        appendCanonical(sb, sections)
        sb.append('|')
        sb.append(assets.map { it.lowercase() }.distinct().sorted().joinToString(","))
        val digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun appendCanonical(sb: StringBuilder, value: Any?) {
        when (value) {
            null, JSONObject.NULL -> sb.append("null")
            is JSONObject -> {
                sb.append('{')
                val sortedKeys = value.keys().asSequence().toList().sorted()
                sortedKeys.forEachIndexed { idx, k ->
                    if (idx > 0) sb.append(',')
                    sb.append(JSONObject.quote(k)).append(':')
                    appendCanonical(sb, value.opt(k))
                }
                sb.append('}')
            }
            is JSONArray -> {
                sb.append('[')
                for (i in 0 until value.length()) {
                    if (i > 0) sb.append(',')
                    appendCanonical(sb, value.opt(i))
                }
                sb.append(']')
            }
            is String -> sb.append(JSONObject.quote(value))
            else -> sb.append(value.toString())
        }
    }

    fun sanitizeDeviceId(raw: String): String {
        val clean = raw.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").take(64)
        return if (clean.isNotEmpty() && SAFE_DEVICE_ID.matches(clean)) clean else "default"
    }

    private fun copyKey(src: JSONObject, dst: JSONObject, key: String) {
        if (src.has(key) && !src.isNull(key)) dst.put(key, src.opt(key))
    }

    private fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
    }
}
