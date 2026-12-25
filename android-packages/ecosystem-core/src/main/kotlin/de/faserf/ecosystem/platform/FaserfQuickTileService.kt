// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.platform

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Immutable visual state rendered into a Pixel Quick Settings [Tile]. */
data class QuickTileUiState(
    val label: CharSequence,
    val subtitle: CharSequence = "",
    val state: Int = Tile.STATE_INACTIVE,
    val contentDescription: CharSequence? = null,
)

/**
 * Lightweight reusable [TileService] helper base class for Pixel Quick Settings tiles.
 * Subclasses implement [currentTileState] and [onTileTap], while state rendering and API 34+
 * activity collapse handling stay centralized.
 */
abstract class FaserfQuickTileService : TileService() {
    abstract fun currentTileState(): QuickTileUiState

    abstract fun onTileTap()

    override fun onStartListening() {
        super.onStartListening()
        renderState()
    }

    override fun onClick() {
        super.onClick()
        onTileTap()
        renderState()
    }

    protected fun renderState(overrideState: QuickTileUiState? = null) {
        val tile = qsTile ?: return
        val ui = overrideState ?: currentTileState()
        tile.label = ui.label
        tile.state = ui.state
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = ui.subtitle
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && ui.contentDescription != null) {
            tile.contentDescription = ui.contentDescription
        }
        tile.updateTile()
    }

    protected fun launchAndCollapse(intent: Intent, requestCode: Int = 0) {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(this, requestCode, intent, flags)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
