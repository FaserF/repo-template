// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.content.Context
import android.os.Build
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class DetectedEntityType {
    ADDRESS,
    PHONE,
    EMAIL,
    URL,
    DATE_TIME,
    TRACKING_NUMBER,
    FLIGHT_NUMBER,
    UNKNOWN,
}

data class DetectedSmartEntity(
    val type: DetectedEntityType,
    val label: String,
    val value: String,
)

/**
 * Zero-cloud-latency Android [TextClassificationManager] bridge extracting native smart actions
 * (addresses, phone numbers, URLs, emails, tracking/flight numbers, dates) from search queries.
 */
object PixelTextClassifierBridge {
    private val dhlRegex = Regex("""\b\d{12,20}\b""")
    private val upsRegex = Regex("""\b1Z[A-Z0-9]{16}\b""", RegexOption.IGNORE_CASE)
    private val flightRegex = Regex("""\b[A-Z]{2}\s?\d{2,4}\b""")

    suspend fun classify(context: Context, rawText: String): List<DetectedSmartEntity> = withContext(Dispatchers.Default) {
        val text = rawText.trim()
        if (text.length < 4) return@withContext emptyList()
        val out = mutableListOf<DetectedSmartEntity>()

        if (upsRegex.containsMatchIn(text) || (text.length in 12..20 && dhlRegex.matches(text))) {
            out += DetectedSmartEntity(DetectedEntityType.TRACKING_NUMBER, "Sendung verfolgen", text)
        }
        if (text.length in 4..8 && flightRegex.matches(text.uppercase())) {
            out += DetectedSmartEntity(DetectedEntityType.FLIGHT_NUMBER, "Flugstatus prüfen", text.uppercase())
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching {
                val tcm = context.getSystemService(TextClassificationManager::class.java) ?: return@runCatching
                val classifier = tcm.textClassifier
                val result = classifier.classifyText(text, 0, text.length, null)
                if (result.entityCount > 0) {
                    val entity = result.getEntity(0)
                    val mapped = mapEntityType(entity)
                    if (mapped != DetectedEntityType.UNKNOWN && out.none { it.type == mapped }) {
                        val actionLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            result.actions.firstOrNull()?.title?.toString()?.takeIf { it.isNotBlank() }
                        } else null
                        out += DetectedSmartEntity(
                            type = mapped,
                            label = actionLabel ?: defaultLabel(mapped),
                            value = text,
                        )
                    }
                }
            }
        }
        out
    }

    private fun mapEntityType(entity: String): DetectedEntityType = when (entity) {
        TextClassifier.TYPE_ADDRESS -> DetectedEntityType.ADDRESS
        TextClassifier.TYPE_PHONE -> DetectedEntityType.PHONE
        TextClassifier.TYPE_EMAIL -> DetectedEntityType.EMAIL
        TextClassifier.TYPE_URL -> DetectedEntityType.URL
        TextClassifier.TYPE_DATE, TextClassifier.TYPE_DATE_TIME -> DetectedEntityType.DATE_TIME
        TextClassifier.TYPE_FLIGHT_NUMBER -> DetectedEntityType.FLIGHT_NUMBER
        "tracking_number" -> DetectedEntityType.TRACKING_NUMBER
        else -> DetectedEntityType.UNKNOWN
    }

    private fun defaultLabel(type: DetectedEntityType): String = when (type) {
        DetectedEntityType.ADDRESS -> "In Maps öffnen"
        DetectedEntityType.PHONE -> "Anrufen"
        DetectedEntityType.EMAIL -> "E-Mail senden"
        DetectedEntityType.URL -> "Link öffnen"
        DetectedEntityType.DATE_TIME -> "Kalender"
        DetectedEntityType.TRACKING_NUMBER -> "Sendung verfolgen"
        DetectedEntityType.FLIGHT_NUMBER -> "Flugstatus"
        DetectedEntityType.UNKNOWN -> "Öffnen"
    }
}
