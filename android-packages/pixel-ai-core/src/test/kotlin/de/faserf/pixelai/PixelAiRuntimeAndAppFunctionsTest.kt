// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeTieredNpuAdapter(
    private val tier: AiExecutionTier,
    private val reply: String = "NPU response",
) : TierReportingOnDeviceAdapter {
    override fun lastExecutionTier(): AiExecutionTier = tier
    override fun isAvailable(): Boolean = true
    override suspend fun generate(request: AiSummaryRequest): Result<String> = Result.success(reply)
}

class PixelAiRuntimeAndAppFunctionsTest {
    @Test
    fun hardwareProfileDetectsPixel10ProAndEvaluatesThermalBudgets() {
        assertEquals(
            PixelGeneration.PIXEL_10_PRO,
            TensorG5HardwareProfile.detectPixelGeneration("Pixel 10 Pro", hasPixelExperience = true),
        )
        assertEquals(
            PixelGeneration.PIXEL_11_SERIES,
            TensorG5HardwareProfile.detectPixelGeneration("Pixel 11 Pro XL", hasPixelExperience = true),
        )
        assertEquals(
            TensorSoc.TENSOR_G5,
            TensorG5HardwareProfile.detectTensorSoc("Google Tensor G5", "Pixel 10 Pro"),
        )
        assertEquals(
            TensorSoc.TENSOR_G4,
            TensorG5HardwareProfile.detectTensorSoc("Tensor G4", "Pixel 9"),
        )
        assertEquals(MemoryClass.ULTRA_16GB_PLUS, TensorG5HardwareProfile.classifyMemory(16_384L))
        assertEquals(MemoryClass.HIGH_12GB, TensorG5HardwareProfile.classifyMemory(12_000L))
        assertEquals(MemoryClass.STANDARD_8GB, TensorG5HardwareProfile.classifyMemory(8_000L))
        assertEquals(MemoryClass.CONSTRAINED_UNDER_8GB, TensorG5HardwareProfile.classifyMemory(4_096L))

        // Nominal thermal headroom + Tensor G5 + 16 GB => full NPU concurrent
        assertEquals(
            InferenceBudget.FULL_NPU_CONCURRENT,
            TensorG5HardwareProfile.evaluateBudget(
                soc = TensorSoc.TENSOR_G5,
                memoryClass = MemoryClass.ULTRA_16GB_PLUS,
                availableRamMb = 6_000L,
                lowMemory = false,
                thermalHeadroom = 0.45f,
                hasPixelExperience = true,
            ),
        )
        // Elevated thermal headroom (0.82) => throttled batch
        assertEquals(
            InferenceBudget.THROTTLED_BATCH,
            TensorG5HardwareProfile.evaluateBudget(
                soc = TensorSoc.TENSOR_G5,
                memoryClass = MemoryClass.ULTRA_16GB_PLUS,
                availableRamMb = 6_000L,
                lowMemory = false,
                thermalHeadroom = 0.82f,
                hasPixelExperience = true,
            ),
        )
        // Severe thermal headroom (0.98) => cloud or heuristic only
        assertEquals(
            InferenceBudget.CLOUD_OR_HEURISTIC_ONLY,
            TensorG5HardwareProfile.evaluateBudget(
                soc = TensorSoc.TENSOR_G5,
                memoryClass = MemoryClass.ULTRA_16GB_PLUS,
                availableRamMb = 6_000L,
                lowMemory = false,
                thermalHeadroom = 0.98f,
                hasPixelExperience = true,
            ),
        )
        // Low memory flag overrides even nominal thermals
        assertEquals(
            InferenceBudget.CLOUD_OR_HEURISTIC_ONLY,
            TensorG5HardwareProfile.evaluateBudget(
                soc = TensorSoc.TENSOR_G5,
                memoryClass = MemoryClass.ULTRA_16GB_PLUS,
                availableRamMb = 512L,
                lowMemory = true,
                thermalHeadroom = Float.NaN,
                hasPixelExperience = true,
            ),
        )
    }

