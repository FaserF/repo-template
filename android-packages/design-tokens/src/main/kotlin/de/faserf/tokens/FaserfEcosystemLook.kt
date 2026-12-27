// SPDX-License-Identifier: MIT
package de.faserf.tokens

import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.CRC32
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Unified visual look presets shared across Android TV, Android Phone, JVM Desktop, and Web.
 */
enum class FaserfEcosystemLook(
    val wireId: String,
    val displayName: String,
    val supportsLiveBlur: Boolean,
    val usesAmbientMesh: Boolean,
    val isOledPure: Boolean,
    val defaultTintAlpha: Float,
) {
    LIQUID_GLASS(
        wireId = "liquid_glass",
        displayName = "Standard",
        supportsLiveBlur = true,
        usesAmbientMesh = false,
        isOledPure = false,
        defaultTintAlpha = 0.56f,
    ),
    IMMERSIVE_MESH(
        wireId = "immersive_mesh",
        displayName = "Tinted",
        supportsLiveBlur = true,
        usesAmbientMesh = false,
        isOledPure = false,
        defaultTintAlpha = 0.62f,
    ),
    OLED_BLACKOUT(
        wireId = "oled_blackout",
        displayName = "Pure Black (OLED)",
        supportsLiveBlur = false,
        usesAmbientMesh = false,
        isOledPure = true,
        defaultTintAlpha = 1.0f,
    ),
    CLASSIC_EXPRESSIVE(
        wireId = "classic_expressive",
        displayName = "Solid",
        supportsLiveBlur = false,
        usesAmbientMesh = false,
        isOledPure = false,
        defaultTintAlpha = 0.94f,
    ),
    ;

    companion object {
        fun fromWire(raw: String?): FaserfEcosystemLook {
            val normalized = raw?.trim()?.lowercase()?.replace('-', '_').orEmpty()
            return when (normalized) {
                "liquid_glass", "liquid", "glass", "frosted", "standard" -> LIQUID_GLASS
                "immersive_mesh", "mesh", "ambient_mesh", "immersive", "tinted" -> IMMERSIVE_MESH
                "oled_blackout", "oled", "blackout", "true_black", "pure_black_oled" -> OLED_BLACKOUT
                "classic_expressive", "classic", "expressive", "solid" -> CLASSIC_EXPRESSIVE
                else -> LIQUID_GLASS
            }
        }
    }
}

/** ARGB palette for a single color scheme inside a `theme.json` document. */
data class FaserfLookColorScheme(
    val name: String,
    val background: Long,
    val surface: Long,
    val surfaceElevated: Long,
    val text: Long,
    val textMuted: Long,
    val accent: Long,
    val onAccent: Long,
    val border: Long,
)

/** Parsed multi-scheme `theme.json` look definition. */
data class FaserfLookThemeDocument(
    val look: FaserfEcosystemLook,
    val label: String,
    val accentArgb: Long,
    val dark: FaserfLookColorScheme,
    val light: FaserfLookColorScheme,
    val oled: FaserfLookColorScheme,
    val spatialDepth: SpatialDepthMode = SpatialDepthMode.SUBTLE,
) {
    fun schemeFor(isDark: Boolean, isOled: Boolean): FaserfLookColorScheme = when {
        isOled -> oled
        isDark -> dark
        else -> light
    }
}

/** Shareable compact look configuration serialized as `FSL1-<base64url>`. */
data class FaserfLookShareSpec(
    val look: FaserfEcosystemLook,
    val accentArgb: Long,
    val spatialDepth: SpatialDepthMode = SpatialDepthMode.SUBTLE,
    val label: String = "",
)

/** Single WCAG contrast validation failure for a foreground/background token pair. */
data class FaserfContrastIssue(
    val schemeName: String,
    val pairName: String,
    val ratio: Double,
    val requiredRatio: Double,
)

/** Pure-JVM WCAG 2.1 luminance and contrast ratio verifier. */
object FaserfContrastChecker {
    const val MIN_NORMAL_TEXT_RATIO: Double = 4.5
    const val MIN_LARGE_TEXT_RATIO: Double = 3.0

