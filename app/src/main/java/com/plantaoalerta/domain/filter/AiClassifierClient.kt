package com.plantaoalerta.domain.filter

import android.os.SystemClock
import com.plantaoalerta.data.local.prefs.SecurePreferencesManager
import com.plantaoalerta.domain.ai.LocalLlmEngine
import com.plantaoalerta.domain.ai.dto.AiJsonResponseParser
import com.plantaoalerta.domain.model.AiClassificationOutcome
import com.plantaoalerta.domain.model.AiConnectionTestResult
import com.plantaoalerta.domain.model.AiProvider
import com.plantaoalerta.domain.model.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiClassifierClient @Inject constructor(
    private val baseOkHttpClient: OkHttpClient,
    private val securePrefs: SecurePreferencesManager,
    private val localLlmEngine: LocalLlmEngine,
    private val json: Json
) {
    private val mediaTypeJson = "application/json; charset=utf-8".toMediaType()

    /**
     * System prompt otimizado para máxima precisão e consumo mínimo de tokens.
     */
    val systemPrompt: String =
        "Classifique se a mensagem (e seu grupo de origem) OFERECE/PASSA uma vaga de plantão disponível agora. " +
            "Ignore: pedido/disponibilidade própria, passagem de caso clínico, reclamações, uso figurado de 'reforço', " +
            "grupos de estudo/residência, promoções/cursos/links/compras. " +
            "Responda APENAS JSON: {\"oferta\":bool,\"turno\":\"M|T|N|MT|SN|TSN|REFORCO|OUTRO\"}"

    /**
     * Monta o payload pré-truncado (~350 caracteres) com origem separada do texto atual
     * (sem citações antigas nem histórico) para economizar tokens.
     */
    fun buildCompactUserPayload(groupTitle: String, messageText: String): String {
        val (effectiveText, _) = TextNormalizer.extractCurrentReplyText(messageText)
        val cleanGroup = groupTitle.replace("\n", " ").trim().take(65)
        val cleanMsg = effectiveText.replace(Regex("\\s+"), " ").trim().take(270)
        return "Origem: $cleanGroup | Msg: $cleanMsg".take(350)
    }

    suspend fun classify(
        groupTitle: String,
        messageText: String,
        settings: AppSettings
    ): AiClassificationOutcome = withContext(Dispatchers.IO) {
        val userPayload = buildCompactUserPayload(groupTitle, messageText)

        if (settings.aiProvider == AiProvider.LOCAL_ON_DEVICE) {
            return@withContext localLlmEngine.classify(
                systemPrompt = systemPrompt,
                userPayload = userPayload,
                settings = settings
            )
        }

        val apiKey = securePrefs.getApiKey().trim()
        if (apiKey.isBlank()) {
            return@withContext AiClassificationOutcome.Failure("API Key ausente")
        }

        val timeoutSec = settings.aiTimeoutSeconds.coerceIn(1, 20).toLong()
        val client = baseOkHttpClient.newBuilder()
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .writeTimeout(timeoutSec, TimeUnit.SECONDS)
            .callTimeout(timeoutSec, TimeUnit.SECONDS)
            .build()

        val model = settings.aiModel.trim().ifBlank { settings.aiProvider.defaultModel }

        try {
            when (settings.aiProvider) {
                AiProvider.GEMINI -> callGemini(client, apiKey, model, userPayload)
                AiProvider.OPENAI -> callOpenAiCompatible(
                    client = client,
                    baseUrl = settings.aiProvider.defaultBaseUrl,
                    apiKey = apiKey,
                    model = model,
                    userPayload = userPayload,
                    providerTag = "OpenAI"
                )
                AiProvider.ANTHROPIC -> callAnthropic(client, apiKey, model, userPayload)
                AiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(
                    client = client,
                    baseUrl = settings.effectiveBaseUrl(),
                    apiKey = apiKey,
                    model = model,
                    userPayload = userPayload,
                    providerTag = "API Compatível"
                )
                AiProvider.LOCAL_ON_DEVICE -> error("Handled above")
            }
        } catch (_: SocketTimeoutException) {
            AiClassificationOutcome.Failure("Timeout > ${timeoutSec}s")
        } catch (_: InterruptedIOException) {
            AiClassificationOutcome.Failure("Timeout > ${timeoutSec}s")
        } catch (_: UnknownHostException) {
            AiClassificationOutcome.Failure("Sem conexão com a internet")
        } catch (e: Exception) {
            AiClassificationOutcome.Failure(e.message ?: "Erro de rede na chamada de IA")
        }
    }

    /**
     * Executa o botão "Testar Conexão da IA" (Nuvem ou Local) medindo a latência real
     * e retornando diagnóstico detalhado de sucesso ou falha.
     */
    suspend fun testConnection(settings: AppSettings): AiConnectionTestResult {
        val startMs = SystemClock.elapsedRealtime()
        // Para teste manual, concede margem ligeiramente maior no modelo local mas mantém diagnóstico real
        val testSettings = if (settings.aiProvider == AiProvider.LOCAL_ON_DEVICE) {
            settings
        } else {
            settings.copy(aiTimeoutSeconds = settings.aiTimeoutSeconds.coerceAtLeast(5))
        }

        val outcome = classify(
            groupTitle = "UPA",
            messageText = "Passo SN clínico hoje",
            settings = testSettings
        )
        val latencyMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)

        val modelLabel = if (settings.aiProvider == AiProvider.LOCAL_ON_DEVICE) {
            settings.selectedLocalModelId.ifBlank { "Nenhum modelo local selecionado" }
        } else {
            settings.aiModel.ifBlank { settings.aiProvider.defaultModel }
        }

        return when (outcome) {
            is AiClassificationOutcome.Success -> AiConnectionTestResult(
                success = true,
                providerName = settings.aiProvider.displayName,
                modelName = outcome.modelUsed.ifBlank { modelLabel },
                latencyMs = latencyMs,
                parsedOffer = outcome.isOffer,
                parsedShift = outcome.shift,
                rawResponseSnippet = outcome.rawResponse.take(160),
                diagnosticMessage = "Conexão validada! oferta=${outcome.isOffer}, turno=${outcome.shift}"
            )
            is AiClassificationOutcome.Failure -> AiConnectionTestResult(
                success = false,
                providerName = settings.aiProvider.displayName,
                modelName = modelLabel,
                latencyMs = latencyMs,
                diagnosticMessage = outcome.errorMessage
            )
        }
    }

    private fun callGemini(
        client: OkHttpClient,
        apiKey: String,
        model: String,
        userPayload: String
    ): AiClassificationOutcome {
        val cleanModel = model.removePrefix("models/")
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=$apiKey"

        val bodyJson = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", systemPrompt) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", userPayload) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.0)
                put("maxOutputTokens", 40)
                put("responseMimeType", "application/json")
            })
        }

        val request = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody(mediaTypeJson))
            .build()

        client.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return AiClassificationOutcome.Failure(
                    errorMessage = formatHttpError("Gemini", response.code, rawBody),
                    httpCode = response.code
                )
            }
            val text = runCatching {
                val root = json.parseToJsonElement(rawBody).jsonObject
                root["candidates"]
                    ?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("content")
                    ?.jsonObject?.get("parts")
                    ?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("text")
                    ?.jsonPrimitive?.content
            }.getOrNull() ?: return AiClassificationOutcome.Failure("JSON inválido: resposta vazia do Gemini")

            return parseIntoOutcome(text, cleanModel)
        }
    }

    private fun callOpenAiCompatible(
        client: OkHttpClient,
        baseUrl: String,
        apiKey: String,
        model: String,
        userPayload: String,
        providerTag: String
    ): AiClassificationOutcome {
        val url = "${baseUrl.trimEnd('/')}/chat/completions"

        val bodyJson = buildJsonObject {
            put("model", model)
            put("temperature", 0)
            put("max_tokens", 40)
            put("response_format", buildJsonObject { put("type", "json_object") })
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userPayload)
                })
            })
        }

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("HTTP-Referer", "https://plantaoalerta.app")
            .header("X-Title", "PlantaoAlerta")
            .post(bodyJson.toString().toRequestBody(mediaTypeJson))
            .build()

        client.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return AiClassificationOutcome.Failure(
                    errorMessage = formatHttpError(providerTag, response.code, rawBody),
                    httpCode = response.code
                )
            }
            val text = runCatching {
                val root = json.parseToJsonElement(rawBody).jsonObject
                root["choices"]
                    ?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("message")
                    ?.jsonObject?.get("content")
                    ?.jsonPrimitive?.content
            }.getOrNull() ?: return AiClassificationOutcome.Failure("JSON inválido: resposta vazia de $providerTag")

            return parseIntoOutcome(text, model)
        }
    }

    private fun callAnthropic(
        client: OkHttpClient,
        apiKey: String,
        model: String,
        userPayload: String
    ): AiClassificationOutcome {
        val url = "https://api.anthropic.com/v1/messages"

        val bodyJson = buildJsonObject {
            put("model", model)
            put("max_tokens", 40)
            put("temperature", 0.0)
            put("system", systemPrompt)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userPayload)
                })
            })
        }

        val request = Request.Builder()
            .url(url)
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .post(bodyJson.toString().toRequestBody(mediaTypeJson))
            .build()

        client.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return AiClassificationOutcome.Failure(
                    errorMessage = formatHttpError("Claude", response.code, rawBody),
                    httpCode = response.code
                )
            }
            val text = runCatching {
                val root = json.parseToJsonElement(rawBody).jsonObject
                root["content"]
                    ?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("text")
                    ?.jsonPrimitive?.content
            }.getOrNull() ?: return AiClassificationOutcome.Failure("JSON inválido: resposta vazia da Anthropic")

            return parseIntoOutcome(text, model)
        }
    }

    private fun parseIntoOutcome(rawText: String, modelUsed: String): AiClassificationOutcome {
        return AiJsonResponseParser.parseOfferResponse(rawText).fold(
            onSuccess = { dto ->
                AiClassificationOutcome.Success(
                    isOffer = dto.oferta,
                    shift = dto.turno,
                    category = dto.categoria,
                    rawResponse = rawText.trim(),
                    modelUsed = modelUsed
                )
            },
            onFailure = { err ->
                AiClassificationOutcome.Failure("JSON inválido: ${err.message}")
            }
        )
    }

    private fun formatHttpError(provider: String, code: Int, rawBody: String): String {
        val reason = when (code) {
            400 -> "Requisição inválida (verifique modelo ou parâmetros)"
            401 -> "Chave de API inválida ou revogada"
            403 -> "Acesso negado pela API (verifique permissões/billing)"
            404 -> "Nome do modelo ou endpoint não encontrado"
            429 -> "Cota ou limite de requisições excedido"
            in 500..599 -> "Instabilidade temporária no servidor de IA"
            else -> rawBody.take(100).ifBlank { "Erro HTTP desconhecido" }
        }
        return "$provider HTTP $code: $reason"
    }
}