    @Test
    fun runtimeSelectsLiteRtDelegateAndTierCleanly() = runTest {
        assertEquals(
            LiteRtDelegateTarget.ANDROID_NPU_MANAGER,
            PixelAiCoreRuntime.selectLiteRtDelegate(
                npuAvailable = true,
                aiCoreInstalled = true,
                budget = InferenceBudget.FULL_NPU_CONCURRENT,
            ),
        )
        assertEquals(
            LiteRtDelegateTarget.AICORE_TPU,
            PixelAiCoreRuntime.selectLiteRtDelegate(
                npuAvailable = true,
                aiCoreInstalled = true,
                budget = InferenceBudget.THROTTLED_BATCH,
            ),
        )
        assertEquals(
            LiteRtDelegateTarget.CPU_XNNPACK,
            PixelAiCoreRuntime.selectLiteRtDelegate(
                npuAvailable = true,
                aiCoreInstalled = true,
                budget = InferenceBudget.CLOUD_OR_HEURISTIC_ONLY,
            ),
        )
        assertEquals(
            AiExecutionTier.ON_DEVICE_NPU_MANAGER,
            PixelAiCoreRuntime.resolveActiveTier(InferenceBudget.FULL_NPU_CONCURRENT, npuReady = true, aiCoreReady = true),
        )
        assertEquals(
            AiExecutionTier.ON_DEVICE_AICORE_NANO,
            PixelAiCoreRuntime.resolveActiveTier(InferenceBudget.THROTTLED_BATCH, npuReady = false, aiCoreReady = true),
        )
        assertEquals(
            AiExecutionTier.ON_DEVICE_HEURISTIC,
            PixelAiCoreRuntime.resolveActiveTier(InferenceBudget.CLOUD_OR_HEURISTIC_ONLY, npuReady = true, aiCoreReady = true),
        )

        val engine = LocalAiEngine(
            nanoAdapter = FakeTieredNpuAdapter(AiExecutionTier.ON_DEVICE_NPU_MANAGER, "NPU brief"),
            omniRouteAdapter = null,
        )
        val res = engine.summarize(AiSummaryRequest("Transit brief", listOf("ICE 123 delayed")))
        assertEquals(AiExecutionTier.ON_DEVICE_NPU_MANAGER, res.tier)
        assertEquals("NPU brief", res.text)
    }

    @Test
    fun extractiveSummarizerAndClassifierWorkOffline() {
        val summary = PixelAiCoreRuntime.extractiveSummarize(
            AiSummaryRequest(
                prompt = "train delay morning",
                contextLines = listOf("Living room light on", "ICE train delay +10m", "Critical battery warning"),
            ),
        )
        assertTrue(summary.contains("ICE train delay"))
        assertEquals("transit", PixelAiCoreRuntime.classifyOffline("ICE 522 delayed at station"))
        assertEquals("alert", PixelAiCoreRuntime.classifyOffline("Critical smoke alarm"))
        assertEquals("smarthome", PixelAiCoreRuntime.classifyOffline("Washer cycle done"))
    }

    @Test
    fun appFunctionsRegistryParsesCapabilityBridgeManifestAndEnforcesConfirmation() = runTest {
        val manifest = """
            {
              "version": "1.0.0",
              "namespace": "faserf.smarthome",
              "capabilities": [
                {
                  "id": "home.lights.toggle",
                  "title": "Toggle Light",
                  "description": "Toggles a room light entity.",
                  "parameters": {
                    "type": "object",
                    "properties": { "entity_id": { "type": "string" } },
                    "required": ["entity_id"]
                  },
                  "ha_domain": "light",
                  "ha_service": "toggle",
                  "locus_tag": "room_lights",
                  "risk_level": "low",
                  "requires_confirmation": false,
                  "platforms": ["mcp", "ha", "android"]
                },
                {
                  "id": "home.door.unlock",
                  "title": "Unlock Front Door",
                  "description": "Unlocks the front door lock.",
                  "parameters": { "type": "object" },
                  "ha_domain": "lock",
                  "ha_service": "unlock",
                  "risk_level": "critical",
                  "requires_confirmation": true,
                  "platforms": ["android", "ha"]
                }
              ]
            }
        """.trimIndent()

        val specs = FaserfAppFunctionsRegistry.fromCapabilityManifestJson(manifest)
        assertEquals(2, specs.size)
        val registry = FaserfAppFunctionsRegistry()
        specs.forEach { spec ->
            registry.register(spec) { args -> Result.success("ok:$args") }
        }
        assertNotNull(registry.get("home.lights.toggle"))
        assertEquals("room_lights", registry.get("home.lights.toggle")?.locusTag)
        assertEquals(ToolRiskLevel.CRITICAL, registry.get("home.door.unlock")?.riskLevel)

        val okRes = registry.execute("home.lights.toggle", """{"entity_id":"light.kitchen"}""")
        assertTrue(okRes.isSuccess)
        assertTrue(okRes.getOrThrow().contains("light.kitchen"))

        val blocked = registry.execute("home.door.unlock", "{}", confirmed = false)
        assertTrue(blocked.isFailure)
        assertTrue(blocked.exceptionOrNull() is SecurityException)

        val allowed = registry.execute("home.door.unlock", "{}", confirmed = true)
        assertTrue(allowed.isSuccess)

        val badArgs = registry.execute("home.lights.toggle", "not-json")
        assertTrue(badArgs.isFailure)
        assertFalse(registry.toCapabilityManifestJson().isBlank())
    }
}
