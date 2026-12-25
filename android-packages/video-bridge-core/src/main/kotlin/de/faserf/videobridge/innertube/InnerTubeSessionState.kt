// SPDX-License-Identifier: MIT
package de.faserf.videobridge.innertube

/**
 * Immutable snapshot of mutable InnerTube session parameters used across client requests.
 */
data class InnerTubeSessionSnapshot(
    val visitorData: String? = null,
    val signatureTimestamp: Int = YouTubeClientProfiles.DEFAULT_SIGNATURE_TIMESTAMP,
    val poToken: String? = null,
    val gl: String = "US",
    val hl: String = "en",
)

/**
 * Thread-safe state helper tracking `visitorData`, `signatureTimestamp`, and `poToken`
 * across InnerTube client invocations.
 */
class InnerTubeSessionState(
    initialVisitorData: String? = null,
    initialSignatureTimestamp: Int = YouTubeClientProfiles.DEFAULT_SIGNATURE_TIMESTAMP,
    initialPoToken: String? = null,
    gl: String = "US",
    hl: String = "en",
) {
    private val lock = Any()
    private var state = InnerTubeSessionSnapshot(
        visitorData = initialVisitorData?.trim()?.ifEmpty { null },
        signatureTimestamp = initialSignatureTimestamp.takeIf { it > 0 }
            ?: YouTubeClientProfiles.DEFAULT_SIGNATURE_TIMESTAMP,
        poToken = initialPoToken?.trim()?.ifEmpty { null },
        gl = gl.trim().ifEmpty { "US" }.uppercase(),
        hl = hl.trim().ifEmpty { "en" },
    )

    fun current(): InnerTubeSessionSnapshot = synchronized(lock) { state }

    fun updateVisitorData(visitorData: String?) = synchronized(lock) {
        state = state.copy(visitorData = visitorData?.trim()?.ifEmpty { null })
    }

    fun updateSignatureTimestamp(signatureTimestamp: Int) = synchronized(lock) {
        if (signatureTimestamp > 0) {
            state = state.copy(signatureTimestamp = signatureTimestamp)
        }
    }

    fun updatePoToken(poToken: String?) = synchronized(lock) {
        state = state.copy(poToken = poToken?.trim()?.ifEmpty { null })
    }

    fun updateLocale(gl: String, hl: String) = synchronized(lock) {
        state = state.copy(
            gl = gl.trim().ifEmpty { "US" }.uppercase(),
            hl = hl.trim().ifEmpty { "en" },
        )
    }

    fun reset() = synchronized(lock) {
        state = InnerTubeSessionSnapshot(gl = state.gl, hl = state.hl)
    }
}
