package com.plantaoalerta.domain.ai.dto

import androidx.annotation.Keep
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * DTOs protegidos com @Keep para garantir que builds Release (ProGuard/R8)
 * nunca ofusquem chaves de desserialização JSON da IA, da listagem de modelos
 * ou do catálogo de modelos locais.
 */
@Keep
@Serializable
data class AiOfferResponseDto(
    val oferta: Boolean = false,
    val turno: String = "OUTRO",
    val categoria: String = "OUTRO"
)

@Keep
@Serializable
data class GeminiModelsResponseDto(
    val models: List<GeminiModelItemDto> = emptyList()
)

@Keep
@Serializable
data class GeminiModelItemDto(
    val name: String = "",
    val displayName: String = "",
    val supportedGenerationMethods: List<String> = emptyList()
)

@Keep
@Serializable
data class OpenAiModelsResponseDto(
    val data: List<OpenAiModelItemDto> = emptyList()
)

@Keep
@Serializable
data class OpenAiModelItemDto(
    val id: String = "",
    val created: Long = 0L
)

@Keep
@Serializable
data class AnthropicModelsResponseDto(
    val data: List<AnthropicModelItemDto> = emptyList()
)

@Keep
@Serializable
data class AnthropicModelItemDto(
    val id: String = "",
    @SerialName("display_name")
    val displayName: String = ""
)

@Keep
@Serializable
data class LocalModelCatalogDto(
    val schemaVersion: Int = 1,
    val updatedAt: String = "",
    val models: List<LocalModelItemDto> = emptyList()
)

@Keep
@Serializable
data class LocalModelItemDto(
    val id: String,
    val name: String,
    val family: String = "",
    val fileName: String,
    val downloadUrl: String,
    val sizeMb: Int,
    val minValidBytes: Long,
    val estimatedRamMb: Int,
    val description: String = ""
)

/**
 * Parser tolerante a ruído para respostas de IA (Nuvem e On-Device):
 * - Remove cercas Markdown (```json ... ```) e textos antes/depois do JSON.
 * - Extrai estritamente o trecho entre o primeiro '{' e o último '}'.
 * - Aceita variações leves (booleano como string "true"/"false", espaços extras).
 */
object AiJsonResponseParser {

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun extractJsonBlock(rawOutput: String): String? {
        val cleaned = rawOutput
            .replace(Regex("```[a-zA-Z]*"), "")
            .replace("```", "")
            .trim()
        val firstBrace = cleaned.indexOf('{')
        val lastBrace = cleaned.lastIndexOf('}')
        if (firstBrace < 0 || lastBrace <= firstBrace) return null
        return cleaned.substring(firstBrace, lastBrace + 1).trim()
    }

    fun parseOfferResponse(rawOutput: String): Result<AiOfferResponseDto> {
        val slice = extractJsonBlock(rawOutput)
            ?: return Result.failure(IllegalArgumentException("JSON inválido (chaves {} não encontradas)"))

        // Tentativa 1: decodificação direta via kotlinx.serialization
        runCatching {
            val dto = lenientJson.decodeFromString<AiOfferResponseDto>(slice)
            return Result.success(normalizeDto(dto))
        }

        // Tentativa 2: parse tolerante de campo a campo (ex.: {"oferta":"true","turno":"sn"})
        return runCatching {
            val obj = lenientJson.parseToJsonElement(slice).jsonObject
            val ofertaPrimitive = obj["oferta"] as? JsonPrimitive
                ?: error("Campo 'oferta' ausente no JSON")
            val ofertaBool = when (ofertaPrimitive.content.trim().lowercase()) {
                "true", "1", "sim", "yes" -> true
                "false", "0", "nao", "não", "no" -> false
                else -> error("Valor inválido para 'oferta': ${ofertaPrimitive.content}")
            }
            val turnoRaw = (obj["turno"] as? JsonPrimitive)?.content.orEmpty()
            val catRaw = (obj["categoria"] as? JsonPrimitive)?.content.orEmpty()
            normalizeDto(
                AiOfferResponseDto(
                    oferta = ofertaBool,
                    turno = turnoRaw,
                    categoria = catRaw
                )
            )
        }
    }

    private fun normalizeDto(dto: AiOfferResponseDto): AiOfferResponseDto {
        val normalizedShift = when (dto.turno.trim().uppercase()) {
            "M", "T", "N", "MT", "SN", "TSN", "12H", "24H", "6H" -> dto.turno.trim().uppercase()
            "REFORCO", "REFORÇO" -> "REFORÇO"
            "", "OUTRO", "NULL", "NONE" -> "Plantão"
            else -> dto.turno.trim().uppercase().take(16)
        }
        val normalizedCategory = when (dto.categoria.trim().uppercase()) {
            "CLINICO", "CLÍNICO" -> "Clínico"
            "PEDIATRIA" -> "Pediatria"
            "FLEX" -> "Flex"
            else -> "Geral"
        }
        return dto.copy(turno = normalizedShift, categoria = normalizedCategory)
    }
}
