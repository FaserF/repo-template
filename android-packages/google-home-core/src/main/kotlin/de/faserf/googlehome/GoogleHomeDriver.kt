// SPDX-License-Identifier: MIT
package de.faserf.googlehome

import kotlinx.coroutines.flow.StateFlow

/**
 * Platform-agnostic Google Home driver contract implemented by:
 * - Phone/Tablet GMS Home SDK adapter (`AndroidGoogleHomeSdkDriver`)
 * - Cross-device companion relay driver (`GoogleHomeRelayDriver`)
 * - Optional Home Assistant fallback adapter
 */
interface GoogleHomeDriver {
    val structuresFlow: StateFlow<List<GoogleHomeStructure>>
    val automationsFlow: StateFlow<List<GoogleHomeAutomation>>
    val cameraEventsFlow: StateFlow<List<CameraEventEntry>>
    val capabilities: StateFlow<GoogleHomeCapabilities>

    suspend fun executeCommand(command: GoogleHomeCommand): GoogleHomeCommandResult

    suspend fun triggerAutomation(automationId: String): GoogleHomeCommandResult

    suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation>

    suspend fun startCommissioning(setupPayload: String? = null): GoogleHomeCommandResult
}