    fun relativeLuminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val srgb = ((argb shr shift) and 0xFFL).toDouble() / 255.0
            return if (srgb <= 0.03928) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    fun contrastRatio(fgArgb: Long, bgArgb: Long): Double {
        val l1 = relativeLuminance(fgArgb)
        val l2 = relativeLuminance(bgArgb)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun hasAccessibleContrast(
        fgArgb: Long,
        bgArgb: Long,
        minRatio: Double = MIN_NORMAL_TEXT_RATIO,
    ): Boolean = contrastRatio(fgArgb, bgArgb) >= minRatio

    fun validateScheme(
        scheme: FaserfLookColorScheme,
        minRatio: Double = MIN_NORMAL_TEXT_RATIO,
    ): List<FaserfContrastIssue> {
        val checks = listOf(
            "text/background" to (scheme.text to scheme.background),
            "text/surface" to (scheme.text to scheme.surface),
            "textMuted/background" to (scheme.textMuted to scheme.background),
            "textMuted/surface" to (scheme.textMuted to scheme.surface),
            "onAccent/accent" to (scheme.onAccent to scheme.accent),
        )
        return checks.mapNotNull { (pair, colors) ->
            val ratio = contrastRatio(colors.first, colors.second)
            if (ratio < minRatio) {
                FaserfContrastIssue(scheme.name, pair, ratio, minRatio)
            } else {
                null
            }
        }
    }

    fun validateDocument(
        doc: FaserfLookThemeDocument,
        minRatio: Double = MIN_NORMAL_TEXT_RATIO,
    ): List<FaserfContrastIssue> =
        validateScheme(doc.dark, minRatio) +
            validateScheme(doc.light, minRatio) +
            validateScheme(doc.oled, minRatio)

    /** Picks either near-black or near-white foreground guaranteeing maximal contrast against [bgArgb]. */
    fun bestForegroundFor(bgArgb: Long): Long {
        val darkFg = 0xFF09090BL
        val lightFg = 0xFFFAFAFAL
        return if (contrastRatio(lightFg, bgArgb) >= contrastRatio(darkFg, bgArgb)) lightFg else darkFg
    }

    /** Adjusts foreground luminance toward black or white until [minRatio] is satisfied. */
    fun ensureContrast(
        fgArgb: Long,
        bgArgb: Long,
        minRatio: Double = MIN_NORMAL_TEXT_RATIO,
    ): Long {
        if (contrastRatio(fgArgb, bgArgb) >= minRatio) return fgArgb
        val targetLight = contrastRatio(0xFFFFFFFFL, bgArgb) >= contrastRatio(0xFF000000L, bgArgb)
        val r0 = ((fgArgb shr 16) and 0xFFL).toDouble()
        val g0 = ((fgArgb shr 8) and 0xFFL).toDouble()
        val b0 = (fgArgb and 0xFFL).toDouble()
        val t = if (targetLight) 255.0 else 0.0
        for (step in 1..20) {
            val frac = step / 20.0
            val r = (r0 + (t - r0) * frac).roundToInt().coerceIn(0, 255)
            val g = (g0 + (t - g0) * frac).roundToInt().coerceIn(0, 255)
            val b = (b0 + (t - b0) * frac).roundToInt().coerceIn(0, 255)
            val candidate = 0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
            if (contrastRatio(candidate, bgArgb) >= minRatio) return candidate
        }
        return if (targetLight) 0xFFFAFAFAL else 0xFF09090BL
    }
}

/**
 * Dependency-free parser for multi-scheme `theme.json` documents.
 * Supports `{ "look", "label", "accent", "spatialDepth", "schemes": { "dark", "light", "oled" } }`.
 */
object FaserfLookThemeParser {
    fun parseHexArgb(raw: String?, fallback: Long): Long {
        val cleaned = raw?.trim()?.removePrefix("#")?.removePrefix("0x")?.removePrefix("0X").orEmpty()
        return when (cleaned.length) {
            6 -> cleaned.toLongOrNull(16)?.let { 0xFF000000L or it } ?: fallback
            8 -> cleaned.toLongOrNull(16) ?: fallback
            else -> fallback
        }
    }

    fun formatHexRgb(argb: Long): String =
        "#%06X".format(argb and 0x00FFFFFFL)

