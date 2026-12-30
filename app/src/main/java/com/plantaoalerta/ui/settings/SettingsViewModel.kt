package com.plantaoalerta.ui.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.plantaoalerta.data.local.backup.RulesBackupManager
import com.plantaoalerta.data.local.db.PausedRuleEntity
import com.plantaoalerta.data.local.prefs.SecurePreferencesManager
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.service.AlarmForegroundService
import com.plantaoalerta.service.ExactAlarmScheduler
import com.plantaoalerta.service.PlantaoTileService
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

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val activePausedRules: List<PausedRuleEntity> = emptyList(),
    val hasApiKeyConfigured: Boolean = false,
    val hasUnlockPinConfigured: Boolean = false,
    val feedbackMessage: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: PlantaoRepository,
    private val securePrefs: SecurePreferencesManager,
    private val backupManager: RulesBackupManager,
    private val exactAlarmScheduler: ExactAlarmScheduler
) : ViewModel() {

    private val secretRefreshTick = MutableStateFlow(0)
    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.settingsFlow,
        repository.observeActivePausedRules(),
        secretRefreshTick,
        _feedbackMessage
    ) { settings, pausedRules, _, feedback ->
        SettingsUiState(
            settings = settings,
            activePausedRules = pausedRules,
            hasApiKeyConfigured = securePrefs.hasApiKey(),
            hasUnlockPinConfigured = securePrefs.hasUnlockPin(),
            feedbackMessage = feedback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(
            hasApiKeyConfigured = securePrefs.hasApiKey(),
            hasUnlockPinConfigured = securePrefs.hasUnlockPin()
        )
    )

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            val updated = repository.updateSettings(transform)
            PlantaoTileService.requestRefresh(context)
            if (updated.quietWindows.any { it.enabled }) {
                exactAlarmScheduler.scheduleNextQuietHoursSync()
            }
        }
    }

    fun saveApiKey(rawKey: String) {
        securePrefs.saveApiKey(rawKey)
        secretRefreshTick.value += 1
        _feedbackMessage.value = "API Key salva com criptografia Android Keystore."
    }

    fun clearApiKey() {
        securePrefs.clearApiKey()
        secretRefreshTick.value += 1
        _feedbackMessage.value = "API Key removida."
    }

    fun saveUnlockPin(rawPin: String) {
        val digits = rawPin.filter { it.isDigit() }
        if (digits.length < 4) {
            _feedbackMessage.value = "O PIN deve conter pelo menos 4 dígitos."
            return
        }
        securePrefs.saveUnlockPin(digits)
        secretRefreshTick.value += 1
        _feedbackMessage.value = "PIN salvo localmente com criptografia Android Keystore."
    }

    fun clearUnlockPin() {
        securePrefs.clearUnlockPin()
        updateSettings { it.copy(autoPinUnlockEnabled = false) }
        secretRefreshTick.value += 1
        _feedbackMessage.value = "PIN removido e desbloqueio automático desativado."
    }

    fun removePausedRule(ruleId: Long) {
        viewModelScope.launch {
            repository.removePausedRule(ruleId)
            exactAlarmScheduler.cancelRuleResume(ruleId)
            PlantaoTileService.requestRefresh(context)
        }
    }

    fun triggerTestAlarm() {
        AlarmForegroundService.triggerTestAlarm(context)
    }

    fun exportRules(uri: Uri) {
        viewModelScope.launch {
            val result = backupManager.exportToUri(uri)
            _feedbackMessage.value = result.fold(
                onSuccess = { "Regras exportadas com sucesso (API Key e PIN omitidos por segurança)." },
                onFailure = { "Falha ao exportar: ${it.message}" }
            )
        }
    }

    fun importRules(uri: Uri) {
        viewModelScope.launch {
            val result = backupManager.importFromUri(uri)
            _feedbackMessage.value = result.fold(
                onSuccess = {
                    PlantaoTileService.requestRefresh(context)
                    "Regras importadas com sucesso!"
                },
                onFailure = { "Falha ao importar JSON: ${it.message}" }
            )
        }
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
    }
}
