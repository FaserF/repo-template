// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import de.faserf.mesh.MeshActivityState
import de.faserf.mesh.MeshDevice
import de.faserf.mesh.MeshHandoffKind
import de.faserf.mesh.MeshPlatform
import de.faserf.mesh.sortMeshDevices
import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopMeshConnectTest {
    @Test
    fun `mesh device sorting places local first then online then offline`() {
        val devices = listOf(
            MeshDevice("tv-off", "Bedroom TV", MeshPlatform.ANDROID_TV, online = false),
            MeshDevice("web-1", "Web Tab", MeshPlatform.WEB_PWA, online = true),
            MeshDevice("pc-1", "Notebook", MeshPlatform.WINDOWS_DESKTOP, online = true, isLocal = true),
            MeshDevice(
                "phone-1",
                "Alpha Phone",
                MeshPlatform.ANDROID_PHONE,
                online = true,
                activeActivity = MeshActivityState("music_hub", MeshHandoffKind.MUSIC_AUDIO, "Song"),
            ),
        )
        val sorted = sortMeshDevices(devices)
        assertEquals(listOf("pc-1", "phone-1", "web-1", "tv-off"), sorted.map { it.deviceId })
    }
}