    fun defaultScheme(name: String, isDark: Boolean, isOled: Boolean, accentArgb: Long): FaserfLookColorScheme {
        val safeOnAccent = FaserfContrastChecker.bestForegroundFor(accentArgb)
        return when {
            isOled -> FaserfLookColorScheme(
                name = name,
                background = FaserfOledColors.Bg,
                surface = FaserfOledColors.Surface,
                surfaceElevated = FaserfOledColors.Surface2,
                text = FaserfOledColors.Text,
                textMuted = FaserfOledColors.TextMuted,
                accent = accentArgb,
                onAccent = safeOnAccent,
                border = FaserfOledColors.Border,
            )
            isDark -> FaserfLookColorScheme(
                name = name,
                background = FaserfDarkColors.Bg,
                surface = FaserfDarkColors.Surface,
                surfaceElevated = FaserfDarkColors.Surface2,
                text = FaserfDarkColors.Text,
                textMuted = FaserfDarkColors.TextMuted,
                accent = accentArgb,
                onAccent = safeOnAccent,
                border = FaserfDarkColors.Border,
            )
            else -> FaserfLookColorScheme(
                name = name,
                background = FaserfLightColors.Bg,
                surface = FaserfLightColors.Surface,
                surfaceElevated = FaserfLightColors.Surface2,
                text = FaserfLightColors.Text,
                textMuted = FaserfLightColors.TextMuted,
                accent = accentArgb,
                onAccent = safeOnAccent,
                border = FaserfLightColors.Border,
            )
        }
    }

    fun parse(json: String): Result<FaserfLookThemeDocument> = runCatching {
        val root = MiniJsonObjectParser(json).parseObject()
        val look = FaserfEcosystemLook.fromWire(root["look"] as? String)
        val label = (root["label"] as? String)?.trim().orEmpty().ifBlank { look.displayName }
        val accentArgb = parseHexArgb(root["accent"] as? String, FaserfEcoAccents.App.accent)
        val spatialDepth = SpatialDepthMode.fromWire(root["spatialDepth"] as? String)
        @Suppress("UNCHECKED_CAST")
        val schemes = root["schemes"] as? Map<String, Any?> ?: emptyMap()
        val dark = parseScheme("dark", schemes["dark"], isDark = true, isOled = false, accentArgb = accentArgb)
        val light = parseScheme("light", schemes["light"], isDark = false, isOled = false, accentArgb = accentArgb)
        val oled = parseScheme("oled", schemes["oled"], isDark = true, isOled = true, accentArgb = accentArgb)
        FaserfLookThemeDocument(
            look = look,
            label = label,
            accentArgb = accentArgb,
            dark = dark,
            light = light,
            oled = oled,
            spatialDepth = spatialDepth,
        )
    }

    private fun parseScheme(
        name: String,
        raw: Any?,
        isDark: Boolean,
        isOled: Boolean,
        accentArgb: Long,
    ): FaserfLookColorScheme {
        val fallback = defaultScheme(name, isDark, isOled, accentArgb)
        @Suppress("UNCHECKED_CAST")
        val map = raw as? Map<String, Any?> ?: return fallback
        val bg = parseHexArgb(map["background"] as? String, fallback.background)
        val surface = parseHexArgb(map["surface"] as? String, fallback.surface)
        val surfaceElevated = parseHexArgb(map["surfaceElevated"] as? String, fallback.surfaceElevated)
        val accent = parseHexArgb(map["accent"] as? String, fallback.accent)
        val text = FaserfContrastChecker.ensureContrast(
            FaserfContrastChecker.ensureContrast(parseHexArgb(map["text"] as? String, fallback.text), bg),
            surface,
        )
        val textMuted = FaserfContrastChecker.ensureContrast(
            FaserfContrastChecker.ensureContrast(parseHexArgb(map["textMuted"] as? String, fallback.textMuted), surface),
            bg,
        )
        val onAccent = FaserfContrastChecker.ensureContrast(
            parseHexArgb(map["onAccent"] as? String, FaserfContrastChecker.bestForegroundFor(accent)),
            accent,
        )
        val border = parseHexArgb(map["border"] as? String, fallback.border)
        return FaserfLookColorScheme(
            name = name,
            background = bg,
            surface = surface,
            surfaceElevated = surfaceElevated,
            text = text,
            textMuted = textMuted,
            accent = accent,
            onAccent = onAccent,
            border = border,
        )
    }

    private class MiniJsonObjectParser(private val src: String) {
        private var pos = 0

