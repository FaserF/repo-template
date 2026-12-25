// SPDX-License-Identifier: MIT
package de.faserf.videobridge.innertube

/**
 * Structured metadata describing an InnerTube client identity used for playback,
 * metadata, and search requests.
 */
data class YouTubeClientProfile(
    val id: String,
    val clientId: Int,
    val clientName: String,
    val clientVersion: String,
    val clientScreen: String,
    val userAgent: String,
    val referer: String,
    val origin: String = "https://www.youtube.com",
    val supportsOAuth: Boolean,
    val requiresPoToken: Boolean,
    val signatureTimestamp: Int,
    val osName: String? = null,
    val osVersion: String? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val androidSdkVersion: Int? = null,
    val thirdPartyEmbedUrl: String? = null,
) {
    /**
     * Builds HTTP request headers for InnerTube API calls, including visitorData and optional OAuth.
     */
    fun buildHeaders(
        visitorData: String? = null,
        authorization: String? = null,
        acceptLanguage: String = "en-US,en;q=0.9",
        extraHeaders: Map<String, String> = emptyMap(),
    ): Map<String, String> {
        val headers = linkedMapOf(
            "User-Agent" to userAgent,
            "Content-Type" to "application/json; charset=UTF-8",
            "Accept" to "*/*",
            "Accept-Language" to acceptLanguage,
            "Origin" to origin,
            "Referer" to referer,
            "X-YouTube-Client-Name" to clientId.toString(),
            "X-YouTube-Client-Version" to clientVersion,
            "X-Goog-Api-Format-Version" to "2",
        )
        visitorData?.trim()?.takeIf { it.isNotEmpty() }?.let { headers["X-Goog-Visitor-Id"] = it }
        authorization?.trim()?.takeIf { it.isNotEmpty() && supportsOAuth }?.let { headers["Authorization"] = it }
        extraHeaders.forEach { (key, value) -> if (key.isNotBlank()) headers[key] = value }
        return headers
    }

    /**
     * Builds the `context` JSON object string for InnerTube request bodies.
     */
    fun buildContextJson(
        hl: String = "en",
        gl: String = "US",
        visitorData: String? = null,
        utcOffsetMinutes: Int = 0,
    ): String {
        val clientFields = mutableListOf(
            """"clientName":"${escapeJson(clientName)}"""",
            """"clientVersion":"${escapeJson(clientVersion)}"""",
            """"clientScreen":"${escapeJson(clientScreen)}"""",
            """"hl":"${escapeJson(hl)}"""",
            """"gl":"${escapeJson(gl)}"""",
            """"utcOffsetMinutes":$utcOffsetMinutes""",
        )
        visitorData?.trim()?.takeIf { it.isNotEmpty() }?.let { clientFields += """"visitorData":"${escapeJson(it)}"""" }
        osName?.let { clientFields += """"osName":"${escapeJson(it)}"""" }
        osVersion?.let { clientFields += """"osVersion":"${escapeJson(it)}"""" }
        deviceMake?.let { clientFields += """"deviceMake":"${escapeJson(it)}"""" }
        deviceModel?.let { clientFields += """"deviceModel":"${escapeJson(it)}"""" }
        androidSdkVersion?.let { clientFields += """"androidSdkVersion":$it""" }

        val topFields = mutableListOf(""""client":{${clientFields.joinToString(",")}}""")
        thirdPartyEmbedUrl?.let { topFields += """"thirdParty":{"embedUrl":"${escapeJson(it)}"}""" }
        return "{${topFields.joinToString(",")}}"
    }

    private fun escapeJson(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}

/**
 * Clean-room catalog of 24 InnerTube client profiles across TV, Web, Android, iOS, and spatial platforms.
 */
object YouTubeClientProfiles {
    const val DEFAULT_SIGNATURE_TIMESTAMP = 20462

    private const val YT_HOME = "https://www.youtube.com/"
    private const val YT_TV = "https://www.youtube.com/tv"
    private const val YT_MUSIC = "https://music.youtube.com/"
    private const val YT_MOBILE = "https://m.youtube.com/"
    private const val YT_STUDIO = "https://studio.youtube.com/"
    private const val YT_KIDS = "https://www.youtubekids.com/"
    private const val UA_COBALT = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
    private const val UA_CHROME =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36"
    private const val UA_SAFARI =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_4) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.4 Safari/605.1.15"
    private const val UA_IOS_BASE = "(iPhone16,2; U; CPU iOS 18_4 like Mac OS X;)"

    val TVHTML5 = YouTubeClientProfile(
        id = "TVHTML5", clientId = 7, clientName = "TVHTML5", clientVersion = "7.20260401.14.00",
        clientScreen = "WATCH", userAgent = UA_COBALT, referer = YT_TV,
        supportsOAuth = true, requiresPoToken = false, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
    )

    val TVHTML5_SIMPLY = YouTubeClientProfile(
        id = "TVHTML5_SIMPLY", clientId = 75, clientName = "TVHTML5_SIMPLY", clientVersion = "1.0",
        clientScreen = "WATCH", userAgent = UA_COBALT, referer = YT_TV,
        supportsOAuth = false, requiresPoToken = false, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
    )

    val TV_EMBED = YouTubeClientProfile(
        id = "TV_EMBED", clientId = 85, clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER", clientVersion = "2.0",
        clientScreen = "EMBED", userAgent = UA_COBALT, referer = YT_TV,
        supportsOAuth = false, requiresPoToken = false, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        thirdPartyEmbedUrl = YT_HOME,
    )

    val TVHTML5_UNPLUGGED = YouTubeClientProfile(
        id = "TVHTML5_UNPLUGGED", clientId = 65, clientName = "TVHTML5_UNPLUGGED", clientVersion = "6.20260320.09.00",
        clientScreen = "WATCH", userAgent = UA_COBALT, referer = "https://tv.youtube.com/",
        origin = "https://tv.youtube.com", supportsOAuth = true, requiresPoToken = false,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
    )

    val TVHTML5_KIDS = YouTubeClientProfile(
        id = "TVHTML5_KIDS", clientId = 72, clientName = "TVHTML5_KIDS", clientVersion = "3.20260301.10.00",
        clientScreen = "WATCH", userAgent = UA_COBALT, referer = YT_TV,
        supportsOAuth = false, requiresPoToken = false, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
    )

    val WEB = YouTubeClientProfile(
        id = "WEB", clientId = 1, clientName = "WEB", clientVersion = "2.20260402.01.00",
        clientScreen = "WATCH", userAgent = UA_CHROME, referer = YT_HOME,
        supportsOAuth = false, requiresPoToken = true, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
    )

    val WEB_EMBED = YouTubeClientProfile(
        id = "WEB_EMBED", clientId = 56, clientName = "WEB_EMBEDDED_PLAYER", clientVersion = "1.20260402.01.00",
        clientScreen = "EMBED", userAgent = UA_CHROME, referer = YT_HOME,
        supportsOAuth = false, requiresPoToken = false, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        thirdPartyEmbedUrl = YT_HOME,
    )

    val WEB_CREATOR = YouTubeClientProfile(
        id = "WEB_CREATOR", clientId = 62, clientName = "WEB_CREATOR", clientVersion = "1.20260328.00.00",
        clientScreen = "WATCH", userAgent = UA_CHROME, referer = YT_STUDIO, origin = "https://studio.youtube.com",
        supportsOAuth = true, requiresPoToken = true, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
    )

    val WEB_REMIX = YouTubeClientProfile(
        id = "WEB_REMIX", clientId = 67, clientName = "WEB_REMIX", clientVersion = "1.20260401.01.00",
        clientScreen = "WATCH", userAgent = UA_CHROME, referer = YT_MUSIC, origin = "https://music.youtube.com",
        supportsOAuth = true, requiresPoToken = true, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
    )

    val WEB_SAFARI = YouTubeClientProfile(
        id = "WEB_SAFARI", clientId = 1, clientName = "WEB", clientVersion = "2.20260402.01.00",
        clientScreen = "WATCH", userAgent = UA_SAFARI, referer = YT_HOME,
        supportsOAuth = false, requiresPoToken = true, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "Macintosh", osVersion = "10_15_7",
    )

    val WEB_KIDS = YouTubeClientProfile(
        id = "WEB_KIDS", clientId = 76, clientName = "WEB_KIDS", clientVersion = "2.20260318.01.00",
        clientScreen = "WATCH", userAgent = UA_CHROME, referer = YT_KIDS, origin = "https://www.youtubekids.com",
        supportsOAuth = false, requiresPoToken = false, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
    )

    val MWEB = YouTubeClientProfile(
        id = "MWEB", clientId = 2, clientName = "MWEB", clientVersion = "2.20260402.01.00",
        clientScreen = "WATCH",
        userAgent = "Mozilla/5.0 (iPad; CPU OS 18_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.4 Mobile/15E148 Safari/604.1",
        referer = YT_MOBILE, origin = "https://m.youtube.com",
        supportsOAuth = false, requiresPoToken = true, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
    )

    val ANDROID = YouTubeClientProfile(
        id = "ANDROID", clientId = 3, clientName = "ANDROID", clientVersion = "20.14.43",
        clientScreen = "WATCH", userAgent = "com.google.android.youtube/20.14.43 (Linux; U; Android 15; en_US) gzip",
        referer = YT_HOME, supportsOAuth = true, requiresPoToken = true,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "Android", osVersion = "15", deviceMake = "Google", deviceModel = "Pixel 9", androidSdkVersion = 35,
    )

    val ANDROID_VR = YouTubeClientProfile(
        id = "ANDROID_VR", clientId = 28, clientName = "ANDROID_VR", clientVersion = "1.62.27",
        clientScreen = "WATCH",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
        referer = YT_HOME, supportsOAuth = false, requiresPoToken = false,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "Android", osVersion = "12L", deviceMake = "Oculus", deviceModel = "Quest 3", androidSdkVersion = 32,
    )

    val ANDROID_VR_LEGACY = YouTubeClientProfile(
        id = "ANDROID_VR_LEGACY", clientId = 28, clientName = "ANDROID_VR", clientVersion = "1.43.32",
        clientScreen = "WATCH",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.43.32 (Linux; U; Android 12; Quest 2 Build/SQ3A.220605.009.A1) gzip",
        referer = YT_HOME, supportsOAuth = false, requiresPoToken = false,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "Android", osVersion = "12", deviceMake = "Oculus", deviceModel = "Quest 2", androidSdkVersion = 32,
    )

    val ANDROID_MUSIC = YouTubeClientProfile(
        id = "ANDROID_MUSIC", clientId = 21, clientName = "ANDROID_MUSIC", clientVersion = "8.12.53",
        clientScreen = "WATCH", userAgent = "com.google.android.apps.youtube.music/8.12.53 (Linux; U; Android 15; en_US) gzip",
        referer = YT_MUSIC, origin = "https://music.youtube.com", supportsOAuth = true, requiresPoToken = true,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "Android", osVersion = "15", deviceMake = "Google", deviceModel = "Pixel 9", androidSdkVersion = 35,
    )

    val ANDROID_CREATOR = YouTubeClientProfile(
        id = "ANDROID_CREATOR", clientId = 14, clientName = "ANDROID_CREATOR", clientVersion = "25.12.100",
        clientScreen = "WATCH", userAgent = "com.google.android.apps.youtube.creator/25.12.100 (Linux; U; Android 15; en_US) gzip",
        referer = YT_STUDIO, origin = "https://studio.youtube.com", supportsOAuth = true, requiresPoToken = false,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "Android", osVersion = "15", androidSdkVersion = 35,
    )

    val ANDROID_KIDS = YouTubeClientProfile(
        id = "ANDROID_KIDS", clientId = 19, clientName = "ANDROID_KIDS", clientVersion = "10.12.1",
        clientScreen = "WATCH", userAgent = "com.google.android.apps.youtube.kids/10.12.1 (Linux; U; Android 14; en_US) gzip",
        referer = YT_KIDS, origin = "https://www.youtubekids.com", supportsOAuth = false, requiresPoToken = false,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "Android", osVersion = "14", androidSdkVersion = 34,
    )

    val ANDROID_TESTSUITE = YouTubeClientProfile(
        id = "ANDROID_TESTSUITE", clientId = 30, clientName = "ANDROID_TESTSUITE", clientVersion = "1.9",
        clientScreen = "WATCH", userAgent = "com.google.android.youtube/1.9 (Linux; U; Android 14; en_US) gzip",
        referer = YT_HOME, supportsOAuth = false, requiresPoToken = false,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "Android", osVersion = "14", androidSdkVersion = 34,
    )

    val ANDROID_EMBED = YouTubeClientProfile(
        id = "ANDROID_EMBED", clientId = 55, clientName = "ANDROID_EMBEDDED_PLAYER", clientVersion = "20.14.43",
        clientScreen = "EMBED", userAgent = "com.google.android.youtube/20.14.43 (Linux; U; Android 15; en_US) gzip",
        referer = YT_HOME, supportsOAuth = false, requiresPoToken = false,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "Android", osVersion = "15", androidSdkVersion = 35, thirdPartyEmbedUrl = YT_HOME,
    )

    val IOS = YouTubeClientProfile(
        id = "IOS", clientId = 5, clientName = "IOS", clientVersion = "20.14.2",
        clientScreen = "WATCH", userAgent = "com.google.ios.youtube/20.14.2 $UA_IOS_BASE",
        referer = YT_HOME, supportsOAuth = false, requiresPoToken = true,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "iPhone", osVersion = "18.4.0.22E240", deviceMake = "Apple", deviceModel = "iPhone16,2",
    )

    val IOS_MUSIC = YouTubeClientProfile(
        id = "IOS_MUSIC", clientId = 26, clientName = "IOS_MUSIC", clientVersion = "8.12.1",
        clientScreen = "WATCH", userAgent = "com.google.ios.youtubemusic/8.12.1 $UA_IOS_BASE",
        referer = YT_MUSIC, origin = "https://music.youtube.com", supportsOAuth = true, requiresPoToken = true,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "iPhone", osVersion = "18.4.0.22E240", deviceMake = "Apple", deviceModel = "iPhone16,2",
    )

    val IOS_CREATOR = YouTubeClientProfile(
        id = "IOS_CREATOR", clientId = 15, clientName = "IOS_CREATOR", clientVersion = "25.12.100",
        clientScreen = "WATCH", userAgent = "com.google.ios.ytcreator/25.12.100 $UA_IOS_BASE",
        referer = YT_STUDIO, origin = "https://studio.youtube.com", supportsOAuth = true, requiresPoToken = false,
        signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "iPhone", osVersion = "18.4.0.22E240", deviceMake = "Apple", deviceModel = "iPhone16,2",
    )

    val VISIONOS = YouTubeClientProfile(
        id = "VISIONOS", clientId = 101, clientName = "VISIONOS", clientVersion = "0.1",
        clientScreen = "WATCH", userAgent = UA_SAFARI, referer = YT_HOME,
        supportsOAuth = false, requiresPoToken = false, signatureTimestamp = DEFAULT_SIGNATURE_TIMESTAMP,
        osName = "visionOS", osVersion = "2.4", deviceMake = "Apple", deviceModel = "RealityDevice14,1",
    )

    val all: List<YouTubeClientProfile> = listOf(
        TVHTML5, TVHTML5_SIMPLY, TV_EMBED, TVHTML5_UNPLUGGED, TVHTML5_KIDS,
        WEB, WEB_EMBED, WEB_CREATOR, WEB_REMIX, WEB_SAFARI, WEB_KIDS, MWEB,
        ANDROID, ANDROID_VR, ANDROID_VR_LEGACY, ANDROID_MUSIC, ANDROID_CREATOR,
        ANDROID_KIDS, ANDROID_TESTSUITE, ANDROID_EMBED,
        IOS, IOS_MUSIC, IOS_CREATOR, VISIONOS,
    )

    private val byIdMap: Map<String, YouTubeClientProfile> = all.associateBy { it.id.uppercase() }

    fun byId(id: String): YouTubeClientProfile? = byIdMap[id.trim().uppercase()]

    /**
     * Returns recommended client fallback chains for playback stream resolution.
     */
    fun playbackFallbackOrder(authenticated: Boolean = false): List<YouTubeClientProfile> =
        if (authenticated) {
            listOf(TVHTML5, ANDROID_VR, WEB_EMBED, TV_EMBED, ANDROID, WEB)
        } else {
            listOf(ANDROID_VR, TVHTML5_SIMPLY, TV_EMBED, WEB_EMBED, VISIONOS, IOS, WEB)
        }
}
