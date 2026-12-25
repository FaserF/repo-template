// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager

/** Pixel hardware generation detected from model / SoC strings and system feature flags. */
enum class PixelGeneration {
    PIXEL_11_SERIES,
    PIXEL_10_PRO,
    PIXEL_10_SERIES,
    PIXEL_9_SERIES,
    PIXEL_LEGACY,
    NON_PIXEL,
}

/** Detected Google Tensor SoC generation. */
enum class TensorSoc {
    TENSOR_G5,
    TENSOR_G4,
    TENSOR_LEGACY,
    UNKNOWN,
}

/** Coarse RAM tier derived from total device memory. */
enum class MemoryClass {
    ULTRA_16GB_PLUS,
    HIGH_12GB,
    STANDARD_8GB,
    CONSTRAINED_UNDER_8GB,
}

/** Thermal + memory + hardware inference budget for scheduling on-device GenAI jobs. */
enum class InferenceBudget {
    FULL_NPU_CONCURRENT,
    THROTTLED_BATCH,
    CLOUD_OR_HEURISTIC_ONLY,
}

/**
 * Snapshot of Pixel / Tensor hardware capability and live thermal headroom.
 */
data class TensorG5HardwareProfile(
    val pixelGeneration: PixelGeneration,
    val soc: TensorSoc,
    val hasPixelExperience: Boolean,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val lowMemory: Boolean,
    val memoryClass: MemoryClass,
    val thermalHeadroom: Float,
    val apiLevel: Int,
    val budget: InferenceBudget,
    val socModelRaw: String = "",
    val modelRaw: String = "",
) {
    val supportsFullNpu: Boolean get() = budget == InferenceBudget.FULL_NPU_CONCURRENT
    val isPixel10OrNewer: Boolean
        get() = pixelGeneration == PixelGeneration.PIXEL_10_PRO ||
            pixelGeneration == PixelGeneration.PIXEL_10_SERIES ||
            pixelGeneration == PixelGeneration.PIXEL_11_SERIES

    companion object {
        const val FEATURE_PIXEL_EXPERIENCE = "com.google.android.feature.PIXEL_EXPERIENCE"
        const val DEFAULT_THERMAL_FORECAST_SECONDS = 5

        /** Pure-JVM detector for hardware classification and budget evaluation. */
        fun detectPixelGeneration(model: String, hasPixelExperience: Boolean): PixelGeneration {
            val norm = model.trim().lowercase()
            return when {
                norm.startsWith("pixel 11") -> PixelGeneration.PIXEL_11_SERIES
                norm.startsWith("pixel 10 pro") -> PixelGeneration.PIXEL_10_PRO
                norm.startsWith("pixel 10") -> PixelGeneration.PIXEL_10_SERIES
                norm.startsWith("pixel 9") -> PixelGeneration.PIXEL_9_SERIES
                norm.startsWith("pixel") || hasPixelExperience -> PixelGeneration.PIXEL_LEGACY
                else -> PixelGeneration.NON_PIXEL
            }
        }

        fun detectTensorSoc(socModel: String, model: String = ""): TensorSoc {
            val s = socModel.trim().lowercase()
            val m = model.trim().lowercase()
            return when {
                "tensor g5" in s || "laguna" in s || m.startsWith("pixel 10") || m.startsWith("pixel 11") ->
                    TensorSoc.TENSOR_G5
                "tensor g4" in s || "zuma pro" in s || m.startsWith("pixel 9") ->
                    TensorSoc.TENSOR_G4
                "tensor" in s -> TensorSoc.TENSOR_LEGACY
                else -> TensorSoc.UNKNOWN
            }
        }

        fun classifyMemory(totalRamMb: Long): MemoryClass = when {
            totalRamMb >= 14_500L -> MemoryClass.ULTRA_16GB_PLUS
            totalRamMb >= 10_500L -> MemoryClass.HIGH_12GB
            totalRamMb >= 7_000L -> MemoryClass.STANDARD_8GB
            else -> MemoryClass.CONSTRAINED_UNDER_8GB
        }

        /**
         * Pure-JVM testable inference budget evaluator.
         *
         * Thermal headroom follows Android's `PowerManager.getThermalHeadroom(forecastSeconds)` scale:
         * `< 0.75` nominal, `0.75..0.95` elevated (throttle to batch), `>= 0.95` severe throttling.
         * `Float.NaN` (unsupported platform) is treated as nominal rather than blocking execution.
         */
        fun evaluateBudget(
            soc: TensorSoc,
            memoryClass: MemoryClass,
            availableRamMb: Long,
            lowMemory: Boolean,
            thermalHeadroom: Float,
            hasPixelExperience: Boolean = false,
        ): InferenceBudget {
            if (lowMemory || availableRamMb in 1..1023L) {
                return InferenceBudget.CLOUD_OR_HEURISTIC_ONLY
            }
            if (!thermalHeadroom.isNaN() && thermalHeadroom >= 0.95f) {
                return InferenceBudget.CLOUD_OR_HEURISTIC_ONLY
            }
            if (memoryClass == MemoryClass.CONSTRAINED_UNDER_8GB) {
                return InferenceBudget.CLOUD_OR_HEURISTIC_ONLY
            }
            val thermallyElevated = !thermalHeadroom.isNaN() && thermalHeadroom >= 0.75f
            val hasModernTensor = soc == TensorSoc.TENSOR_G5 || soc == TensorSoc.TENSOR_G4
            val ampleRam = memoryClass == MemoryClass.ULTRA_16GB_PLUS || memoryClass == MemoryClass.HIGH_12GB
            return when {
                hasModernTensor && ampleRam && !thermallyElevated -> InferenceBudget.FULL_NPU_CONCURRENT
                (hasModernTensor || hasPixelExperience) && memoryClass != MemoryClass.CONSTRAINED_UNDER_8GB ->
                    InferenceBudget.THROTTLED_BATCH
                memoryClass == MemoryClass.ULTRA_16GB_PLUS && !thermallyElevated ->
                    InferenceBudget.THROTTLED_BATCH
                else -> InferenceBudget.CLOUD_OR_HEURISTIC_ONLY
            }
        }

        /** Probes live Android device hardware, memory state, and thermal headroom. */
        fun probe(
            context: Context,
            forecastSeconds: Int = DEFAULT_THERMAL_FORECAST_SECONDS,
        ): TensorG5HardwareProfile {
            val app = context.applicationContext
            val modelRaw = Build.MODEL.orEmpty()
            val socModelRaw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Build.SOC_MODEL.orEmpty()
            } else {
                ""
            }
            val hasPixelExp = runCatching {
                app.packageManager.hasSystemFeature(FEATURE_PIXEL_EXPERIENCE)
            }.getOrDefault(false)

            val memInfo = ActivityManager.MemoryInfo()
            val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                runCatching { am.getMemoryInfo(memInfo) }
            }
            val totalMb = memInfo.totalMem / (1024L * 1024L)
            val availMb = memInfo.availMem / (1024L * 1024L)
            val lowMem = memInfo.lowMemory

            val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
                runCatching { pm?.getThermalHeadroom(forecastSeconds.coerceIn(0, 60)) ?: Float.NaN }
                    .getOrDefault(Float.NaN)
            } else {
                Float.NaN
            }

            val pixelGen = detectPixelGeneration(modelRaw, hasPixelExp)
            val soc = detectTensorSoc(socModelRaw, modelRaw)
            val memClass = classifyMemory(totalMb)
            val budget = evaluateBudget(
                soc = soc,
                memoryClass = memClass,
                availableRamMb = availMb,
                lowMemory = lowMem,
                thermalHeadroom = headroom,
                hasPixelExperience = hasPixelExp,
            )

            return TensorG5HardwareProfile(
                pixelGeneration = pixelGen,
                soc = soc,
                hasPixelExperience = hasPixelExp,
                totalRamMb = totalMb,
                availableRamMb = availMb,
                lowMemory = lowMem,
                memoryClass = memClass,
                thermalHeadroom = headroom,
                apiLevel = Build.VERSION.SDK_INT,
                budget = budget,
                socModelRaw = socModelRaw,
                modelRaw = modelRaw,
            )
        }
    }
}