        fun parseObject(): Map<String, Any?> {
            skipWs()
            require(pos < src.length && src[pos] == '{') { "Expected JSON object" }
            pos++
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWs()
                val key = parseString()
                skipWs()
                require(pos < src.length && src[pos] == ':') { "Expected ':' after key '$key'" }
                pos++
                skipWs()
                map[key] = parseValue()
                skipWs()
                when {
                    pos < src.length && src[pos] == ',' -> pos++
                    pos < src.length && src[pos] == '}' -> {
                        pos++
                        return map
                    }
                    else -> error("Expected ',' or '}' at position $pos")
                }
            }
            error("Unterminated JSON object")
        }

        private fun parseValue(): Any? {
            skipWs()
            require(pos < src.length) { "Unexpected end of JSON" }
            return when (src[pos]) {
                '{' -> parseObject()
                '"' -> parseString()
                't' -> consumeLiteral("true", true)
                'f' -> consumeLiteral("false", false)
                'n' -> consumeLiteral("null", null)
                else -> parseNumber()
            }
        }

        private fun parseString(): String {
            require(pos < src.length && src[pos] == '"') { "Expected string at $pos" }
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    require(pos < src.length) { "Unterminated escape" }
                    val esc = src[pos++]
                    sb.append(
                        when (esc) {
                            '"', '\\', '/' -> esc
                            'b' -> '\b'
                            'f' -> '\u000C'
                            'n' -> '\n'
                            'r' -> '\r'
                            't' -> '\t'
                            'u' -> {
                                require(pos + 4 <= src.length) { "Invalid unicode escape" }
                                val code = src.substring(pos, pos + 4).toInt(16)
                                pos += 4
                                code.toChar()
                            }
                            else -> esc
                        },
                    )
                } else {
                    sb.append(ch)
                }
            }
            error("Unterminated string")
        }

        private fun consumeLiteral(lit: String, value: Any?): Any? {
            require(src.startsWith(lit, pos)) { "Expected $lit at $pos" }
            pos += lit.length
            return value
        }

        private fun parseNumber(): Double {
            val start = pos
            while (pos < src.length && src[pos] in "-+0123456789.eE") pos++
            return src.substring(start, pos).toDouble()
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }
}

/**
 * Compact URL-safe `FSL1-<base64url>` shareable look code codec with CRC32 integrity check.
 */
object FaserfLookShareCode {
    const val PREFIX: String = "FSL1-"
    private const val MAX_LABEL_LEN = 32

    fun encode(spec: FaserfLookShareSpec): String {
        val safeLabel = spec.label.trim().replace("|", " ").take(MAX_LABEL_LEN)
        val hex = "%06X".format(spec.accentArgb and 0x00FFFFFFL)
        val depthWire = spec.spatialDepth.name.lowercase()
        val payload = "${spec.look.wireId}|$hex|$depthWire|$safeLabel"
        val crc = crc32Hex(payload)
        val full = "$payload|$crc"
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(full.toByteArray(StandardCharsets.UTF_8))
        return "$PREFIX$encoded"
    }

    fun decode(rawCode: String?): Result<FaserfLookShareSpec> = runCatching {
        val trimmed = rawCode?.trim().orEmpty()
        require(trimmed.startsWith(PREFIX)) { "Look code must start with $PREFIX" }
        val encoded = trimmed.removePrefix(PREFIX)
        require(encoded.isNotEmpty() && encoded.length <= 256) { "Invalid look code length" }
        val decoded = String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8)
        val parts = decoded.split('|')
        require(parts.size == 5) { "Malformed look code payload" }
        val (lookWire, accentHex, depthWire, label, expectedCrc) = parts
        val payload = "$lookWire|$accentHex|$depthWire|$label"
        require(crc32Hex(payload).equals(expectedCrc, ignoreCase = true)) { "Look code checksum mismatch" }
        require(accentHex.length == 6 && accentHex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            "Invalid accent hex"
        }
        val accentArgb = 0xFF000000L or accentHex.toLong(16)
        val look = FaserfEcosystemLook.entries.firstOrNull { it.wireId == lookWire }
            ?: error("Unknown look id: $lookWire")
        val depth = SpatialDepthMode.fromWire(depthWire)
        FaserfLookShareSpec(
            look = look,
            accentArgb = accentArgb,
            spatialDepth = depth,
            label = label.take(MAX_LABEL_LEN),
        )
    }

    private fun crc32Hex(text: String): String {
        val crc = CRC32()
        crc.update(text.toByteArray(StandardCharsets.UTF_8))
        return "%08X".format(abs(crc.value))
    }
}
