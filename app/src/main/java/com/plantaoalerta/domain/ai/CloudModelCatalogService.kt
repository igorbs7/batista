package com.plantaoalerta.domain.ai

import com.plantaoalerta.data.local.prefs.SecurePreferencesManager
import com.plantaoalerta.data.local.prefs.SettingsDataStore
import com.plantaoalerta.domain.ai.dto.AnthropicModelsResponseDto
import com.plantaoalerta.domain.ai.dto.GeminiModelsResponseDto
import com.plantaoalerta.domain.ai.dto.OpenAiModelsResponseDto
import com.plantaoalerta.domain.model.AiProvider
import com.plantaoalerta.domain.model.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Busca dinamicamente os modelos disponíveis via API oficial de cada provedor na nuvem
 * (/v1beta/models para Gemini, /v1/models para OpenAI, Anthropic, Groq, OpenRouter e compatíveis)
 * mantendo cache local da última lista válida no SettingsDataStore.
 */
@Singleton
class CloudModelCatalogService @Inject constructor(
    private val baseOkHttpClient: OkHttpClient,
    private val securePrefs: SecurePreferencesManager,
    private val settingsDataStore: SettingsDataStore,
    private val json: Json
) {
    suspend fun fetchAndCacheModels(
        provider: AiProvider,
        settings: AppSettings
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        if (provider == AiProvider.LOCAL_ON_DEVICE) {
            return@withContext Result.success(emptyList())
        }

        val apiKey = securePrefs.getApiKey().trim()
        if (apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Informe sua API Key para listar modelos dinamicamente.")
            )
        }

        val client = baseOkHttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()

        runCatching {
            val fetched = when (provider) {
                AiProvider.GEMINI -> fetchGeminiModels(client, apiKey)
                AiProvider.OPENAI -> fetchOpenAiCompatibleModels(
                    client = client,
                    baseUrl = provider.defaultBaseUrl,
                    apiKey = apiKey,
                    filterOpenAiChatOnly = true
                )
                AiProvider.ANTHROPIC -> fetchAnthropicModels(client, apiKey)
                AiProvider.OPENAI_COMPATIBLE -> fetchOpenAiCompatibleModels(
                    client = client,
                    baseUrl = settings.effectiveBaseUrl(),
                    apiKey = apiKey,
                    filterOpenAiChatOnly = false
                )
                AiProvider.LOCAL_ON_DEVICE -> emptyList()
            }

            if (fetched.isEmpty()) {
                error("API retornou lista vazia de modelos para ${provider.displayName}")
            }

            settingsDataStore.updateSettings { current ->
                current.copy(
                    cachedCloudModels = current.cachedCloudModels + (provider.name to fetched)
                )
            }
            fetched
        }
    }

    fun getCachedOrDefaultModels(provider: AiProvider, settings: AppSettings): List<String> {
        val cached = settings.cachedCloudModels[provider.name].orEmpty()
        if (cached.isNotEmpty()) return cached
        return fallbackCuratedModels(provider)
    }

    private fun fetchGeminiModels(client: OkHttpClient, apiKey: String): List<String> {
        val url = "https://generativelanguage.googleapis.com/v1beta/models?key=$apiKey&pageSize=100"
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("HTTP ${response.code} ao listar modelos Gemini")
            }
            val parsed = json.decodeFromString<GeminiModelsResponseDto>(body)
            return parsed.models
                .filter { "generateContent" in it.supportedGenerationMethods }
                .map { it.name.removePrefix("models/").trim() }
                .filter { it.isNotBlank() && !it.contains("embedding", ignoreCase = true) }
                .distinct()
                .sortedWith(
                    compareByDescending<String> { it.contains("flash", ignoreCase = true) }
                        .thenByDescending { it.contains("2.5") || it.contains("3") }
                        .thenBy { it }
                )
        }
    }

    private fun fetchOpenAiCompatibleModels(
        client: OkHttpClient,
        baseUrl: String,
        apiKey: String,
        filterOpenAiChatOnly: Boolean
    ): List<String> {
        val url = "${baseUrl.trimEnd('/')}/models"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("HTTP ${response.code} ao listar modelos (${baseUrl})")
            }
            val parsed = json.decodeFromString<OpenAiModelsResponseDto>(body)
            return parsed.data
                .sortedByDescending { it.created }
                .map { it.id.trim() }
                .filter { id ->
                    if (id.isBlank()) return@filter false
                    if (!filterOpenAiChatOnly) return@filter true
                    val lower = id.lowercase()
                    (lower.startsWith("gpt-") || lower.startsWith("o1") || lower.startsWith("o3") || lower.startsWith("o4") || lower.startsWith("chatgpt")) &&
                        !lower.contains("audio") &&
                        !lower.contains("realtime") &&
                        !lower.contains("tts") &&
                        !lower.contains("whisper") &&
                        !lower.contains("image")
                }
                .distinct()
        }
    }

    private fun fetchAnthropicModels(client: OkHttpClient, apiKey: String): List<String> {
        val url = "https://api.anthropic.com/v1/models?limit=100"
        val request = Request.Builder()
            .url(url)
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("HTTP ${response.code} ao listar modelos Anthropic/Claude")
            }
            val parsed = json.decodeFromString<AnthropicModelsResponseDto>(body)
            return parsed.data
                .map { it.id.trim() }
                .filter { it.isNotBlank() }
                .distinct()
        }
    }

    private fun fallbackCuratedModels(provider: AiProvider): List<String> = when (provider) {
        AiProvider.GEMINI -> listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.5-pro",
            "gemini-2.0-flash"
        )
        AiProvider.OPENAI -> listOf(
            "gpt-4o-mini",
            "gpt-4.1-mini",
            "gpt-4.1-nano",
            "gpt-4o"
        )
        AiProvider.ANTHROPIC -> listOf(
            "claude-3-5-haiku-latest",
            "claude-3-5-sonnet-latest",
            "claude-3-7-sonnet-latest"
        )
        AiProvider.OPENAI_COMPATIBLE -> listOf(
            "llama-3.1-8b-instant",
            "llama-3.3-70b-versatile",
            "qwen/qwen-2.5-7b-instruct"
        )
        AiProvider.LOCAL_ON_DEVICE -> emptyList()
    }
}
