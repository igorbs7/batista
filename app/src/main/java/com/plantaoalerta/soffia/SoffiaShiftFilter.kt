package com.plantaoalerta.soffia

import com.plantaoalerta.domain.filter.TextNormalizer
import com.plantaoalerta.domain.model.AppSettings
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class SoffiaFilterEvaluation(
    val approved: Boolean,
    val detectedCategory: String,
    val normalizedShift: String,
    val rejectReason: String = ""
)

/**
 * Motor de filtros dedicado aos cards estruturados da Soffia Web:
 * - PULA completamente o detector de intenção e a IA do WhatsApp (toda entrada em "Disponíveis" já é oferta real).
 * - Aplica 3 critérios configuráveis:
 *   1) Modalidade (Cessão vs. Troca)
 *   2) Tipo / Especialidade (campo `grupo` + blacklist)
 *   3) Turno e Local (`turno` e `local`)
 * - Gera hash SHA-256 normalizado (`grupo`, `dataHora`, `colega`, `modalidade`) imune a variações de espaços/caixa.
 */
@Singleton
class SoffiaShiftFilter @Inject constructor() {

    private val pediatriaRegex = Regex("\\b(pediatria|pediatrico|pediatrica|pedi|ped|ps\\s*ped|upa\\s*ped|infantil|neonato)\\b")
    private val clinicoRegex = Regex("\\b(clinico|clinicos|clinica|clinica\\s+medica|cm|adulto|ps\\s*adulto|upa\\s*adulto)\\b")
    private val flexRegex = Regex("\\b(flex|flx|coringa|reforco\\s+flex)\\b")

