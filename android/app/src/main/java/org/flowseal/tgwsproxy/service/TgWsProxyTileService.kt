package org.flowseal.tgwsproxy.service

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.flowseal.tgwsproxy.util.SettingsManager

@RequiresApi(Build.VERSION_CODES.N)
class TgWsProxyTileService : TileService() {

    private var tileScope: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        tileScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        tileScope = scope
        scope.launch {
            TgWsProxyService.isRunning.collectLatest { running ->
                updateTileState(running)
            }
        }
        scope.launch {
            TgWsProxyService.statsFlow.collectLatest { stats ->
                if (TgWsProxyService.isRunning.value) {
                    updateTileState(true, stats.active)
                }
            }
        }
    }

    override fun onStopListening() {
        tileScope?.cancel()
        tileScope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val isRunning = TgWsProxyService.isRunning.value
        val intent = Intent(this, TgWsProxyService::class.java).apply {
            if (isRunning) {
                action = TgWsProxyService.ACTION_STOP
            } else {
                action = TgWsProxyService.ACTION_START
                putExtra(TgWsProxyService.EXTRA_PORT, SettingsManager.getPort(this@TgWsProxyTileService))
                putExtra(TgWsProxyService.EXTRA_SECRET, SettingsManager.getSecret(this@TgWsProxyTileService))
                putExtra(TgWsProxyService.EXTRA_DOMAIN, SettingsManager.getDomain(this@TgWsProxyTileService))
            }
        }

        try {
            if (isRunning) {
                startService(intent)
            } else {
                ContextCompat.startForegroundService(this, intent)
            }
        } catch (e: RuntimeException) {
            android.util.Log.w("TgWsProxyTileService", "Failed to toggle service from tile: ${e.message}")
            updateTileState(TgWsProxyService.isRunning.value)
        }
    }

    private fun updateTileState(running: Boolean, activeConnections: Int = TgWsProxyService.statsFlow.value.active) {
        val tile = qsTile ?: return
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (running) "TG Proxy: ВКЛ" else "TG Proxy: ВЫКЛ"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (running) {
                "127.0.0.1:${SettingsManager.getPort(this)} • $activeConnections соед."
            } else {
                "Остановлен"
            }
        }
        tile.updateTile()
    }
}
