package com.plantaoalerta.domain.ai

import com.plantaoalerta.data.local.prefs.SettingsDataStore
import com.plantaoalerta.domain.ai.dto.LocalModelCatalogDto
import com.plantaoalerta.domain.ai.dto.LocalModelItemDto
import com.plantaoalerta.domain.model.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

enum class ModelDownloadStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    PAUSED,
    DOWNLOADED,
    ERROR
}

data class LocalModelDownloadState(
    val modelId: String,
    val status: ModelDownloadStatus = ModelDownloadStatus.NOT_DOWNLOADED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Gerencia catálogo remoto/local de modelos compactos On-Device (LiteRT / MediaPipe)
 * e download atômico em segundo plano com suporte a Pausar, Retomar e Excluir:
 * - Baixa sempre para `<arquivo>.tmp` (com HTTP Range resume).
 * - Valida tamanho mínimo e integridade ao concluir.
 * - Só renomeia atomicamente `.tmp` -> arquivo final após 100% íntegro.
 */
@Singleton
class LocalModelCatalogManager @Inject constructor(
    private val baseOkHttpClient: OkHttpClient,
    private val resourceChecker: DeviceResourceChecker,
    private val settingsDataStore: SettingsDataStore,
    private val json: Json
) {
    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _catalog = MutableStateFlow<List<LocalModelItemDto>>(BUILT_IN_CATALOG)
    val catalog: StateFlow<List<LocalModelItemDto>> = _catalog.asStateFlow()

    private val _downloadStates = MutableStateFlow<Map<String, LocalModelDownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, LocalModelDownloadState>> = _downloadStates.asStateFlow()

    init {
        refreshLocalFileStates()
    }

    fun getFinalModelFile(model: LocalModelItemDto): File =
        File(resourceChecker.getModelsDirectory(), model.fileName)

    fun getTempModelFile(model: LocalModelItemDto): File =
        File(resourceChecker.getModelsDirectory(), "${model.fileName}.tmp")

    fun findModelById(modelId: String): LocalModelItemDto? =
        _catalog.value.firstOrNull { it.id == modelId }

    fun isModelReadyOnDisk(model: LocalModelItemDto): Boolean {
        val file = getFinalModelFile(model)
        return file.exists() && file.isFile && file.length() >= model.minValidBytes
    }

    suspend fun loadCachedCatalogIfPresent(settings: AppSettings) {
        val cachedJson = settings.cachedLocalCatalogJson
        if (cachedJson.isNotBlank()) {
            runCatching {
                val dto = json.decodeFromString<LocalModelCatalogDto>(cachedJson)
                if (dto.models.isNotEmpty()) {
                    _catalog.value = dto.models
                }
            }
        }
        refreshLocalFileStates()
    }

    /**
     * Sincroniza o catálogo local a partir do índice JSON remoto configurável (ex: Hugging Face / manifesto).
     */
    suspend fun refreshRemoteCatalog(catalogUrl: String): Result<List<LocalModelItemDto>> =
        withContext(Dispatchers.IO) {
            val url = catalogUrl.trim()
            if (url.isBlank()) {
                _catalog.value = BUILT_IN_CATALOG
                refreshLocalFileStates()
                return@withContext Result.success(BUILT_IN_CATALOG)
            }

            val client = baseOkHttpClient.newBuilder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .build()

            runCatching {
                val request = Request.Builder().url(url).get().build()
                client.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        error("HTTP ${response.code} ao baixar manifesto de modelos locais")
                    }
                    val parsed = json.decodeFromString<LocalModelCatalogDto>(raw)
                    if (parsed.models.isEmpty()) {
                        error("Catálogo remoto vazio")
                    }
                    _catalog.value = parsed.models
                    settingsDataStore.updateSettings {
                        it.copy(cachedLocalCatalogJson = json.encodeToString(parsed))
                    }
                    refreshLocalFileStates()
                    parsed.models
                }
            }
        }

    fun refreshLocalFileStates() {
        val updated = mutableMapOf<String, LocalModelDownloadState>()
        val currentMap = _downloadStates.value
        for (model in _catalog.value) {
            val existing = currentMap[model.id]
            if (existing?.status == ModelDownloadStatus.DOWNLOADING && activeJobs[model.id]?.isActive == true) {
                updated[model.id] = existing
                continue
            }
            val finalFile = getFinalModelFile(model)
            val tmpFile = getTempModelFile(model)
            val expectedBytes = model.sizeMb.toLong() * 1024L * 1024L

            updated[model.id] = when {
                isModelReadyOnDisk(model) -> LocalModelDownloadState(
                    modelId = model.id,
                    status = ModelDownloadStatus.DOWNLOADED,
                    downloadedBytes = finalFile.length(),
                    totalBytes = finalFile.length()
                )
                tmpFile.exists() && tmpFile.length() > 0L -> LocalModelDownloadState(
                    modelId = model.id,
                    status = ModelDownloadStatus.PAUSED,
                    downloadedBytes = tmpFile.length(),
                    totalBytes = maxOf(expectedBytes, tmpFile.length())
                )
                else -> LocalModelDownloadState(
                    modelId = model.id,
                    status = ModelDownloadStatus.NOT_DOWNLOADED,
                    downloadedBytes = 0L,
                    totalBytes = expectedBytes
                )
            }
        }
        _downloadStates.value = updated
    }

    /**
     * Inicia ou retoma o download atômico (.tmp -> renomeação final após validação de integridade).
     * Verifica RAM e armazenamento livre antes de iniciar.
     */
    fun startOrResumeDownload(model: LocalModelItemDto): ResourceEligibility {
        val eligibility = resourceChecker.checkDownloadEligibility(model)
        if (!eligibility.isCompatible) {
            updateModelState(
                LocalModelDownloadState(
                    modelId = model.id,
                    status = ModelDownloadStatus.ERROR,
                    errorMessage = eligibility.warningMessage
                )
            )
            return eligibility
        }

        if (activeJobs[model.id]?.isActive == true) {
            return ResourceEligibility(isCompatible = true)
        }

        val job = downloadScope.launch {
            val tmpFile = getTempModelFile(model)
            val finalFile = getFinalModelFile(model)
            val existingBytes = if (tmpFile.exists()) tmpFile.length() else 0L
            val estimatedTotal = model.sizeMb.toLong() * 1024L * 1024L

            updateModelState(
                LocalModelDownloadState(
                    modelId = model.id,
                    status = ModelDownloadStatus.DOWNLOADING,
                    downloadedBytes = existingBytes,
                    totalBytes = maxOf(estimatedTotal, existingBytes)
                )
            )

            val downloadClient = baseOkHttpClient.newBuilder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.SECONDS) // Sem limite total para arquivos grandes
                .followRedirects(true)
                .build()

            try {
                val requestBuilder = Request.Builder().url(model.downloadUrl)
                if (existingBytes > 0L) {
                    requestBuilder.header("Range", "bytes=$existingBytes-")
                }

                downloadClient.newCall(requestBuilder.build()).execute().use { response ->
                    val isPartialResume = response.code == 206 && existingBytes > 0L
                    if (!response.isSuccessful && response.code != 206) {
                        error("HTTP ${response.code} ao baixar ${model.name}")
                    }

                    val body = response.body ?: error("Resposta de download vazia")
                    val contentLength = body.contentLength()
                    val appendMode = isPartialResume
                    var totalDownloaded = if (appendMode) existingBytes else 0L
                    val expectedTotalBytes = when {
                        contentLength > 0L && appendMode -> existingBytes + contentLength
                        contentLength > 0L -> contentLength
                        else -> maxOf(estimatedTotal, totalDownloaded)
                    }

                    FileOutputStream(tmpFile, appendMode).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        val input = body.byteStream()
                        var lastUiEmit = 0L

                        while (isActive) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            totalDownloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastUiEmit >= 250L) {
                                lastUiEmit = now
                                updateModelState(
                                    LocalModelDownloadState(
                                        modelId = model.id,
                                        status = ModelDownloadStatus.DOWNLOADING,
                                        downloadedBytes = totalDownloaded,
                                        totalBytes = expectedTotalBytes
                                    )
                                )
                            }
                        }
                        output.flush()
                    }

                    if (!isActive) {
                        // Download pausado manualmente — mantém .tmp para retomada
                        updateModelState(
                            LocalModelDownloadState(
                                modelId = model.id,
                                status = ModelDownloadStatus.PAUSED,
                                downloadedBytes = tmpFile.length(),
                                totalBytes = expectedTotalBytes
                            )
                        )
                        return@launch
                    }

                    // Validação estrita de integridade antes de renomear atomicamente .tmp -> final
                    val finalLength = tmpFile.length()
                    if (finalLength < model.minValidBytes) {
                        tmpFile.delete()
                        error("Arquivo incompleto ou corrompido (${finalLength / (1024 * 1024)} MB < mínimo esperado ${model.minValidBytes / (1024 * 1024)} MB).")
                    }
                    if (contentLength > 0L && finalLength < expectedTotalBytes) {
                        // Queda de rede antes do EOF real — mantém .tmp em estado PAUSED para retomada segura
                        updateModelState(
                            LocalModelDownloadState(
                                modelId = model.id,
                                status = ModelDownloadStatus.PAUSED,
                                downloadedBytes = finalLength,
                                totalBytes = expectedTotalBytes,
                                errorMessage = "Download interrompido pela rede. Toque em Retomar para continuar."
                            )
                        )
                        return@launch
                    }

                    if (finalFile.exists()) finalFile.delete()
                    val renamed = tmpFile.renameTo(finalFile)
                    if (!renamed) {
                        error("Falha ao finalizar arquivo local (renomeação atômica .tmp falhou).")
                    }

                    updateModelState(
                        LocalModelDownloadState(
                            modelId = model.id,
                            status = ModelDownloadStatus.DOWNLOADED,
                            downloadedBytes = finalFile.length(),
                            totalBytes = finalFile.length()
                        )
                    )
                }
            } catch (_: CancellationException) {
                val partialLen = if (tmpFile.exists()) tmpFile.length() else 0L
                updateModelState(
                    LocalModelDownloadState(
                        modelId = model.id,
                        status = if (partialLen > 0L) ModelDownloadStatus.PAUSED else ModelDownloadStatus.NOT_DOWNLOADED,
                        downloadedBytes = partialLen,
                        totalBytes = maxOf(estimatedTotal, partialLen)
                    )
                )
            } catch (e: Exception) {
                val partialLen = if (tmpFile.exists()) tmpFile.length() else 0L
                updateModelState(
                    LocalModelDownloadState(
                        modelId = model.id,
                        status = ModelDownloadStatus.ERROR,
                        downloadedBytes = partialLen,
                        totalBytes = maxOf(estimatedTotal, partialLen),
                        errorMessage = e.message ?: "Erro de rede durante download"
                    )
                )
            } finally {
                activeJobs.remove(model.id)
            }
        }

        activeJobs[model.id] = job
        return ResourceEligibility(isCompatible = true)
    }

    fun pauseDownload(modelId: String) {
        activeJobs.remove(modelId)?.cancel()
    }

    fun deleteModel(model: LocalModelItemDto) {
        activeJobs.remove(model.id)?.cancel()
        runCatching { getTempModelFile(model).delete() }
        runCatching { getFinalModelFile(model).delete() }
        updateModelState(
            LocalModelDownloadState(
                modelId = model.id,
                status = ModelDownloadStatus.NOT_DOWNLOADED,
                downloadedBytes = 0L,
                totalBytes = model.sizeMb.toLong() * 1024L * 1024L
            )
        )
    }

    private fun updateModelState(state: LocalModelDownloadState) {
        _downloadStates.update { current -> current + (state.modelId to state) }
    }

    companion object {
        /**
         * Catálogo embutido padrão de modelos compactos LiteRT / MediaPipe (.task)
         * para classificação offline de passagens de plantão.
         */
        val BUILT_IN_CATALOG: List<LocalModelItemDto> = listOf(
            LocalModelItemDto(
                id = "qwen2.5-0.5b-int4",
                name = "Qwen 2.5 0.5B Instruct (INT4)",
                family = "Qwen 2.5",
                fileName = "qwen2.5-0.5b-instruct-int4.task",
                downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
                sizeMb = 490,
                minValidBytes = 350L * 1024L * 1024L,
                estimatedRamMb = 900,
                description = "Ultra-compacto e muito rápido. Ideal para aparelhos com 4 GB+ de RAM."
            ),
            LocalModelItemDto(
                id = "gemma3-1b-it-int4",
                name = "Gemma 3 1B IT (INT4)",
                family = "Gemma 3",
                fileName = "gemma3-1b-it-int4.task",
                downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.task",
                sizeMb = 555,
                minValidBytes = 400L * 1024L * 1024L,
                estimatedRamMb = 1200,
                description = "Ótimo equilíbrio entre precisão em português e baixo uso de memória (6 GB+ RAM)."
            ),
            LocalModelItemDto(
                id = "qwen2.5-1.5b-int4",
                name = "Qwen 2.5 1.5B Instruct (INT4)",
                family = "Qwen 2.5",
                fileName = "qwen2.5-1.5b-instruct-int4.task",
                downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
                sizeMb = 1350,
                minValidBytes = 900L * 1024L * 1024L,
                estimatedRamMb = 2100,
                description = "Alta precisão semântica offline para JSON estrito (recomendado 8 GB+ RAM)."
            ),
            LocalModelItemDto(
                id = "phi3.5-mini-int4",
                name = "Phi-3.5 Mini Instruct (INT4)",
                family = "Phi-3.5",
                fileName = "phi-3.5-mini-instruct-int4.task",
                downloadUrl = "https://huggingface.co/litert-community/Phi-3.5-mini-instruct/resolve/main/phi35_q8_ekv1280.task",
                sizeMb = 2250,
                minValidBytes = 1500L * 1024L * 1024L,
                estimatedRamMb = 3200,
                description = "Raciocínio avançado offline para dispositivos topo de linha (8 GB+ RAM)."
            )
        )
    }
}
