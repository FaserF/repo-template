// SPDX-License-Identifier: MIT
package de.faserf.googlehome

/**
 * Sealed hierarchy representing Google Home device traits and live state values.
 */
sealed class GoogleHomeTrait {
    abstract val traitName: String

    data class OnOff(val isOn: Boolean) : GoogleHomeTrait() {
        override val traitName: String = "on_off"
    }

    data class Brightness(val percent: Int) : GoogleHomeTrait() {
        override val traitName: String = "brightness"
    }

    data class ColorTemp(val kelvin: Int, val minKelvin: Int = 2000, val maxKelvin: Int = 6500) : GoogleHomeTrait() {
        override val traitName: String = "color_temp"
    }

    data class Thermostat(
        val currentCelsius: Double,
        val targetCelsius: Double,
        val mode: String = "heat",
        val humidityPercent: Int? = null,
    ) : GoogleHomeTrait() {
        override val traitName: String = "thermostat"
    }

    data class Lock(val isLocked: Boolean, val isJammed: Boolean = false) : GoogleHomeTrait() {
        override val traitName: String = "lock"
    }

    data class Camera(
        val isStreaming: Boolean = false,
        val isRecording: Boolean = false,
        val lastMotionMs: Long = 0L,
        val streamUrl: String? = null,
    ) : GoogleHomeTrait() {
        override val traitName: String = "camera"
    }

    data class Doorbell(val lastRingMs: Long = 0L, val chimeEnabled: Boolean = true) : GoogleHomeTrait() {
        override val traitName: String = "doorbell"
    }

    data class Media(
        val state: String = "idle",
        val volumePercent: Int = 50,
        val muted: Boolean = false,
        val title: String? = null,
    ) : GoogleHomeTrait() {
        override val traitName: String = "media"
    }

    data class Occupancy(val occupied: Boolean, val lastChangeMs: Long = 0L) : GoogleHomeTrait() {
        override val traitName: String = "occupancy"
    }
}

enum class GoogleHomeDeviceType(val wireName: String) {
    LIGHT("light"),
    SWITCH("switch"),
    PLUG("plug"),
    THERMOSTAT("thermostat"),
    LOCK("lock"),
    CAMERA("camera"),
    DOORBELL("doorbell"),
    SPEAKER("speaker"),
    TV("tv"),
    SENSOR("sensor"),
    OTHER("other"),
    ;

    companion object {
        fun fromWire(raw: String?): GoogleHomeDeviceType =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: OTHER
    }
}

data class GoogleHomeDevice(
    val id: String,
    val name: String,
    val roomId: String,
    val structureId: String,
    val type: GoogleHomeDeviceType,
    val traits: List<GoogleHomeTrait> = emptyList(),
    val isFavorite: Boolean = false,
    val isOnline: Boolean = true,
    val source: String = "sdk",
) {
    inline fun <reified T : GoogleHomeTrait> trait(): T? = traits.firstOrNull { it is T } as? T
    val isOn: Boolean get() = trait<GoogleHomeTrait.OnOff>()?.isOn == true
    val isLocked: Boolean? get() = trait<GoogleHomeTrait.Lock>()?.isLocked
}

data class GoogleHomeRoom(
    val id: String,
    val name: String,
    val structureId: String,
    val devices: List<GoogleHomeDevice> = emptyList(),
)

data class GoogleHomeStructure(
    val id: String,
    val name: String,
    val rooms: List<GoogleHomeRoom> = emptyList(),
) {
    fun allDevices(): List<GoogleHomeDevice> = rooms.flatMap { it.devices }
    fun favoriteDevices(): List<GoogleHomeDevice> = allDevices().filter { it.isFavorite }
}

data class GoogleHomeTrigger(
    val type: String,
    val description: String,
    val cronOrTime: String? = null,
    val deviceId: String? = null,
)

data class GoogleHomeActionSpec(
    val targetId: String,
    val targetName: String,
    val traitName: String,
    val command: String,
    val params: Map<String, String> = emptyMap(),
)

data class GoogleHomeAutomation(
    val id: String,
    val name: String,
    val structureId: String,
    val enabled: Boolean = true,
    val trigger: GoogleHomeTrigger,
    val actions: List<GoogleHomeActionSpec> = emptyList(),
    val lastRunMs: Long = 0L,
)

data class GoogleHomeAutomationDraft(
    val name: String,
    val originalPrompt: String,
    val locale: String = "en",
    val trigger: GoogleHomeTrigger,
    val actions: List<GoogleHomeActionSpec> = emptyList(),
    val warnings: List<String> = emptyList(),
    val confidence: Double = 0.0,
) {
    val isValid: Boolean get() = name.isNotBlank() && actions.isNotEmpty()
}

data class CameraEventEntry(
    val id: String,
    val deviceId: String,
    val deviceName: String,
    val eventType: String,
    val summary: String,
    val timestampMs: Long,
    val labels: List<String> = emptyList(),
    val thumbnailUrl: String? = null,
)

data class HomeBriefSummary(
    val headline: String,
    val highlights: List<String>,
    val activeLightsCount: Int,
    val unlockedLocksCount: Int,
    val recentEventsCount: Int,
    val generatedAtMs: Long,
    val locale: String = "en",
)

data class GoogleHomeCapabilities(
    val nativeSdkAvailable: Boolean = false,
    val relayConnected: Boolean = false,
    val haFallbackAvailable: Boolean = false,
    val matterCommissioningSupported: Boolean = false,
    val geminiVoiceEnabled: Boolean = true,
    val geminiAutomationsEnabled: Boolean = true,
    val cameraBriefEnabled: Boolean = true,
    val driverKind: String = "stub",
)

data class GoogleHomeCommand(
    val deviceId: String,
    val traitName: String,
    val command: String,
    val params: Map<String, String> = emptyMap(),
    val requestId: String = "",
)

data class GoogleHomeCommandResult(
    val success: Boolean,
    val message: String = "",
    val deviceId: String = "",
    val requestId: String = "",
)

data class GoogleHomeSnapshot(
    val structures: List<GoogleHomeStructure> = emptyList(),
    val automations: List<GoogleHomeAutomation> = emptyList(),
    val cameraEvents: List<CameraEventEntry> = emptyList(),
    val updatedAtMs: Long = 0L,
    val sourceDeviceId: String = "",
)
