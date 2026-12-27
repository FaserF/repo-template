// SPDX-License-Identifier: MIT
package de.faserf.mesh.couch

import java.net.URLEncoder

/** Builds canonical web controller URL, native Android deep link, and latest GitHub APK URL. */
object CouchJoinLinkBuilder {
    const val DEFAULT_OWNER_REPO = "FaserF/smarthome-launcher"

    fun build(
        hubBaseUrl: String,
        roomCode: String,
        guestToken: String,
        expiresEpochSec: Long,
        ownerRepo: String = DEFAULT_OWNER_REPO,
        appScheme: String = "faserf-app",
    ): CouchJoinBundle {
        val cleanRoom = roomCode.trim().uppercase()
        val encRoom = URLEncoder.encode(cleanRoom, Charsets.UTF_8.name())
        val encTok = URLEncoder.encode(guestToken.trim(), Charsets.UTF_8.name())
        val base = hubBaseUrl.trim().trimEnd('/')
        val repo = ownerRepo.trim().trim('/')
        return CouchJoinBundle(
            roomCode = cleanRoom,
            webControllerUrl = "$base/?nexscore_room=$encRoom&guest_token=$encTok",
            nativeAppDeepLink = "$appScheme://nexscore?room=$encRoom&guest_token=$encTok",
            latestAndroidApkUrl = "https://github.com/$repo/releases/latest",
            expiresEpochSec = expiresEpochSec,
        )
    }
}
