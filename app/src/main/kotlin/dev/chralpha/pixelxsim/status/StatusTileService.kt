package dev.chralpha.pixelxsim.status

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.chralpha.pixelxsim.BuildConfig
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.ipc.DaemonConnectionHolder
import dev.chralpha.pixelxsim.ipc.DaemonConnectionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Quick Settings tile for backup calling. It reads the daemon's cached status only while the panel shows it, so it
 * costs nothing in the background; a tap toggles automatic repair or, when that is not possible, opens the app.
 */
class StatusTileService : TileService() {
    private val scope = MainScope()
    private var job: Job? = null
    private var model: TileModel? = null

    override fun onStartListening() {
        super.onStartListening()
        update()
    }

    override fun onStopListening() {
        job?.cancel()
        super.onStopListening()
    }

    override fun onClick() {
        val current = model
        if (current?.toggles != true) {
            openApp()
            return
        }
        val enable = current.state != TileState.ACTIVE
        // Automatic repair changes system settings, so a locked device asks for the user first.
        val toggle = Runnable { toggleAutoRepair(enable) }
        if (isLocked) unlockAndRun(toggle) else toggle.run()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Reads the daemon's cached status off the main thread and renders it. */
    private fun update() {
        job?.cancel()
        job =
            scope.launch {
                val next = withContext(Dispatchers.IO) { read() }
                model = next
                render(next)
            }
    }

    /** Not tied to [job]: closing the panel right after the tap must not drop the toggle. */
    private fun toggleAutoRepair(enable: Boolean) {
        scope.launch(Dispatchers.IO) {
            (DaemonConnectionHolder.state.value as? DaemonConnectionState.Connected)
                ?.daemon
                ?.let { daemon -> runCatching { daemon.setWatchdogEnabled(enable) } }
            withContext(Dispatchers.Main) { update() }
        }
    }

    private suspend fun read(): TileModel {
        if (DaemonConnectionHolder.state.value !is DaemonConnectionState.Connected) {
            DaemonConnectionHolder.probeRunningDaemon()
            DaemonConnectionHolder.awaitConnected(PROBE_WAIT_MS)
        }
        val connected = DaemonConnectionHolder.state.value as? DaemonConnectionState.Connected
        val snapshot =
            connected?.let { runCatching { StatusJsonCodec.decodeSnapshot(it.daemon.getStatusJson()) }.getOrNull() }
        return tileModel(snapshot, connected?.versionCode == BuildConfig.VERSION_CODE)
    }

    private fun render(model: TileModel) {
        val tile = qsTile ?: return
        tile.state =
            when (model.state) {
                TileState.ACTIVE -> Tile.STATE_ACTIVE
                TileState.INACTIVE -> Tile.STATE_INACTIVE
                TileState.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
            }
        tile.subtitle = getString(model.subtitle)
        tile.updateTile()
    }

    // The Intent overload is the only one before API 34; it throws only from API 34 on, which takes the other branch.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = appLaunchIntent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private companion object {
        const val PROBE_WAIT_MS = 1_500L
    }
}
