// SPDX-License-Identifier: MIT
package de.faserf.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSurfacePolicyTest {
    @Test
    fun tvAlwaysUsesCustomOverlayAndEdgeDot() {
        assertFalse(NotificationSurfacePolicy.prefersNativeOsNotification(NotificationSurfacePlatform.ANDROID_TV))
        assertTrue(NotificationSurfacePolicy.shouldUseCustomOverlay(NotificationSurfacePlatform.ANDROID_TV))
        assertTrue(NotificationSurfacePolicy.shouldUseCustomOverlay(NotificationSurfacePlatform.ANDROID_TV, nativeDelivered = true, isCriticalEscalation = false))
        assertTrue(NotificationSurfacePolicy.shouldPublishEdgeDot(NotificationSurfacePlatform.ANDROID_TV))
        assertFalse(NotificationSurfacePolicy.shouldUpdateAppBadge(NotificationSurfacePlatform.ANDROID_TV))
    }

    @Test
    fun mobileWindowsAndPwaPreferNativeAndSuppressDuplicateOverlays() {
        listOf(
            NotificationSurfacePlatform.ANDROID_MOBILE,
            NotificationSurfacePlatform.WINDOWS_DESKTOP,
            NotificationSurfacePlatform.WEB_PWA,
        ).forEach { platform ->
            assertTrue(NotificationSurfacePolicy.prefersNativeOsNotification(platform))
            assertFalse(NotificationSurfacePolicy.shouldUseCustomOverlay(platform, nativeDelivered = true, isCriticalEscalation = false))
            assertFalse(NotificationSurfacePolicy.shouldUseCustomOverlay(platform, nativeDelivered = true, isCriticalEscalation = true))
            assertFalse(NotificationSurfacePolicy.shouldUseCustomOverlay(platform, nativeDelivered = false, isCriticalEscalation = false))
            assertTrue(NotificationSurfacePolicy.shouldUseCustomOverlay(platform, nativeDelivered = false, isCriticalEscalation = true))
            assertFalse(NotificationSurfacePolicy.shouldPublishEdgeDot(platform))
        }
        assertEquals(true, NotificationSurfacePolicy.shouldUpdateAppBadge(NotificationSurfacePlatform.WEB_PWA))
        assertEquals(true, NotificationSurfacePolicy.shouldUpdateAppBadge(NotificationSurfacePlatform.ANDROID_MOBILE))
        assertEquals(false, NotificationSurfacePolicy.shouldUpdateAppBadge(NotificationSurfacePlatform.WINDOWS_DESKTOP))
    }
}
