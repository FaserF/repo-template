// SPDX-License-Identifier: MIT
package de.faserf.tvremote.devices

data class BrandSetupGuide(
    val id: String,
    val brand: String,
    val menuPath: String,
    val steps: List<String>,
    val tips: String = "",
)

/**
 * Step-by-step Developer Options and Wireless Debugging setup guides for popular TV brands.
 */
object TvBrandSetupGuide {
    val guides: List<BrandSetupGuide> = listOf(
        BrandSetupGuide(
            id = "google_tv",
            brand = "Google TV Streamer / Chromecast",
            menuPath = "Settings > System > About > Android TV OS build",
            steps = listOf(
                "Press OK on 'Android TV OS build' 7 times until Developer options unlock.",
                "Go back to Settings > System > Developer options.",
                "Enable 'USB debugging' (or 'Wireless debugging' on Android 11+).",
                "Tap 'Allow' when the debugging prompt appears on your TV screen.",
            ),
            tips = "Keep Wireless debugging enabled; note the 6-digit pairing port shown under 'Pair device with pairing code'.",
        ),
        BrandSetupGuide(
            id = "sony_bravia",
            brand = "Sony Bravia",
            menuPath = "Settings > System > About > Android TV OS build",
            steps = listOf(
                "Open Settings > System > About and scroll to Android TV OS build.",
                "Click Build 7 times to unlock Developer options.",
                "Open Settings > System > Developer options and enable 'ADB debugging'.",
                "If prompted on LAN, accept 'Always allow from this computer'.",
            ),
            tips = "Older Bravia models place About under Settings > Device Preferences > About.",
        ),
        BrandSetupGuide(
            id = "tcl",
            brand = "TCL Google TV / Android TV",
            menuPath = "Settings > System > About > Android TV OS build",
            steps = listOf(
                "Open Settings > System > About (or Device Preferences > About).",
                "Tap 'Android TV OS build' 7 times.",
                "Enable 'USB debugging' / 'Network debugging' under Developer options.",
                "Confirm the RSA prompt with your remote.",
            ),
            tips = "Some TCL firmwares disable ADB after standby unless 'Networked standby' is on.",
        ),
        BrandSetupGuide(
            id = "hisense",
            brand = "Hisense",
            menuPath = "Settings > System > About > Build",
            steps = listOf(
                "Navigate to Settings > System > About > Android TV OS build.",
                "Press OK 7 times to enable Developer options.",
                "Turn on 'USB debugging' and 'Wireless debugging' if listed.",
                "Restart the TV once if port 5555 does not appear right away.",
            ),
        ),
        BrandSetupGuide(
            id = "philips",
            brand = "Philips Android TV / Google TV",
            menuPath = "Settings > Android Settings > Device Preferences > About > Build",
            steps = listOf(
                "Open Settings > System (or Device Preferences) > About > Build.",
                "Press OK 7 times until Developer mode is enabled.",
                "Return to Developer options and enable 'USB debugging'.",
                "Accept the 'Allow USB debugging?' dialog on screen.",
            ),
        ),
        BrandSetupGuide(
            id = "xiaomi",
            brand = "Xiaomi / Mi Box / TV Stick",
            menuPath = "Settings > Device Preferences > About > Build",
            steps = listOf(
                "Open Settings > Device Preferences > About > Build.",
                "Click Build 7 times.",
                "In Developer options, enable 'USB debugging'.",
                "Allow the connection prompt from this device.",
            ),
            tips = "If using Mi TV Stick over Wi-Fi, turn off USB power-saving modes during pairing.",
        ),
        BrandSetupGuide(
            id = "nvidia_shield",
            brand = "NVIDIA Shield TV",
            menuPath = "Settings > Device Preferences > About > Build",
            steps = listOf(
                "Open Settings > Device Preferences > About > Build.",
                "Press OK 7 times to unlock Developer options.",
                "Open Developer options and enable 'Network debugging'.",
                "Approve the authorization dialog shown on screen.",
            ),
            tips = "NVIDIA Shield natively exposes TCP ADB on port 5555 when Network debugging is on.",
        ),
        BrandSetupGuide(
            id = "fire_tv",
            brand = "Amazon Fire TV",
            menuPath = "Settings > My Fire TV > About > Your Fire TV",
            steps = listOf(
                "Open Settings > My Fire TV > About.",
                "Select your Fire TV device name and press Select 7 times.",
                "Go back to My Fire TV > Developer options.",
                "Turn on 'ADB debugging' and approve the RSA prompt.",
            ),
            tips = "Fire TV also supports 'Install unknown apps' inside Developer options for sideloading.",
        ),
    )

    fun findForManufacturer(manufacturer: String): BrandSetupGuide {
        val norm = manufacturer.trim().lowercase()
        return guides.firstOrNull { g ->
            norm.isNotEmpty() && (
                g.brand.lowercase().contains(norm) ||
                    (norm.contains("amazon") && g.id == "fire_tv") ||
                    (norm.contains("google") && g.id == "google_tv")
                )
        } ?: guides.first()
    }
}
