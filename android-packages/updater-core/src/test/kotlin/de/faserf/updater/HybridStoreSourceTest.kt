// SPDX-License-Identifier: MIT
package de.faserf.updater

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HybridStoreSourceTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun lookupFallsBackToAuroraWhenPrimaryIsBlockedAndHubReturns404() = runTest {
        val hubUrl = server.url("").toString().trimEnd('/')
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(404)
        }
        val source = HybridStoreSource(
            auroraDetailsResolver = { pkg ->
                if (pkg == "com.example.app") {
                    StoreLookupResult(
                        source = CustomSourceType.APKPURE,
                        latestVersion = "2.5.0",
                        versionCode = 250L,
                        downloadUrl = "https://play.example.org/app.apk",
                        manualFallbackUrl = "https://play.google.com/store/apps/details?id=$pkg",
                    )
                } else {
                    null
                }
            },
        )
        val res = source.lookup(
            packageName = "com.example.app",
            slugOrUrl = "example-inc/example-app",
            sourceHint = CustomSourceType.APKMIRROR,
            hubResolverUrl = hubUrl,
        )
        assertEquals("2.5.0", res.latestVersion)
        assertEquals(250L, res.versionCode)
        assertEquals("https://play.example.org/app.apk", res.downloadUrl)
    }

    @Test
    fun lookupPreservesManualFallbackWhenAllResolversUnavailable() = runTest {
        val hubUrl = server.url("").toString().trimEnd('/')
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().setResponseCode(404)
        }
        val source = HybridStoreSource(auroraDetailsResolver = { null })
        val res = source.lookup(
            packageName = "com.example.missing",
            slugOrUrl = "example-inc/missing-app",
            sourceHint = CustomSourceType.APKMIRROR,
            hubResolverUrl = hubUrl,
        )
        assertEquals("", res.latestVersion)
        assertTrue(res.manualFallbackUrl.contains("apkmirror.com"))
    }

    @Test
    fun lookupSupportsPlaySourceHintDirectlyWithoutDuplicateFallback() = runTest {
        var calls = 0
        val source = HybridStoreSource(
            auroraDetailsResolver = { pkg ->
                calls++
                StoreLookupResult(
                    source = CustomSourceType.PLAY,
                    latestVersion = "1.2.3",
                    versionCode = 123L,
                    downloadUrl = "https://play.example.org/$pkg.apk",
                )
            },
        )
        val res = source.lookup(
            packageName = "com.example.playapp",
            slugOrUrl = "com.example.playapp",
            sourceHint = CustomSourceType.PLAY,
        )
        assertEquals(1, calls)
        assertEquals(CustomSourceType.PLAY, res.source)
        assertEquals("1.2.3", res.latestVersion)
    }
}
