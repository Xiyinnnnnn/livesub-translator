package dev.davidv.translator.livesub.tile

import android.content.Intent
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.ContextCompat
import dev.davidv.translator.R
import dev.davidv.translator.livesub.capture.RootCaptureClient
import dev.davidv.translator.livesub.model.ModelManager
import dev.davidv.translator.livesub.service.SubtitleService

class SubtitleTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile(if (SubtitleService.isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE)
    }

    override fun onClick() {
        super.onClick()
        if (SubtitleService.isRunning) {
            startService(Intent(this, SubtitleService::class.java).apply {
                action = SubtitleService.ACTION_STOP
            })
            updateTile(Tile.STATE_INACTIVE)
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, getString(R.string.livesub_err_no_overlay), Toast.LENGTH_SHORT).show()
            updateTile(Tile.STATE_INACTIVE)
            return
        }

        if (!RootCaptureClient.hasRoot()) {
            Toast.makeText(this, getString(R.string.livesub_err_no_root), Toast.LENGTH_LONG).show()
            updateTile(Tile.STATE_INACTIVE)
            return
        }

        if (!ModelManager(this).checkModels().isComplete) {
            Toast.makeText(this, getString(R.string.livesub_err_no_models), Toast.LENGTH_LONG).show()
            updateTile(Tile.STATE_INACTIVE)
            return
        }

        ContextCompat.startForegroundService(
            this,
            Intent(this, SubtitleService::class.java).apply {
                action = SubtitleService.ACTION_START
            }
        )
        updateTile(Tile.STATE_ACTIVE)
    }

    private fun updateTile(newState: Int) {
        qsTile?.let { tile ->
            tile.state = newState
            tile.label = getString(R.string.tile_subtitle_label)
            tile.updateTile()
        }
    }
}
