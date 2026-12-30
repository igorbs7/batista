package com.plantaoalerta.domain.filter

import com.plantaoalerta.data.local.prefs.SecurePreferencesManager
import com.plantaoalerta.domain.model.AiClassificationOutcome
import com.plantaoalerta.domain.model.AiProvider
import com.plantaoalerta.domain.model.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class AiBinaryResponse(
    val oferta: Boolean = false,
    val turno: String = "OUTRO",
    val categoria: String = "OUTRO"
)

@Singleton
class AiClassifierClient @Inject constructor(
    private val baseOkHttpClient: OkHttpClient,
    private val securePrefs: SecurePreferencesManager,
    private val json: Json
) {
    private val mediaTypeJson = "application/json; charset=utf-8".toMediaType()

    /**
     * System prompt ultracurto para minimizar tokens e garantir latência < 1s.
     */
    private val systemPrompt =
        "Classifique se a mensagem de grupo médico é OFERTA REAL de passagem/vaga de plantão disponível agora. " +
            "Rejeite pedidos de plantão ('procuro','estou disponível'), confirmações ('já peguei','fechado','obrigado') ou conversa comum. " +
            "Responda APENAS JSON: {\"oferta\":true|false,\"turno\":\"M|T|N|MT|SN|TSN|REFORCO|12H|24H|6H|OUTRO\",\"categoria\":\"CLINICO|PEDIATRIA|FLEX|OUTRO\"}"

    suspend fun classify(
        groupTitle: String,
        messageText: String,
        settings: AppSettings
    ): AiClassificationOutcome = withContext(Dispatchers.IO) {
        val apiKey = securePrefs.getApiKey().trim()
        if (apiKey.isBlank()) {
            return@withContext AiClassificationOutcome.Failure("API Key não configurada")
        }

        val timeoutSec = settings.aiTimeoutSeconds.coerceIn(1, 15).toLong()
        val client = baseOkHttpClient.newBuilder()
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .writeTimeout(timeoutSec, TimeUnit.SECONDS)
            .callTimeout(timeoutSec, TimeUnit.SECONDS)
            .build()

        val (effectiveText, _) = TextNormalizer.extractCurrentReplyText(messageText)
        val userPayload = "Grupo: ${groupTitle.take(60)}\nMsg: ${effectiveText.take(280)}"

        try {
            when (settings.aiProvider) {
                AiProvider.GEMINI -> callGemini(client, apiKey, settings.aiModel, userPayload)
                AiProvider.OPENAI -> callOpenAi(client, apiKey, settings.aiModel, userPayload)
            }
        } catch (e: Exception) {
            AiClassificationOutcome.Failure(e.message ?: "Erro de rede ou timeout na IA")
        }
    }

    private fun callGemini(
        client: OkHttpClient,
        apiKey: String,
        modelName: String,
        userPayload: String
    ): AiClassificationOutcome {
        val model = modelName.trim().ifBlank { "gemini-2.5-flash" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"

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
                put("maxOutputTokens", 64)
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
                return AiClassificationOutcome.Failure("Gemini HTTP ${response.code}")
            }
            val root = json.parseToJsonElement(rawBody).jsonObject
            val text = root["candidates"]
                ?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")
                ?.jsonObject?.get("parts")
                ?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("text")
                ?.jsonPrimitive?.content
                ?: return AiClassificationOutcome.Failure("Resposta vazia do Gemini")

            return parseBinaryJson(text)
        }
    }

    private fun callOpenAi(
        client: OkHttpClient,
        apiKey: String,
        modelName: String,
        userPayload: String
    ): AiClassificationOutcome {
        val model = modelName.trim().ifBlank { "gpt-4o-mini" }
        val url = "https://api.openai.com/v1/chat/completions"

        val bodyJson = buildJsonObject {
            put("model", model)
            put("temperature", 0)
            put("max_tokens", 64)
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
            .post(bodyJson.toString().toRequestBody(mediaTypeJson))
            .build()

        client.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return AiClassificationOutcome.Failure("OpenAI HTTP ${response.code}")
            }
            val root = json.parseToJsonElement(rawBody).jsonObject
            val text = root["choices"]
                ?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")
                ?.jsonObject?.get("content")
                ?.jsonPrimitive?.content
                ?: return AiClassificationOutcome.Failure("Resposta vazia da OpenAI")

            return parseBinaryJson(text)
        }
    }

    private fun parseBinaryJson(rawText: String): AiClassificationOutcome {
        return try {
            val cleaned = rawText
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val startIdx = cleaned.indexOf('{')
            val endIdx = cleaned.lastIndexOf('}')
            val jsonSlice = if (startIdx >= 0 && endIdx > startIdx) {
                cleaned.substring(startIdx, endIdx + 1)
            } else {
                cleaned
            }
            val parsed = json.decodeFromString<AiBinaryResponse>(jsonSlice)
            val normalizedShift = parsed.turno.trim().uppercase().let {
                if (it == "OUTRO" || it.isBlank()) "Plantão" else it
            }
            val normalizedCategory = when (parsed.categoria.trim().uppercase()) {
                "CLINICO" -> "Clínico"
                "PEDIATRIA" -> "Pediatria"
                "FLEX" -> "Flex"
                else -> "Geral"
            }
            AiClassificationOutcome.Success(
                isOffer = parsed.oferta,
                shift = normalizedShift,
                category = normalizedCategory
            )
        } catch (e: Exception) {
            // Tenta parse manual flexível se o modelo retornou booleano como string
            try {
                val obj = json.parseToJsonElement(rawText).jsonObject
                val ofertaVal = (obj["oferta"] as? JsonPrimitive)?.content?.lowercase() == "true"
                val turnoVal = (obj["turno"] as? JsonPrimitive)?.content?.uppercase()?.ifBlank { "Plantão" } ?: "Plantão"
                val catVal = (obj["categoria"] as? JsonPrimitive)?.content ?: "Geral"
                AiClassificationOutcome.Success(ofertaVal, turnoVal, catVal)
            } catch (_: Exception) {
                AiClassificationOutcome.Failure("JSON inválido da IA: ${e.message}")
            }
        }
    }
}
