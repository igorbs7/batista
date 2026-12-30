package com.plantaoalerta.domain.filter

import com.plantaoalerta.domain.model.AiClassificationOutcome
import com.plantaoalerta.domain.model.AiFallbackPolicy
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.ApprovalMethod
import com.plantaoalerta.domain.model.DiscardReason
import com.plantaoalerta.domain.model.FilterDecision
import com.plantaoalerta.domain.model.FilterMode
import com.plantaoalerta.domain.model.LocalClassificationResult
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HybridFilterEngine @Inject constructor(
    private val localClassifier: LocalShiftClassifier,
    private val aiClassifier: AiClassifierClient
) {
    /**
     * Executa o motor de filtragem conforme o modo configurado:
     * - LOCAL_ONLY: apenas regras e regex offline.
     * - AI_ONLY: aplica filtros básicos de ruído/blacklist e consulta IA (com fallback).
     * - HYBRID (Padrão): local decide casos claros; envia apenas ambíguos para IA (com fallback).
     */
    suspend fun evaluate(
        groupTitle: String,
        messageText: String,
        settings: AppSettings
    ): FilterDecision {
        val localResult = localClassifier.classify(messageText, settings)

        return when (settings.filterMode) {
            FilterMode.LOCAL_ONLY -> handleLocalOnly(localResult)
            FilterMode.AI_ONLY -> handleAiOnly(groupTitle, messageText, localResult, settings)
            FilterMode.HYBRID -> handleHybrid(groupTitle, messageText, localResult, settings)
        }
    }

    private fun handleLocalOnly(localResult: LocalClassificationResult): FilterDecision {
        return when (localResult) {
            is LocalClassificationResult.ValidOffer -> FilterDecision.Approved(
                detectedShift = localResult.detectedShift,
                detectedCategory = localResult.detectedCategory,
                approvalMethod = ApprovalMethod.LOCAL,
                detail = localResult.confidenceReason
            )
            is LocalClassificationResult.Ambiguous -> FilterDecision.Discarded(
                reason = DiscardReason.NO_SHIFT_MATCH,
                detail = "Modo Local: ${localResult.ambiguityReason}"
            )
            is LocalClassificationResult.Rejected -> FilterDecision.Discarded(
                reason = localResult.reason,
                detail = localResult.detail
            )
        }
    }

    private suspend fun handleAiOnly(
        groupTitle: String,
        messageText: String,
        localResult: LocalClassificationResult,
        settings: AppSettings
    ): FilterDecision {
        // Mesmo no modo Apenas IA, filtramos mídia sem texto, blacklist explícita e citações de fechamento
        // para economizar cota de API e respeitar exclusões absolutas do usuário.
        if (localResult is LocalClassificationResult.Rejected &&
            localResult.reason in setOf(
                DiscardReason.NOISE_MEDIA,
                DiscardReason.KEYWORD_BLACKLISTED,
                DiscardReason.QUOTED_REPLY_NON_OFFER
            )
        ) {
            return FilterDecision.Discarded(localResult.reason, localResult.detail)
        }

        val fallbackShift = when (localResult) {
            is LocalClassificationResult.ValidOffer -> localResult.detectedShift
            is LocalClassificationResult.Ambiguous -> localResult.candidateShift
            is LocalClassificationResult.Rejected -> "Plantão"
        }
        val fallbackCategory = when (localResult) {
            is LocalClassificationResult.ValidOffer -> localResult.detectedCategory
            is LocalClassificationResult.Ambiguous -> localResult.candidateCategory
            is LocalClassificationResult.Rejected -> "Geral"
        }

        return evaluateWithAiAndFallback(
            groupTitle = groupTitle,
            messageText = messageText,
            fallbackShift = fallbackShift,
            fallbackCategory = fallbackCategory,
            settings = settings
        )
    }

    private suspend fun handleHybrid(
        groupTitle: String,
        messageText: String,
        localResult: LocalClassificationResult,
        settings: AppSettings
    ): FilterDecision {
        return when (localResult) {
            is LocalClassificationResult.ValidOffer -> FilterDecision.Approved(
                detectedShift = localResult.detectedShift,
                detectedCategory = localResult.detectedCategory,
                approvalMethod = ApprovalMethod.LOCAL,
                detail = localResult.confidenceReason
            )
            is LocalClassificationResult.Rejected -> FilterDecision.Discarded(
                reason = localResult.reason,
                detail = localResult.detail
            )
            is LocalClassificationResult.Ambiguous -> evaluateWithAiAndFallback(
                groupTitle = groupTitle,
                messageText = messageText,
                fallbackShift = localResult.candidateShift,
                fallbackCategory = localResult.candidateCategory,
                settings = settings
            )
        }
    }

    private suspend fun evaluateWithAiAndFallback(
        groupTitle: String,
        messageText: String,
        fallbackShift: String,
        fallbackCategory: String,
        settings: AppSettings
    ): FilterDecision {
        return when (val outcome = aiClassifier.classify(groupTitle, messageText, settings)) {
            is AiClassificationOutcome.Success -> {
                if (!outcome.isOffer) {
                    FilterDecision.Discarded(
                        reason = DiscardReason.AI_REJECTED,
                        detail = "IA classificou como não-oferta (turno=${outcome.shift}, cat=${outcome.category})"
                    )
                } else {
                    // Respeita exclusão de categoria mesmo quando a IA identificar
                    if (!isCategoryAllowed(outcome.category, settings)) {
                        FilterDecision.Discarded(
                            reason = DiscardReason.CATEGORY_EXCLUDED,
                            detail = "IA identificou categoria excluída: ${outcome.category}"
                        )
                    } else {
                        FilterDecision.Approved(
                            detectedShift = outcome.shift.ifBlank { fallbackShift },
                            detectedCategory = outcome.category.ifBlank { fallbackCategory },
                            approvalMethod = ApprovalMethod.AI,
                            detail = "Validado via ${settings.aiProvider.name}"
                        )
                    }
                }
            }
            is AiClassificationOutcome.Failure -> {
                when (settings.aiFallbackPolicy) {
                    AiFallbackPolicy.TREAT_AS_VALID -> FilterDecision.Approved(
                        detectedShift = fallbackShift,
                        detectedCategory = fallbackCategory,
                        approvalMethod = ApprovalMethod.FALLBACK,
                        detail = "Fallback de segurança (${outcome.errorMessage})"
                    )
                    AiFallbackPolicy.DISCARD -> FilterDecision.Discarded(
                        reason = DiscardReason.AI_TIMEOUT_DISCARDED,
                        detail = "Falha/Timeout na IA (${outcome.errorMessage}) - política: descartar"
                    )
                }
            }
        }
    }

    private fun isCategoryAllowed(category: String, settings: AppSettings): Boolean {
        return when (category) {
            "Clínico" -> settings.includeClinico
            "Pediatria" -> settings.includePediatria
            "Flex" -> settings.includeFlex
            else -> true
        }
    }
}
