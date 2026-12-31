package com.plantaoalerta.domain.ai

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.plantaoalerta.domain.ai.dto.AiJsonResponseParser
import com.plantaoalerta.domain.ai.dto.LocalModelItemDto
import com.plantaoalerta.domain.model.AiClassificationOutcome
import com.plantaoalerta.domain.model.AppSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Engine de inferência On-Device (Offline) baseada em LiteRT / MediaPipe LLM Inference API:
 * - Fila estritamente sequencial com Mutex + limitedParallelism(1) para impedir crash nativo (JNI/OOM).
 * - Lazy Load: só carrega o modelo na RAM quando há classificação ambígua ou teste manual.
 * - Idle Auto-Unload: descarrega automaticamente da RAM após 4 minutos sem uso para evitar
 *   que o Android mate o processo do app em segundo plano.
 */
@Singleton
class LocalLlmEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalogManager: LocalModelCatalogManager,
    private val resourceChecker: DeviceResourceChecker
) {
    private val inferenceMutex = Mutex()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val singleThreadDispatcher = Dispatchers.Default.limitedParallelism(1)

    private val lifecycleScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var llmInstance: LlmInference? = null
    private var loadedModelId: String? = null
    private var idleUnloadJob: Job? = null

    private val _loadedModelName = MutableStateFlow<String?>(null)
    val loadedModelName: StateFlow<String?> = _loadedModelName.asStateFlow()

    suspend fun classify(
        systemPrompt: String,
        userPayload: String,
        settings: AppSettings
    ): AiClassificationOutcome = withContext(singleThreadDispatcher) {
        inferenceMutex.withLock {
            val selectedId = settings.selectedLocalModelId.trim()
            if (selectedId.isBlank()) {
                return@withLock AiClassificationOutcome.Failure("Modelo local não selecionado")
            }

            val model = catalogManager.findModelById(selectedId)
                ?: return@withLock AiClassificationOutcome.Failure("Modelo local '$selectedId' não encontrado no catálogo")

            if (!catalogManager.isModelReadyOnDisk(model)) {
                return@withLock AiClassificationOutcome.Failure("Modelo local não baixado ou arquivo incompleto (.tmp)")
            }

            val engine = ensureLoadedLocked(model).getOrElse { err ->
                return@withLock AiClassificationOutcome.Failure(err.message ?: "Modelo local não carregado")
            }

            val compactPrompt = buildLocalPrompt(systemPrompt, userPayload)
            try {
                val rawResponse = engine.generateResponse(compactPrompt).orEmpty().trim()
                scheduleIdleUnload()

                AiJsonResponseParser.parseOfferResponse(rawResponse).fold(
                    onSuccess = { dto ->
                        AiClassificationOutcome.Success(
                            isOffer = dto.oferta,
                            shift = dto.turno,
                            category = dto.categoria,
                            rawResponse = rawResponse,
                            modelUsed = model.name
                        )
                    },
                    onFailure = { parseErr ->
                        AiClassificationOutcome.Failure("JSON inválido (modelo local): ${parseErr.message}")
                    }
                )
            } catch (_: OutOfMemoryError) {
                unloadInternalLocked()
                AiClassificationOutcome.Failure("Memória insuficiente (OOM) durante inferência do modelo local")
            } catch (e: Exception) {
                scheduleIdleUnload()
                AiClassificationOutcome.Failure("Erro na inferência local: ${e.message ?: "falha nativa"}")
            }
        }
    }

    suspend fun unloadNow() = withContext(singleThreadDispatcher) {
        inferenceMutex.withLock {
            unloadInternalLocked()
        }
    }

    suspend fun unloadIfModelMatches(modelId: String) = withContext(singleThreadDispatcher) {
        inferenceMutex.withLock {
            if (loadedModelId == modelId) {
                unloadInternalLocked()
            }
        }
    }

    private fun ensureLoadedLocked(model: LocalModelItemDto): Result<LlmInference> {
        val current = llmInstance
        if (current != null && loadedModelId == model.id) {
            return Result.success(current)
        }

        // Descarrega modelo anterior antes de carregar outro
        unloadInternalLocked()

        val eligibility = resourceChecker.checkLoadEligibility(model)
        if (!eligibility.isCompatible) {
            return Result.failure(IllegalStateException(eligibility.warningMessage ?: "Memória insuficiente para carregar modelo local"))
        }

        val modelFile = catalogManager.getFinalModelFile(model)
        if (!modelFile.exists() || modelFile.length() < model.minValidBytes) {
            return Result.failure(IllegalStateException("Arquivo do modelo local corrompido ou incompleto"))
        }

        return try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelFile.absolutePath)
                .setMaxTokens(256)
                .build()

            val created = LlmInference.createFromOptions(context, options)
            llmInstance = created
            loadedModelId = model.id
            _loadedModelName.value = model.name
            scheduleIdleUnload()
            Result.success(created)
        } catch (_: OutOfMemoryError) {
            unloadInternalLocked()
            Result.failure(IllegalStateException("Memória RAM insuficiente ao inicializar ${model.name}"))
        } catch (e: Throwable) {
            unloadInternalLocked()
            Result.failure(
                IllegalStateException("Falha ao carregar modelo local (${model.name}): ${e.message ?: "arquivo incompatível/corrompido"}")
            )
        }
    }

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = lifecycleScope.launch {
            delay(IDLE_UNLOAD_TIMEOUT_MS)
            unloadNow()
        }
    }

    private fun unloadInternalLocked() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        runCatching { llmInstance?.close() }
        llmInstance = null
        loadedModelId = null
        _loadedModelName.value = null
    }

    private fun buildLocalPrompt(systemPrompt: String, userPayload: String): String {
        return """
            |<start_of_turn>user
            |$systemPrompt
            |
            |$userPayload
            |<end_of_turn>
            |<start_of_turn>model
            |
        """.trimMargin()
    }

    companion object {
        /** Descarrega automaticamente o modelo local da RAM após 4 minutos sem uso */
        private const val IDLE_UNLOAD_TIMEOUT_MS = 4 * 60_000L
    }
}
