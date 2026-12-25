// SPDX-License-Identifier: MIT
package de.faserf.agy.model

/**
 * Lightweight Paseo / Code Agent worker surfaced alongside Antigravity nodes
 * in the unified Antigravity virtual app.
 */
data class AgyPaseoWorker(
    val id: String,
    val title: String,
    val status: String = "unknown",
    val node: String = "",
    val repo: String = "",
)
