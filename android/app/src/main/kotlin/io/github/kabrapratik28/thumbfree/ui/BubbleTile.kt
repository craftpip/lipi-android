package io.github.kabrapratik28.thumbfree.ui

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.kabrapratik28.thumbfree.app.AppGraph

/** The quick settings tile: on while the bubble shows; a tap puts it away or brings it back. */
class BubbleTile : TileService() {
    override fun onStartListening() = paint()

    override fun onClick() {
        val hidden = !AppGraph.settings.bubbleHidden
        AppGraph.settings.bubbleHidden = hidden
        if (hidden) runCatching { AppGraph.ports.markHidden() }
        runCatching { AppGraph.ports.bubbleSettingsChanged() } // the accessibility service may not run
        AppGraph.bubbleMoved()
        paint()
    }

    private fun paint() {
        val tile = qsTile ?: return
        tile.state = if (AppGraph.settings.bubbleHidden) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        tile.updateTile()
    }

    companion object {
        /** Asks the system to read the tile again after a change made elsewhere. */
        fun refresh(context: Context) =
            requestListeningState(context, ComponentName(context, BubbleTile::class.java))
    }
}