    /**
     * Normaliza `grupo`, `dataHora`, `colega` e `modalidade` (trim, minúsculas, sem acentos,
     * colapso de espaços) e retorna SHA-256 determinístico para deduplicação de longa duração.
     */
    fun computeNormalizedHash(card: SoffiaExtractedCardDto): String {
        val g = TextNormalizer.normalize(card.grupo)
        val dt = TextNormalizer.normalize(card.dataHora)
        val col = TextNormalizer.normalize(card.colega)
        val mod = TextNormalizer.normalize(card.modalidade).ifBlank { "cessao" }
        val canonical = "$g||$dt||$col||$mod"
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun evaluate(card: SoffiaExtractedCardDto, settings: AppSettings): SoffiaFilterEvaluation {
        val modality = normalizeModality(card.modalidade)
        val normGrupo = TextNormalizer.normalize(card.grupo)
        val normLocal = TextNormalizer.normalize(card.local)
        val normCombined = "$normGrupo $normLocal ${TextNormalizer.normalize(card.turno)}".trim()
        val detectedShift = normalizeShiftCode(card.turno, card.dataHora)
        val detectedCategory = detectCategory(normGrupo, settings)

        // Critério 1: Modalidade (Cessão vs. Troca)
        if (modality == "TROCA" && !settings.soffiaAlertTroca) {
            return SoffiaFilterEvaluation(
                approved = false,
                detectedCategory = detectedCategory,
                normalizedShift = detectedShift,
                rejectReason = "Modalidade 'Troca' desativada nas configurações da Soffia"
            )
        }
        if (modality == "CESSAO" && !settings.soffiaAlertCessao) {
            return SoffiaFilterEvaluation(
                approved = false,
                detectedCategory = detectedCategory,
                normalizedShift = detectedShift,
                rejectReason = "Modalidade 'Cessão' desativada nas configurações da Soffia"
            )
        }

        // Critério 2: Tipo / Especialidade (grupo + blacklist global + grupos permitidos da Soffia)
        for (blocked in settings.blacklistKeywords) {
            val normBlocked = TextNormalizer.normalize(blocked)
            if (normBlocked.isNotBlank() && normCombined.contains(normBlocked)) {
                return SoffiaFilterEvaluation(
                    approved = false,
                    detectedCategory = detectedCategory,
                    normalizedShift = detectedShift,
                    rejectReason = "Termo na blacklist: \"$blocked\""
                )
            }
        }

        if (settings.soffiaAllowedGroups.isNotEmpty()) {
            val groupAllowed = settings.soffiaAllowedGroups.any { allowed ->
                val normAllowed = TextNormalizer.normalize(allowed)
                normAllowed.isNotBlank() && normGrupo.contains(normAllowed)
            }
            if (!groupAllowed) {
                return SoffiaFilterEvaluation(
                    approved = false,
                    detectedCategory = detectedCategory,
                    normalizedShift = detectedShift,
                    rejectReason = "Escala/grupo \"${card.grupo}\" fora dos grupos permitidos da Soffia"
                )
            }
        }

        val categoryError = checkCategoryAllowed(normGrupo, settings)
        if (categoryError != null) {
            return SoffiaFilterEvaluation(
                approved = false,
                detectedCategory = detectedCategory,
                normalizedShift = detectedShift,
                rejectReason = categoryError
            )
        }

        // Critério 3: Turno e Local
        if (settings.soffiaAllowedLocations.isNotEmpty()) {
            val locAllowed = settings.soffiaAllowedLocations.any { loc ->
                val normLoc = TextNormalizer.normalize(loc)
                normLoc.isNotBlank() && (normLocal.contains(normLoc) || normGrupo.contains(normLoc))
            }
            if (!locAllowed) {
                return SoffiaFilterEvaluation(
                    approved = false,
                    detectedCategory = detectedCategory,
                    normalizedShift = detectedShift,
                    rejectReason = "Local \"${card.local}\" fora dos locais permitidos"
                )
            }
        }

        for (blockedLoc in settings.soffiaBlockedLocations) {
            val normBlockedLoc = TextNormalizer.normalize(blockedLoc)
            if (normBlockedLoc.isNotBlank() && (normLocal.contains(normBlockedLoc) || normGrupo.contains(normBlockedLoc))) {
                return SoffiaFilterEvaluation(
                    approved = false,
                    detectedCategory = detectedCategory,
                    normalizedShift = detectedShift,
                    rejectReason = "Local bloqueado: \"$blockedLoc\""
                )
            }
        }

        if (!isShiftAllowed(detectedShift, settings)) {
            return SoffiaFilterEvaluation(
                approved = false,
                detectedCategory = detectedCategory,
                normalizedShift = detectedShift,
                rejectReason = "Turno \"$detectedShift\" desabilitado nas configurações"
            )
        }

        return SoffiaFilterEvaluation(
            approved = true,
            detectedCategory = detectedCategory,
            normalizedShift = detectedShift
        )
    }

    fun normalizeModality(raw: String): String {
        val norm = TextNormalizer.normalize(raw)
        return if (norm.contains("troca") || norm.contains("swap") || norm.contains("trade")) {
            "TROCA"
        } else {
            "CESSAO"
        }
    }

    fun normalizeShiftCode(rawShift: String, rawDateTime: String): String {
        val combined = "$rawShift $rawDateTime".uppercase()
        val paren = Regex("\\((TSN|SN|MT|REFOR[CÇ]O|24H|12H|6H|M|T|N)\\)").find(combined)
        if (paren != null) {
            return paren.groupValues[1].replace("REFORCO", "REFORÇO")
        }
        val clean = TextNormalizer.normalize(rawShift).uppercase()
        return when {
            clean.contains("TSN") -> "TSN"
            clean.contains("SN") || clean.contains("NOTURNO") -> "SN"
            clean.contains("MT") || clean.contains("DIURNO") -> "MT"
            clean.contains("REFORCO") -> "REFORÇO"
            clean.contains("24H") -> "24H"
            clean.contains("12H") -> "12H"
            clean.contains("6H") -> "6H"
            clean == "M" || clean.contains("MANHA") -> "M"
            clean == "T" || clean.contains("TARDE") -> "T"
            clean == "N" || clean.contains("NOITE") -> "N"
            else -> rawShift.trim().ifBlank { "Plantão" }
        }
    }

    private fun detectCategory(normGrupo: String, settings: AppSettings): String {
        if (pediatriaRegex.containsMatchIn(normGrupo)) return "Pediatria"
        if (flexRegex.containsMatchIn(normGrupo)) return "Flex"
        if (clinicoRegex.containsMatchIn(normGrupo)) return "Clínico"
        for (custom in settings.customCategoryKeywords) {
            val nc = TextNormalizer.normalize(custom)
            if (nc.isNotBlank() && normGrupo.contains(nc)) return custom.trim()
        }
        return "Geral"
    }

    private fun checkCategoryAllowed(normGrupo: String, settings: AppSettings): String? {
        val matched = mutableListOf<String>()
        if (pediatriaRegex.containsMatchIn(normGrupo)) matched.add("Pediatria")
        if (clinicoRegex.containsMatchIn(normGrupo)) matched.add("Clínico")
        if (flexRegex.containsMatchIn(normGrupo)) matched.add("Flex")

        if (matched.isEmpty()) return null

        val allowed = mutableSetOf<String>()
        if (settings.includeClinico) allowed.add("Clínico")
        if (settings.includePediatria) allowed.add("Pediatria")
        if (settings.includeFlex) allowed.add("Flex")

        return if (matched.any { it in allowed }) {
            null
        } else {
            "Especialidade excluída: ${matched.joinToString(", ")}"
        }
    }

    private fun isShiftAllowed(shiftCode: String, settings: AppSettings): Boolean {
        val normShift = TextNormalizer.normalize(shiftCode).uppercase()
        if (normShift == "PLANTAO" || normShift.isBlank()) return true
        val enabledSet = settings.enabledShifts.map { TextNormalizer.normalize(it).uppercase() }.toSet() +
            settings.customShiftKeywords.map { TextNormalizer.normalize(it).uppercase() }.toSet()
        if (enabledSet.isEmpty()) return true
        return normShift in enabledSet
    }
}
