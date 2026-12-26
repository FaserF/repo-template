// SPDX-License-Identifier: MIT
package de.faserf.notify

/** Target runtime surface for cross-platform notification presentation routing. */
enum class NotificationSurfacePlatform {
    ANDROID_MOBILE,
    ANDROID_TV,
    WINDOWS_DESKTOP,
    WEB_PWA,
}

/**
 * Centralized SSoT policy governing native OS notifications vs. custom overlays
 * across Android Mobile, Android TV, Windows Desktop, and Web PWA.
 *
 * - Android TV has no interactive mobile notification shade, so it keeps the custom overlay + edge dot.
 * - Android Mobile, Windows Desktop, and Web PWA prefer native OS notifications exclusively and
 *   suppress duplicate custom overlays whenever native delivery succeeds (falling back only if
 *   native delivery fails on a critical escalation).
 */
object NotificationSurfacePolicy {
    fun prefersNativeOsNotification(platform: NotificationSurfacePlatform): Boolean =
        platform != NotificationSurfacePlatform.ANDROID_TV

    fun shouldUseCustomOverlay(
        platform: NotificationSurfacePlatform,
        nativeDelivered: Boolean = true,
        isCriticalEscalation: Boolean = false,
    ): Boolean = when (platform) {
        NotificationSurfacePlatform.ANDROID_TV -> true
        NotificationSurfacePlatform.ANDROID_MOBILE,
        NotificationSurfacePlatform.WINDOWS_DESKTOP,
        NotificationSurfacePlatform.WEB_PWA,
        -> !nativeDelivered && isCriticalEscalation
    }

    fun shouldPublishEdgeDot(platform: NotificationSurfacePlatform): Boolean =
        platform == NotificationSurfacePlatform.ANDROID_TV

    fun shouldUpdateAppBadge(platform: NotificationSurfacePlatform): Boolean =
        platform == NotificationSurfacePlatform.WEB_PWA || platform == NotificationSurfacePlatform.ANDROID_MOBILE
}
