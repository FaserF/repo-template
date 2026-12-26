// SPDX-License-Identifier: MIT
package de.faserf.remotesettings

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteSettingsCoreTest {
    private fun sampleSchema(deviceId: String = "tv-1", revision: Long = 1L): RemoteSettingsSchema =
        RemoteSettingsSchema(
            deviceId = deviceId,
            deviceName = "Living Room TV",
            platform = RemoteDevicePlatform.ANDROID_TV,
            revision = revision,
            updatedAtEpochMs = 1_700_000_000_000L,
            sections = listOf(
                RemoteSettingsSection(
                    id = "os",
                    title = "Android Settings",
                    pillar = RemoteSettingsPillar.OS_SETTINGS,
                    groups = listOf(
                        RemoteSettingsGroup(
                            id = "audio",
                            title = "Audio & Power",
                            entries = listOf(
                                RemoteSettingsEntry(
                                    id = "mute",
                                    kind = RemoteSettingsEntryKind.TOGGLE,
                                    title = "Mute",
                                    checked = false,
                                ),
                                RemoteSettingsEntry(
                                    id = "volume",
                                    kind = RemoteSettingsEntryKind.SLIDER,
                                    title = "Volume",
                                    value = 40f,
                                    min = 0f,
                                    max = 100f,
                                    steps = 20,
                                    unit = "%",
                                ),
                                RemoteSettingsEntry(
                                    id = "reboot",
                                    kind = RemoteSettingsEntryKind.OS_ACTION,
                                    title = "Reboot TV",
                                    destructive = true,
                                    requiresConfirmation = true,
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

    @Test
    fun jsonRoundtripPreservesAllFields() {
        val original = sampleSchema()
        val parsed = RemoteSettingsSchema.fromJson(original.toJson())
        assertEquals(original.deviceId, parsed.deviceId)
        assertEquals(original.platform, parsed.platform)
        assertEquals(3, parsed.sections.first().groups.first().entries.size)
        assertEquals(40f, parsed.findEntry("volume")?.value)
        assertTrue(parsed.findEntry("reboot")?.requiresGate() == true)
    }

    @Test
    fun sortDevicesForSwitcherOrdersLocalThenOnlineThenOffline() {
        val sorted = sortDevicesForSwitcher(
            listOf(
                RemoteDeviceDescriptor("off-1", "Alpha Offline", RemoteDevicePlatform.WINDOWS_DESKTOP, online = false),
                RemoteDeviceDescriptor("on-2", "Zebra TV", RemoteDevicePlatform.ANDROID_TV, online = true),
                RemoteDeviceDescriptor("local", "My Phone", RemoteDevicePlatform.ANDROID_PHONE, online = true, isLocal = true),
                RemoteDeviceDescriptor("on-1", "Beta PC", RemoteDevicePlatform.WINDOWS_DESKTOP, online = true),
            ),
        )
        assertEquals(listOf("local", "on-1", "on-2", "off-1"), sorted.map { it.deviceId })
    }

    @Test
    fun companionClientFetchesSchemaAndMutatesOverHttp() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val schemaJson = sampleSchema(revision = 2L).toJson().toString()
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"schema":$schemaJson}"""))
            val client = CompanionRemoteSettingsClient()
            val fetched = client.fetchSchema(server.url("/").toString(), "tok-123").getOrThrow()
            assertEquals("companion_direct", fetched.transport)
            assertEquals(2L, fetched.revision)
            val req = server.takeRequest()
            assertEquals("/api/v1/settings/schema", req.path)
            assertEquals("Bearer tok-123", req.getHeader("Authorization"))

            val resp = RemoteSettingsMutationResponse(
                ok = true,
                requestId = "r1",
                targetDeviceId = "tv-1",
                entryId = "mute",
                revision = 3L,
                updatedEntry = RemoteSettingsEntry("mute", RemoteSettingsEntryKind.TOGGLE, "Mute", checked = true),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody(resp.toJson().toString()))
            val mutated = client.mutate(
                server.url("/").toString(),
                "tok-123",
                RemoteSettingsMutationRequest("r1", "tv-1", "mute", RemoteSettingsEntryKind.TOGGLE, boolValue = true),
            ).getOrThrow()
            assertTrue(mutated.ok)
            assertEquals(true, mutated.updatedEntry?.checked)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun hybridTransportFallsBackToHaWhenCompanionFails() = runTest {
        val fakeHa = FakeTransport(
            devices = listOf(
                RemoteDeviceDescriptor(
                    "tv-1",
                    "TV",
                    RemoteDevicePlatform.ANDROID_TV,
                    online = true,
                    companionUrl = "http://127.0.0.1:1",
                ),
            ),
            schema = sampleSchema(revision = 5L),
        )
        val hybrid = HybridRemoteSettingsTransport(
            haTransport = fakeHa,
            tokenProvider = { "tok" },
        )
        hybrid.listDevices().getOrThrow()
        val res = hybrid.fetchSchema("tv-1").getOrThrow()
        assertEquals("ha_ws", res.transport)
        assertEquals(5L, res.revision)
    }

    @Test
    fun sessionManagerHandlesOptimisticUpdateRollbackAndConfirmationGate() = runTest {
        val fake = FakeTransport(
            devices = listOf(RemoteDeviceDescriptor("tv-1", "TV", RemoteDevicePlatform.ANDROID_TV, online = true)),
            schema = sampleSchema(revision = 1L),
        )
        val toasts = mutableListOf<String>()
        val mgr = RemoteSettingsSessionManager(
            localDeviceId = "phone-1",
            localDeviceName = "Phone",
            localPlatform = RemoteDevicePlatform.ANDROID_PHONE,
            transport = fake,
            scope = this,
            onToast = { toasts.add(it) },
        )
        mgr.start()
        advanceUntilIdle()
        mgr.selectDevice("tv-1")
        advanceUntilIdle()
        assertEquals("tv-1", mgr.state.value.selectedDeviceId)

        // Confirmation gate for destructive action
        mgr.requestMutation(
            RemoteSettingsMutationRequest("req-reb", "tv-1", "reboot", RemoteSettingsEntryKind.OS_ACTION),
        )
        assertNotNull(mgr.state.value.pendingConfirmation)
        assertEquals(0, fake.mutateCalls)
        mgr.dismissPendingConfirmation()
        assertNull(mgr.state.value.pendingConfirmation)

        // Rollback on failure
        fake.nextMutateResult = Result.failure(RuntimeException("timeout"))
        mgr.requestMutation(
            RemoteSettingsMutationRequest("req-m", "tv-1", "mute", RemoteSettingsEntryKind.TOGGLE, boolValue = true),
        )
        advanceUntilIdle()
        assertFalse(mgr.state.value.activeRemoteSchema?.findEntry("mute")?.checked == true)
        assertTrue(toasts.any { it.contains("timeout") })

        // Live push updates revision
        fake.pushFlow.emit(
            RemoteSettingsPushEvent(
                deviceId = "tv-1",
                revision = 4L,
                schema = sampleSchema(revision = 4L).mapEntry("mute") { it.copy(checked = true) },
            ),
        )
        advanceUntilIdle()
        assertEquals(4L, mgr.state.value.activeRemoteSchema?.revision)
        assertTrue(mgr.state.value.activeRemoteSchema?.findEntry("mute")?.checked == true)
        mgr.stop()
    }

    private class FakeTransport(
        private val devices: List<RemoteDeviceDescriptor>,
        private val schema: RemoteSettingsSchema,
    ) : RemoteSettingsTransport {
        val pushFlow = MutableSharedFlow<RemoteSettingsPushEvent>(extraBufferCapacity = 4)
        var mutateCalls = 0
        var nextMutateResult: Result<RemoteSettingsMutationResponse>? = null

        override suspend fun listDevices(): Result<List<RemoteDeviceDescriptor>> = Result.success(devices)
        override suspend fun fetchSchema(deviceId: String): Result<RemoteSettingsSchema> = Result.success(schema)
        override suspend fun mutate(request: RemoteSettingsMutationRequest): Result<RemoteSettingsMutationResponse> {
            mutateCalls++
            return nextMutateResult ?: Result.success(
                RemoteSettingsMutationResponse(
                    ok = true,
                    requestId = request.requestId,
                    targetDeviceId = request.targetDeviceId,
                    entryId = request.entryId,
                    revision = schema.revision + 1,
                ),
            )
        }
        override fun observeUpdates(): Flow<RemoteSettingsPushEvent> = pushFlow
    }
}
