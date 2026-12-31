package com.plantaoalerta.ui.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.plantaoalerta.data.local.backup.RulesBackupManager
import com.plantaoalerta.data.local.db.PausedRuleEntity
import com.plantaoalerta.data.local.prefs.SecurePreferencesManager
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.domain.ai.CloudModelCatalogService
import com.plantaoalerta.domain.ai.DeviceResourceChecker
import com.plantaoalerta.domain.ai.DeviceResourceSnapshot
import com.plantaoalerta.domain.ai.LocalLlmEngine
import com.plantaoalerta.domain.ai.LocalModelCatalogManager
import com.plantaoalerta.domain.ai.LocalModelDownloadState
import com.plantaoalerta.domain.ai.dto.LocalModelItemDto
import com.plantaoalerta.domain.filter.AiClassifierClient
import com.plantaoalerta.domain.model.AiConnectionTestResult
import com.plantaoalerta.domain.model.AiProvider
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.service.AlarmForegroundService
import com.plantaoalerta.service.ExactAlarmScheduler
import com.plantaoalerta.service.NotificationListenerStateMonitor
import com.plantaoalerta.service.PlantaoTileService
import com.plantaoalerta.shizuku.ShizukuCommandBatchResult
import com.plantaoalerta.shizuku.ShizukuManager
import com.plantaoalerta.shizuku.ShizukuStatusSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AiManagementState(
    val availableCloudModels: List<String> = emptyList(),
    val isFetchingCloudModels: Boolean = false,
    val localCatalog: List<LocalModelItemDto> = emptyList(),
    val localDownloadStates: Map<String, LocalModelDownloadState> = emptyMap(),
    val isRefreshingLocalCatalog: Boolean = false,
    val loadedLocalModelInRam: String? = null,
    val deviceResources: DeviceResourceSnapshot = DeviceResourceSnapshot(0, 0, false, 0),
    val isTestingConnection: Boolean = false,
    val connectionTestResult: AiConnectionTestResult? = null
)

