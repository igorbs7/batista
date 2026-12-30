package com.plantaoalerta.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.plantaoalerta.data.local.db.IgnoredMessageEntity
import com.plantaoalerta.data.local.db.ShiftAlertEntity
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.domain.model.AlertActionTaken
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

enum class DateFilterOption(val label: String) {
    TODAY("Hoje"),
    LAST_7_DAYS("7 dias"),
    LAST_30_DAYS("30 dias"),
    ALL("Todos")
}

data class HistoryFilterState(
    val searchQuery: String = "",
    val dateFilter: DateFilterOption = DateFilterOption.ALL,
    val selectedShift: String? = null,
    val selectedAction: AlertActionTaken? = null
)

data class HistoryUiState(
    val filter: HistoryFilterState = HistoryFilterState(),
    val alerts: List<ShiftAlertEntity> = emptyList(),
    val totalAlertsCount: Int = 0,
    val ignoredMessages: List<IgnoredMessageEntity> = emptyList(),
    val availableShifts: List<String> = emptyList()
)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val repository: PlantaoRepository
) : ViewModel() {

    private val filterState = MutableStateFlow(HistoryFilterState())

    val uiState: StateFlow<HistoryUiState> = combine(
        repository.observeShiftHistory(),
        repository.observeIgnoredMessages(),
        filterState
    ) { allAlerts, ignored, filter ->
        val filteredAlerts = allAlerts.filter { alert ->
            matchesDate(alert.timestamp, filter.dateFilter) &&
                matchesSearch(alert, filter.searchQuery) &&
                (filter.selectedShift == null || alert.detectedShift.contains(filter.selectedShift, ignoreCase = true)) &&
                (filter.selectedAction == null || alert.actionTaken == filter.selectedAction)
        }

        val shifts = allAlerts
            .flatMap { it.detectedShift.split("/").map { s -> s.trim() } }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()

        HistoryUiState(
            filter = filter,
            alerts = filteredAlerts,
            totalAlertsCount = allAlerts.size,
            ignoredMessages = ignored,
            availableShifts = shifts
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HistoryUiState()
    )

    fun updateSearch(query: String) {
        filterState.update { it.copy(searchQuery = query) }
    }

    fun updateDateFilter(option: DateFilterOption) {
        filterState.update { it.copy(dateFilter = option) }
    }

    fun toggleShiftFilter(shift: String?) {
        filterState.update { current ->
            current.copy(selectedShift = if (current.selectedShift == shift) null else shift)
        }
    }

    fun toggleActionFilter(action: AlertActionTaken?) {
        filterState.update { current ->
            current.copy(selectedAction = if (current.selectedAction == action) null else action)
        }
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearShiftHistory() }
    }

    fun clearIgnoredLog() {
        viewModelScope.launch { repository.clearIgnoredLog() }
    }

    private fun matchesDate(timestamp: Long, option: DateFilterOption): Boolean {
        if (option == DateFilterOption.ALL) return true
        val now = System.currentTimeMillis()
        val cutoff = when (option) {
            DateFilterOption.TODAY -> Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            DateFilterOption.LAST_7_DAYS -> now - 7L * 24 * 60 * 60 * 1000L
            DateFilterOption.LAST_30_DAYS -> now - 30L * 24 * 60 * 60 * 1000L
            DateFilterOption.ALL -> 0L
        }
        return timestamp >= cutoff
    }

    private fun matchesSearch(alert: ShiftAlertEntity, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return alert.groupTitle.contains(q, ignoreCase = true) ||
            alert.senderName.contains(q, ignoreCase = true) ||
            alert.originalMessage.contains(q, ignoreCase = true) ||
            alert.detectedShift.contains(q, ignoreCase = true) ||
            alert.detectedCategory.contains(q, ignoreCase = true)
    }
}
