package com.plantaoalerta.ui.history

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.plantaoalerta.data.local.db.IgnoredMessageEntity
import com.plantaoalerta.data.local.db.ShiftAlertEntity
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.domain.filter.TextNormalizer
import com.plantaoalerta.domain.model.AlertActionTaken
import com.plantaoalerta.domain.model.SourceFilterMode
import com.plantaoalerta.service.NotificationListenerStateMonitor
import com.plantaoalerta.shizuku.ShizukuListenerDiagnostic
import com.plantaoalerta.shizuku.ShizukuManager
import com.plantaoalerta.shizuku.ShizukuStatusSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val availableShifts: List<String> = emptyList(),
    val shizukuStatus: ShizukuStatusSnapshot = ShizukuStatusSnapshot(),
    val shizukuDiagnostic: ShizukuListenerDiagnostic? = null,
    val isRunningShizukuDiagnostic: Boolean = false
)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: PlantaoRepository,
    private val shizukuManager: ShizukuManager,
    private val listenerStateMonitor: NotificationListenerStateMonitor
) : ViewModel() {

    private val filterState = MutableStateFlow(HistoryFilterState())
    private val _shizukuDiagnostic = MutableStateFlow<ShizukuListenerDiagnostic?>(null)
    private val _isRunningDiagnostic = MutableStateFlow(false)
    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    private val diagnosticFlow = combine(
        shizukuManager.status,
        _shizukuDiagnostic,
        _isRunningDiagnostic
    ) { status, diag, running -> Triple(status, diag, running) }

    val uiState: StateFlow<HistoryUiState> = combine(
        repository.observeShiftHistory(),
        repository.observeIgnoredMessages(),
        filterState,
        diagnosticFlow
    ) { allAlerts, ignored, filter, diagTuple ->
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
            availableShifts = shifts,
            shizukuStatus = diagTuple.first,
            shizukuDiagnostic = diagTuple.second,
            isRunningShizukuDiagnostic = diagTuple.third
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HistoryUiState(shizukuStatus = shizukuManager.status.value)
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

    /**
     * Ação rápida "Alarme falso" -> Opção 1:
     * Remove o grupo/remetente da Whitelist (se estiver no modo Whitelist) e o adiciona na Blacklist.
     */
    fun blockGroupFromFalseAlarm(groupTitle: String) {
        val cleanGroup = groupTitle.trim()
        if (cleanGroup.isBlank()) return
        val normTarget = TextNormalizer.normalize(cleanGroup)

        viewModelScope.launch {
            val updated = repository.updateSettings { current ->
                val filteredWhitelist = current.whitelistedGroups.filterNot { entry ->
                    val normEntry = TextNormalizer.normalize(entry)
                    normEntry == normTarget || normTarget.contains(normEntry)
                }
                val updatedBlacklist = if (current.blacklistedGroups.any { TextNormalizer.normalize(it) == normTarget }) {
                    current.blacklistedGroups
                } else {
                    current.blacklistedGroups + cleanGroup
                }
                current.copy(
                    whitelistedGroups = filteredWhitelist,
                    blacklistedGroups = updatedBlacklist
                )
            }

            _feedbackMessage.value = when (updated.sourceFilterMode) {
                SourceFilterMode.WHITELIST -> "\"$cleanGroup\" removido da Whitelist (e adicionado à Blacklist)."
                SourceFilterMode.BLACKLIST -> "\"$cleanGroup\" adicionado à Blacklist de grupos."
            }
        }
    }

    /**
     * Ação rápida "Alarme falso" -> Opção 2:
     * Adiciona uma palavra/frase diretamente à Blacklist de exclusões sem sair do Histórico.
     */
    fun addBlacklistTermFromFalseAlarm(rawTerm: String) {
        val term = rawTerm.trim()
        if (term.isBlank()) return
        val normTerm = TextNormalizer.normalize(term)

        viewModelScope.launch {
            repository.updateSettings { current ->
                val exists = current.blacklistKeywords.any { TextNormalizer.normalize(it) == normTerm }
                if (exists) current else current.copy(blacklistKeywords = current.blacklistKeywords + term)
            }
            _feedbackMessage.value = "Termo \"$term\" adicionado à lista negativa (Blacklist)."
        }
    }

    /**
     * Pré-sugere termos relevantes da mensagem para facilitar a inclusão na Blacklist em 1 toque.
     */
    fun suggestNegativeTerms(message: String): List<String> {
        val stopwords = setOf(
            "para", "com", "sem", "que", "uma", "uns", "umas", "dos", "das", "nos", "nas",
            "pelo", "pela", "hoje", "amanha", "quem", "como", "mais", "muito", "esta", "esse",
            "essa", "isso", "aqui", "voce", "alguem", "passo", "passando", "plantao", "vaga"
        )
        return message
            .split(Regex("[\\s,.;:!?()\\[\\]\"']+"))
            .map { it.trim() }
            .filter { token ->
                val norm = TextNormalizer.normalize(token)
                norm.length >= 4 && norm !in stopwords && norm.any { it.isLetter() }
            }
            .distinctBy { TextNormalizer.normalize(it) }
            .take(8)
    }

    /**
     * Executa diagnóstico via Shizuku (`dumpsys notification`) para confirmar se o
     * NotificationListenerService está realmente vinculado no NotificationManagerService.
     */
    fun runShizukuListenerDiagnostic() {
        viewModelScope.launch {
            _isRunningDiagnostic.value = true
            try {
                shizukuManager.refreshStatus()
                _shizukuDiagnostic.value = shizukuManager.diagnoseNotificationListener()
            } finally {
                _isRunningDiagnostic.value = false
            }
        }
    }

    /**
     * Reconecta o NotificationListenerService em 1 toque (via Shizuku `allow_listener` + `requestRebind`
     * quando disponível, ou via `requestRebind()` padrão como fallback).
     */
    fun reconnectNotificationListenerOneTap() {
        viewModelScope.launch {
            if (shizukuManager.isReady()) {
                val res = shizukuManager.applyAllPermissionsOneClick(includeAccessibility = false)
                _feedbackMessage.value = res.summary
                _shizukuDiagnostic.value = shizukuManager.diagnoseNotificationListener()
            } else {
                val ok = listenerStateMonitor.requestRebind(context)
                _feedbackMessage.value = if (ok) {
                    "Reconexão solicitada ao Android via requestRebind()."
                } else {
                    "Não foi possível reconectar automaticamente."
                }
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearShiftHistory() }
    }

    fun clearIgnoredLog() {
        viewModelScope.launch { repository.clearIgnoredLog() }
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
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