data class ShizukuUiState(
    val snapshot: ShizukuStatusSnapshot = ShizukuStatusSnapshot(),
    val isBusy: Boolean = false,
    val lastResult: ShizukuCommandBatchResult? = null
)

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val activePausedRules: List<PausedRuleEntity> = emptyList(),
    val hasApiKeyConfigured: Boolean = false,
    val hasUnlockPinConfigured: Boolean = false,
    val isNotificationListenerConnected: Boolean = false,
    val feedbackMessage: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: PlantaoRepository,
    private val securePrefs: SecurePreferencesManager,
    private val backupManager: RulesBackupManager,
    private val exactAlarmScheduler: ExactAlarmScheduler,
    private val cloudModelCatalogService: CloudModelCatalogService,
    private val localModelCatalogManager: LocalModelCatalogManager,
    private val localLlmEngine: LocalLlmEngine,
    private val deviceResourceChecker: DeviceResourceChecker,
    private val aiClassifierClient: AiClassifierClient,
    private val listenerStateMonitor: NotificationListenerStateMonitor,
    private val shizukuManager: ShizukuManager
) : ViewModel() {

    private val secretRefreshTick = MutableStateFlow(0)
    private val _feedbackMessage = MutableStateFlow<String?>(null)
    val feedbackMessage: StateFlow<String?> = _feedbackMessage.asStateFlow()

    private val _isFetchingCloudModels = MutableStateFlow(false)
    private val _isRefreshingLocalCatalog = MutableStateFlow(false)
    private val _isTestingConnection = MutableStateFlow(false)
    private val _connectionTestResult = MutableStateFlow<AiConnectionTestResult?>(null)
    private val _deviceResources = MutableStateFlow(deviceResourceChecker.inspect())
    private val _isShizukuBusy = MutableStateFlow(false)
    private val _shizukuLastResult = MutableStateFlow<ShizukuCommandBatchResult?>(null)

    val shizukuUiState: StateFlow<ShizukuUiState> = combine(
        shizukuManager.status,
        _isShizukuBusy,
        _shizukuLastResult
    ) { snap, busy, result ->
        ShizukuUiState(snapshot = snap, isBusy = busy, lastResult = result)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ShizukuUiState(snapshot = shizukuManager.status.value)
    )

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.settingsFlow,
        repository.observeActivePausedRules(),
        secretRefreshTick,
        listenerStateMonitor.isConnected,
        _feedbackMessage
    ) { settings, pausedRules, _, listenerConnected, feedback ->
        SettingsUiState(
            settings = settings,
            activePausedRules = pausedRules,
            hasApiKeyConfigured = securePrefs.hasApiKey(),
            hasUnlockPinConfigured = securePrefs.hasUnlockPin(),
            isNotificationListenerConnected = listenerConnected,
            feedbackMessage = feedback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(
            hasApiKeyConfigured = securePrefs.hasApiKey(),
            hasUnlockPinConfigured = securePrefs.hasUnlockPin(),
            isNotificationListenerConnected = listenerStateMonitor.isConnected.value
        )
    )

    private val aiAuxFlow = combine(
        _isFetchingCloudModels,
        _isRefreshingLocalCatalog,
        _isTestingConnection,
        _connectionTestResult,
        _deviceResources
    ) { fetchingCloud, refreshingLocal, testing, testRes, resources ->
        AiAux(fetchingCloud, refreshingLocal, testing, testRes, resources)
    }

    val aiState: StateFlow<AiManagementState> = combine(
        repository.settingsFlow,
        localModelCatalogManager.catalog,
        localModelCatalogManager.downloadStates,
        localLlmEngine.loadedModelName,
        aiAuxFlow
    ) { settings, localCatalog, downloads, loadedInRam, aux ->
        AiManagementState(
            availableCloudModels = cloudModelCatalogService.getCachedOrDefaultModels(settings.aiProvider, settings),
            isFetchingCloudModels = aux.fetchingCloud,
            localCatalog = localCatalog,
            localDownloadStates = downloads,
            isRefreshingLocalCatalog = aux.refreshingLocal,
            loadedLocalModelInRam = loadedInRam,
            deviceResources = aux.resources,
            isTestingConnection = aux.testing,
            connectionTestResult = aux.testResult
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AiManagementState(deviceResources = _deviceResources.value)
    )

    init {
        viewModelScope.launch {
            val current = repository.settingsFlow.first()
            localModelCatalogManager.loadCachedCatalogIfPresent(current)
            _deviceResources.value = deviceResourceChecker.inspect()
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            val updated = repository.updateSettings(transform)
            PlantaoTileService.requestRefresh(context)
            if (updated.quietWindows.any { it.enabled }) {
                exactAlarmScheduler.scheduleNextQuietHoursSync()
            }
        }
    }

    fun selectAiProvider(provider: AiProvider) {
        _connectionTestResult.value = null
        viewModelScope.launch {
            val updated = repository.updateSettings { current ->
                val cachedForProvider = current.cachedCloudModels[provider.name].orEmpty()
                val nextModel = when (provider) {
                    AiProvider.LOCAL_ON_DEVICE -> current.aiModel
                    else -> cachedForProvider.firstOrNull() ?: provider.defaultModel
                }
                current.copy(
                    aiProvider = provider,
                    aiModel = nextModel
                )
            }
            _deviceResources.value = deviceResourceChecker.inspect()
            // Busca dinamicamente os modelos disponíveis na nuvem ao trocar de provedor (se houver API Key)
            if (provider != AiProvider.LOCAL_ON_DEVICE && securePrefs.hasApiKey()) {
                refreshCloudModels(silentOnError = true, settingsOverride = updated)
            }
        }
    }

    fun refreshCloudModels(
        silentOnError: Boolean = false,
        settingsOverride: AppSettings? = null
    ) {
        viewModelScope.launch {
            val settings = settingsOverride ?: repository.getSettings()
            if (settings.aiProvider == AiProvider.LOCAL_ON_DEVICE) return@launch
            _isFetchingCloudModels.value = true
            try {
                val result = cloudModelCatalogService.fetchAndCacheModels(settings.aiProvider, settings)
                result.fold(
                    onSuccess = { models ->
                        _feedbackMessage.value = "${models.size} modelos carregados de ${settings.aiProvider.displayName}."
                        if (settings.aiModel.isBlank() || settings.aiModel !in models) {
                            models.firstOrNull()?.let { first ->
                                repository.updateSettings { it.copy(aiModel = first) }
                            }
                        }
                    },
                    onFailure = { err ->
                        if (!silentOnError) {
                            _feedbackMessage.value = "Falha ao atualizar modelos: ${err.message}"
                        }
                    }
                )
            } finally {
                _isFetchingCloudModels.value = false
            }
        }
    }

    fun refreshLocalCatalog() {
        viewModelScope.launch {
            _isRefreshingLocalCatalog.value = true
            _deviceResources.value = deviceResourceChecker.inspect()
            try {
                val settings = repository.getSettings()
                val result = localModelCatalogManager.refreshRemoteCatalog(settings.localCatalogUrl)
                result.fold(
                    onSuccess = { list ->
                        _feedbackMessage.value = "Catálogo local atualizado (${list.size} modelos disponíveis)."
                    },
                    onFailure = { err ->
                        localModelCatalogManager.refreshLocalFileStates()
                        _feedbackMessage.value = "Usando catálogo embutido/cache (${err.message})."
                    }
                )
            } finally {
                _isRefreshingLocalCatalog.value = false
            }
        }
    }

    fun downloadOrResumeLocalModel(model: LocalModelItemDto) {
        _deviceResources.value = deviceResourceChecker.inspect()
        val eligibility = localModelCatalogManager.startOrResumeDownload(model)
        if (!eligibility.isCompatible) {
            _feedbackMessage.value = eligibility.warningMessage ?: "Dispositivo sem recursos suficientes."
        }
    }

    fun pauseLocalModelDownload(modelId: String) {
        localModelCatalogManager.pauseDownload(modelId)
    }

    fun deleteLocalModel(model: LocalModelItemDto) {
        viewModelScope.launch {
            localLlmEngine.unloadIfModelMatches(model.id)
            localModelCatalogManager.deleteModel(model)
            val current = repository.getSettings()
            if (current.selectedLocalModelId == model.id) {
                repository.updateSettings { it.copy(selectedLocalModelId = "") }
            }
            _deviceResources.value = deviceResourceChecker.inspect()
            _feedbackMessage.value = "Modelo ${model.name} excluído do armazenamento."
        }
    }

    fun selectLocalModel(model: LocalModelItemDto) {
        _connectionTestResult.value = null
        updateSettings { it.copy(selectedLocalModelId = model.id) }
        _feedbackMessage.value = "Modelo local ativo: ${model.name}"
    }

    fun unloadLocalModelFromRam() {
        viewModelScope.launch {
            localLlmEngine.unloadNow()
            _deviceResources.value = deviceResourceChecker.inspect()
            _feedbackMessage.value = "Modelo local descarregado da RAM."
        }
    }

    fun testAiConnection() {
        viewModelScope.launch {
            _isTestingConnection.value = true
            _connectionTestResult.value = null
            _deviceResources.value = deviceResourceChecker.inspect()
            try {
                val settings = repository.getSettings()
                _connectionTestResult.value = aiClassifierClient.testConnection(settings)
            } finally {
                _isTestingConnection.value = false
                _deviceResources.value = deviceResourceChecker.inspect()
            }
        }
    }

    fun dismissConnectionTestResult() {
        _connectionTestResult.value = null
    }

    fun requestNotificationListenerRebind() {
        val ok = listenerStateMonitor.requestRebind(context)
        _feedbackMessage.value = if (ok) {
            "Reconexão solicitada ao Android. Se continuar desconectado, toque em Configurações."
        } else {
            "Não foi possível reconectar automaticamente. Abra as Configurações de Notificação."
        }
    }

    fun refreshShizukuStatus() {
        shizukuManager.refreshStatus()
    }

    fun requestShizukuPermission() {
        val requested = shizukuManager.requestPermission()
        if (!requested) {
            _feedbackMessage.value = "Abra o app Shizuku e certifique-se de que o serviço está em execução."
        }
    }

    fun applyPermissionsViaShizuku(
        includeAccessibility: Boolean,
        onCompleted: (() -> Unit)? = null
    ) {
        viewModelScope.launch {
            _isShizukuBusy.value = true
            try {
                val res = shizukuManager.applyAllPermissionsOneClick(includeAccessibility)
                _shizukuLastResult.value = res
                _feedbackMessage.value = res.summary
                onCompleted?.invoke()
            } finally {
                _isShizukuBusy.value = false
            }
        }
    }

    fun shieldBatteryViaShizuku() {
        viewModelScope.launch {
            _isShizukuBusy.value = true
            try {
                val res = shizukuManager.shieldBatteryAndBackground()
                _shizukuLastResult.value = res
                _feedbackMessage.value = res.summary
            } finally {
                _isShizukuBusy.value = false
            }
        }
    }

    fun saveApiKey(rawKey: String) {
        securePrefs.saveApiKey(rawKey)
        secretRefreshTick.value += 1
        _feedbackMessage.value = "API Key salva com criptografia Android Keystore."
        // Atualiza automaticamente a lista de modelos do provedor selecionado ao salvar a chave
        refreshCloudModels(silentOnError = true)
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

    private data class AiAux(
        val fetchingCloud: Boolean,
        val refreshingLocal: Boolean,
        val testing: Boolean,
        val testResult: AiConnectionTestResult?,
        val resources: DeviceResourceSnapshot
    )
}
