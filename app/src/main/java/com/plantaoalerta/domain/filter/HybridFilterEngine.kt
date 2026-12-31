package com.plantaoalerta.domain.filter

import com.plantaoalerta.domain.model.AiClassificationOutcome
import com.plantaoalerta.domain.model.AiProvider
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
     * Motor de classificação com garantia anti-alarme falso:
     * - Apenas aprovação explícita (Local de alta confiança OU IA retornando oferta=true) dispara alarme.
     * - Qualquer falha, timeout, erro HTTP, JSON inválido ou modelo local indisponível DESCARTA
     *   silenciosamente e registra o erro exato no Log de Diagnóstico.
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
                aiModelUsed = "Local (Regex)",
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
        // Mesmo no modo Apenas IA, bloqueamos mídia sem texto, exclusões semânticas,
        // blacklist explícita e respostas citadas de fechamento antes de gastar tokens.
        if (localResult is LocalClassificationResult.Rejected &&
            localResult.reason in setOf(
                DiscardReason.NOISE_MEDIA,
                DiscardReason.SEMANTIC_EXCLUSION,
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

        return evaluateWithStrictAi(
            groupTitle = groupTitle,
            messageText = messageText,
            candidateShift = fallbackShift,
            candidateCategory = fallbackCategory,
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
                aiModelUsed = "Local (Regex)",
                detail = localResult.confidenceReason
            )
            is LocalClassificationResult.Rejected -> FilterDecision.Discarded(
                reason = localResult.reason,
                detail = localResult.detail
            )
            is LocalClassificationResult.Ambiguous -> evaluateWithStrictAi(
                groupTitle = groupTitle,
                messageText = messageText,
                candidateShift = localResult.candidateShift,
                candidateCategory = localResult.candidateCategory,
                settings = settings
            )
        }
    }

    private suspend fun evaluateWithStrictAi(
        groupTitle: String,
        messageText: String,
        candidateShift: String,
        candidateCategory: String,
        settings: AppSettings
    ): FilterDecision {
        return when (val outcome = aiClassifier.classify(groupTitle, messageText, settings)) {
            is AiClassificationOutcome.Success -> {
                if (!outcome.isOffer) {
                    FilterDecision.Discarded(
                        reason = DiscardReason.AI_REJECTED,
                        detail = "IA (${outcome.modelUsed.ifBlank { settings.aiProvider.displayName }}) classificou oferta=false (turno=${outcome.shift})"
                    )
                } else {
                    val resolvedCategory = if (outcome.category != "Geral") outcome.category else candidateCategory
                    if (!isCategoryAllowed(resolvedCategory, settings)) {
                        FilterDecision.Discarded(
                            reason = DiscardReason.CATEGORY_EXCLUDED,
                            detail = "IA identificou categoria excluída: $resolvedCategory"
                        )
                    } else {
                        val method = if (settings.aiProvider == AiProvider.LOCAL_ON_DEVICE) {
                            ApprovalMethod.LOCAL_AI
                        } else {
                            ApprovalMethod.AI
                        }
                        FilterDecision.Approved(
                            detectedShift = outcome.shift.ifBlank { candidateShift },
                            detectedCategory = resolvedCategory,
                            approvalMethod = method,
                            aiModelUsed = outcome.modelUsed.ifBlank { settings.aiModel },
                            detail = "Aprovado explicitamente via ${settings.aiProvider.displayName} (${outcome.modelUsed})"
                        )
                    }
                }
            }

            is AiClassificationOutcome.Failure -> {
                // Inversão do Fallback (Anti-Alarme Falso): SEMPRE descarta silenciosamente e registra erro real
                FilterDecision.Discarded(
                    reason = DiscardReason.AI_TIMEOUT_DISCARDED,
                    detail = "Fallback seguro (descartado): ${outcome.errorMessage}"
                )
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
