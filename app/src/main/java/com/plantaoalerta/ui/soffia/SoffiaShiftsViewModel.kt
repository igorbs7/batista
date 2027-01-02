package com.plantaoalerta.ui.soffia

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.plantaoalerta.data.local.db.SoffiaShiftEntity
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.soffia.SoffiaAppLauncher
import com.plantaoalerta.soffia.SoffiaRuntimeState
import com.plantaoalerta.soffia.SoffiaSyncResult
import com.plantaoalerta.soffia.SoffiaWebMonitor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SoffiaVisualFilter(val label: String) {
    ALL("Todos"),
    CESSAO_ONLY("Apenas Cessões"),
    TROCA_ONLY("Apenas Trocas"),
    COMPATIBLE_ONLY("Compatíveis com meus filtros")
}

data class SoffiaShiftsUiState(
    val settings: AppSettings = AppSettings(),
    val runtime: SoffiaRuntimeState = SoffiaRuntimeState(),
    val visualFilter: SoffiaVisualFilter = SoffiaVisualFilter.ALL,
    val allShifts: List<SoffiaShiftEntity> = emptyList(),
    val filteredShifts: List<SoffiaShiftEntity> = emptyList(),
    val isSyncingNow: Boolean = false
)

@HiltViewModel
class SoffiaShiftsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: PlantaoRepository,
    private val soffiaWebMonitor: SoffiaWebMonitor,
    private val soffiaAppLauncher: SoffiaAppLauncher
) : ViewModel() {

    private val selectedFilter = MutableStateFlow(SoffiaVisualFilter.ALL)
    private val _lastSyncEvent = MutableStateFlow<SoffiaSyncResult?>(null)
    val lastSyncEvent: StateFlow<SoffiaSyncResult?> = _lastSyncEvent.asStateFlow()

    val uiState: StateFlow<SoffiaShiftsUiState> = combine(
        repository.settingsFlow,
        soffiaWebMonitor.runtimeState,
        repository.observeSoffiaActiveShifts(),
        selectedFilter,
        soffiaWebMonitor.isSyncing
    ) { settings, runtime, shifts, filter, syncing ->
        val visible = when (filter) {
            SoffiaVisualFilter.ALL -> shifts
            SoffiaVisualFilter.CESSAO_ONLY -> shifts.filter { it.modalidade == "CESSAO" }
            SoffiaVisualFilter.TROCA_ONLY -> shifts.filter { it.modalidade == "TROCA" }
            SoffiaVisualFilter.COMPATIBLE_ONLY -> shifts.filter { it.matchesUserFilter }
        }
        SoffiaShiftsUiState(
            settings = settings,
            runtime = runtime.copy(
                lastSyncMillis = maxOf(runtime.lastSyncMillis, settings.soffiaLastSyncMillis),
                lastLoginMillis = maxOf(runtime.lastLoginMillis, settings.soffiaLastLoginMillis),
                activeShiftsCount = shifts.size
            ),
            visualFilter = filter,
            allShifts = shifts,
            filteredShifts = visible,
            isSyncingNow = syncing
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SoffiaShiftsUiState()
    )

    fun selectVisualFilter(filter: SoffiaVisualFilter) {
        selectedFilter.value = filter
    }

    fun onScreenResumed() {
        if (soffiaWebMonitor.consumeDirectSyncOnReturn()) {
            viewModelScope.launch {
                _lastSyncEvent.value = soffiaWebMonitor.runSyncCycle(
                    isManual = true,
                    directFromConcluir = true
                )
            }
        }
    }

    fun testConnectionAndSync() {
        viewModelScope.launch {
            _lastSyncEvent.value = soffiaWebMonitor.runSyncCycle(
                isManual = true,
                directFromConcluir = false
            )
        }
    }

    fun consumeSyncEvent() {
        _lastSyncEvent.value = null
    }

    fun openSoffia(callerContext: Context, forceWebView: Boolean = false) {
        viewModelScope.launch {
            val settings = repository.getSettings()
            soffiaAppLauncher.openSoffia(callerContext, settings, forceInternalWebView = forceWebView)
        }
    }
}
