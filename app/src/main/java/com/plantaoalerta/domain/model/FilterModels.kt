package com.plantaoalerta.domain.model

sealed class LocalClassificationResult {
    data class ValidOffer(
        val detectedShift: String,
        val detectedCategory: String,
        val confidenceReason: String
    ) : LocalClassificationResult()

    data class Ambiguous(
        val candidateShift: String,
        val candidateCategory: String,
        val ambiguityReason: String
    ) : LocalClassificationResult()

    data class Rejected(
        val reason: DiscardReason,
        val detail: String
    ) : LocalClassificationResult()
}

sealed class FilterDecision {
    data class Approved(
        val detectedShift: String,
        val detectedCategory: String,
        val approvalMethod: ApprovalMethod,
        val detail: String
    ) : FilterDecision()

    data class Discarded(
        val reason: DiscardReason,
        val detail: String
    ) : FilterDecision()
}

sealed class AiClassificationOutcome {
    data class Success(
        val isOffer: Boolean,
        val shift: String,
        val category: String
    ) : AiClassificationOutcome()

    data class Failure(
        val errorMessage: String
    ) : AiClassificationOutcome()
}
