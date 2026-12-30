package com.plantaoalerta.service

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.plantaoalerta.data.repository.PlantaoRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Atalho Rápido na Central de Controle (Quick Settings Tile) para
 * Pausar / Retomar o monitoramento do PlantãoAlerta com 1 toque.
 */
@AndroidEntryPoint
class PlantaoTileService : TileService() {

    @Inject
    lateinit var repository: PlantaoRepository

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        refreshTileFromSettings()
    }

    override fun onClick() {
        super.onClick()
        tileScope.launch {
            val updated = repository.updateSettings { current ->
                current.copy(isMonitoringEnabled = !current.isMonitoringEnabled)
            }
            applyTileUi(updated.appDisplayName, updated.isMonitoringEnabled, updated.isWithinQuietHours())
        }
    }

    private fun refreshTileFromSettings() {
        tileScope.launch {
            val settings = repository.getSettings()
            applyTileUi(settings.appDisplayName, settings.isMonitoringEnabled, settings.isWithinQuietHours())
        }
    }

    private fun applyTileUi(appName: String, isEnabled: Boolean, isQuietNow: Boolean) {
        val tile = qsTile ?: return
        tile.label = appName.ifBlank { "PlantãoAlerta" }
        tile.state = if (isEnabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !isEnabled -> "Pausado"
                isQuietNow -> "Silêncio agendado"
                else -> "Monitorando"
            }
        }
        tile.updateTile()
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    companion object {
        fun requestRefresh(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, PlantaoTileService::class.java)
                )
            }
        }
    }
}
