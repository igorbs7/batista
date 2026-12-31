package com.plantaoalerta.domain.filter

import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.DiscardReason
import com.plantaoalerta.domain.model.LocalClassificationResult
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalShiftClassifier @Inject constructor() {

    private val noiseExactPatterns = setOf(
        "audio", "mensagem de voz", "voice message", "figurinha", "sticker",
        "foto", "photo", "imagem", "image", "video", "gif", "documento",
        "document", "contato", "contact", "localizacao", "location",
        "chamada de voz", "chamada de voz perdida", "chamada de video",
        "chamada de video perdida", "ligacao", "missed voice call", "missed video call",
        "mensagem apagada", "esta mensagem foi apagada", "this message was deleted",
        "voce apagou esta mensagem", "enquete", "poll", "ptt"
    )

    private val noisePrefixPatterns = listOf(
        "reagiu com ", "reacted ", "mensagem de voz (", "audio (",
        "chamada de voz", "chamada de video", "ligacao perdida",
        "voce foi adicionado", "adicionou ", "saiu", "removeu ",
        "mudou o assunto", "mudou o icone", "as mensagens e as ligacoes sao protegidas"
    )

    private val mediaEmojiPrefixRegex = Regex(
        "^[\\p{So}\\p{Cn}\\s]*(foto|video|audio|figurinha|sticker|gif|imagem|documento|chamada|mensagem de voz)(\\s*\\([0-9:]+\\))?$",
        RegexOption.IGNORE_CASE
    )

    // ===== EXCLUSÕES SEMÂNTICAS OBRIGATÓRIAS (LOCAL + PRÉ-FILTRO IA) =====

    /** 1. Passagem de caso clínico */
    private val clinicalCasePatterns = listOf(
        Regex("\\bpassando\\s+caso\\b"),
        Regex("\\bpasso\\s+caso\\b"),
        Regex("\\bsuspeit[oa]s?\\b"),
        Regex("\\bpacientes?\\b"),
        Regex("\\bchefe\\b")
    )

    /** 2. Uso figurado de "reforço" */
    private val figurativeReforcoPatterns = listOf(
        Regex("\\breforco\\s+o\\s+pedido\\b"),
        Regex("\\breforco\\s+que\\b"),
        Regex("\\b(para|pra)\\s+reforcar\\b"),
        Regex("\\breforco\\s+a\\s+importancia\\b"),
        Regex("\\breforco\\s+aqui\\b")
    )

    /** 3. Promoções, links, cursos, estudo/residência e compras */
    private val promoCourseShoppingRawPatterns = listOf(
        Regex("https?://", RegexOption.IGNORE_CASE),
        Regex("t\\.me/", RegexOption.IGNORE_CASE),
        Regex("\\br\\$", RegexOption.IGNORE_CASE)
    )

    private val promoCourseShoppingNormalizedPatterns = listOf(
        Regex("\\bdescontos?\\b"),
        Regex("\\bblack\\s+friday\\b"),
        Regex("\\bblack\\s+november\\b"),
        Regex("\\bexpira(m|ndo|ra)?\\b"),
        Regex("\\bultimo\\s+dia\\b"),
        Regex("\\bresidencia\\b"),
        Regex("\\bextensivo\\b"),
        Regex("\\branking\\b"),
        Regex("\\bbot\\b"),
        Regex("\\bpacote\\b"),
        Regex("\\bentrega\\b"),
        Regex("\\bpedido\\s+a\\s+caminho\\b"),
        Regex("\\bmedcof\\b"),
        Regex("\\baliexpress\\b"),
        Regex("\\bcupom\\b")
    )

    /** Respostas curtas de fechamento / confirmação */
    private val closingReplyPatterns = listOf(
        Regex("^(ja\\s+)?(peguei|fechei|fechado|passado|coberto|resolvido|combinado|consegui|pago|ta pago|foi|blz|beleza|ok|okay|show|valeu|vlw|obrigad[oa]|obg|brigad[oa]|grato|grata|tmj|pode deixar|eu pego|to pegando|fiquei|ja era|encerrado|preenchido|vaga preenchida)[!.?\\s]*$"),
        Regex("\\b(ja\\s+peguei|ja\\s+fecharam|ja\\s+passaram|ja\\s+cobriram|ja\\s+foi\\s+pego|ja\\s+preenchido|vaga\\s+fechada|fechado\\s+pessoal|obrigad[oa]\\s+pessoal|consegui\\s+passar|ja\\s+consegui)\\b")
    )

    /** Intenção negativa: pedido de plantão, disponibilidade pessoal ou vaga já fechada */
    private val negativeIntentPatterns = listOf(
        Regex("\\b(estou|to|fico|estarei|me\\s+encontro)\\s+(a\\s+disposicao|disponivel|livre)\\b"),
        Regex("\\bdisponivel\\s+(para|pra|p/|pro|nos?)\\s+(plant[ao]es?|cobrir|fazer|pegar|m|t|n|sn|mt|tsn)\\b"),
        Regex("\\b(procuro|procurando|busco|buscando|quero\\s+pegar|quero\\s+cobrir|quero\\s+fazer|preciso\\s+de\\s+plant[ao]|aceito\\s+plant[ao]es?|pegando\\s+plant[ao]es?)\\b"),
        Regex("\\b(alguem\\s+passando|alguem\\s+tem\\s+plant[ao]|quem\\s+(esta|ta)\\s+passando|tem\\s+algum\\s+plant[ao]|algum\\s+plant[ao]\\s+(ai|disponivel)\\?)\\b"),
        Regex("\\b(ja\\s+peguei|ja\\s+fechei|ja\\s+fecharam|ja\\s+passaram|ja\\s+cobriram|ja\\s+consegui\\s+passar|ja\\s+preenchida|plant[ao]\\s+fechado|vaga\\s+fechada|vaga\\s+preenchida)\\b")
    )

    /** Opiniões, reclamações e conversa comum sem verbo de oferta (descartar localmente sem gastar IA) */
    private val opinionOrCommentaryPatterns = listOf(
        Regex("\\b(sao\\s+dias\\s+terriveis|dia\\s+terrivel|terriveis|terrivel|horrivel|pessim[oa]|ideia\\s+brilhante|foi\\s+uma\\s+ideia|tambem\\s+foi\\s+uma|acho\\s+que|achei\\s+que|concordo|discordo|parabens|absurdo|sacanagem|ridiculo|vergonha|reclamacao|kkk+|haha+|rsrs+)\\b")
    )

    /** Verbos e expressões fortes de oferta / passagem real de plantão */
    private val positiveOfferPatterns = listOf(
        Regex("\\b(passo|passando|repasso|repassando|repasse|doando|doo|cedendo|cedo|ofereco|oferecendo|troco|trocando|troca\\s+de)\\b"),
        Regex("\\b(alguem\\s+(cobre|pode\\s+cobrir|pra\\s+cobrir|para\\s+cobrir|quer\\s+cobrir|faz|quer\\s+fazer|pega|quer\\s+pegar|assume|interessa))\\b"),
        Regex("\\b(quem\\s+(cobre|pode\\s+cobrir|faz|pega|quer\\s+cobrir))\\b"),
        Regex("\\b(preciso\\s+passar|precisando\\s+passar|preciso\\s+de\\s+cobertura|precisando\\s+de\\s+cobertura|precisa\\s+cobrir)\\b"),
        Regex("\\b(vaga\\s+(de|para|pra|em|aberta|disponivel)|disponivel\\s+vaga|vagas?\\s+abertas?|plant[ao]\\s+(disponivel|aberto|em\\s+aberto|livre|vago)|sobrando|em\\s+aberto|passagem\\s+de\\s+plant[ao])\\b"),
        Regex("\\b(furo\\s+de\\s+escala|buraco\\s+na\\s+escala|escala\\s+aberta|cobertura\\s+urgente|plant[ao]\\s+urgente)\\b")
    )

    /** Contexto de data / horário / unidade de plantão exigido para validar abreviações curtas */
    private val dateTimeOrUnitContextRegex = Regex(
        "\\b(hoje|amanha|sabado|domingo|segunda|terca|quarta|quinta|sexta|\\d{1,2}/\\d{1,2}|\\d{1,2}h|\\d{1,2}:\\d{2}|upa|ps|pronto\\s+socorro|hospital|hosp|ubs|ama|ame|samu|uti|enfermaria|sala\\s+vermelha|sala\\s+amarela|emergencia|escala|plant[ao]es?)\\b"
    )

    // Padrões de categorias
    private val pediatriaRegex = Regex("\\b(pediatria|pediatrico|pediatrica|pedi|ped|ps\\s*ped|upa\\s*ped|infantil|neonato|neonatologia)\\b")
    private val clinicoRegex = Regex("\\b(clinico|clinica|clinica\\s+medica|cm|adulto|ps\\s*adulto|upa\\s*adulto|emergencia\\s+adulto|sala\\s+vermelha|sala\\s+amarela)\\b")
    private val flexRegex = Regex("\\b(flex|flx|coringa|plant[ao]\\s+flex)\\b")

    /**
     * Padrões de turnos com word boundaries (\b) estritos para evitar falsos positivos
     * dentro de palavras comuns.
     */
    private val shiftPatterns: List<Pair<String, Regex>> = listOf(
        "TSN" to Regex("\\btsn\\b|\\btarde\\s*[+e/]\\s*(sn|noite|noturno)\\b"),
        "SN" to Regex("\\bsn\\b|\\bservico\\s+noturno\\b|\\bnoturno\\b|\\bcorujao\\b"),
        "MT" to Regex("\\bmt\\b|\\bmanha\\s*[+e/]\\s*tarde\\b|\\bdiurno\\b|\\bsd\\b|\\bservico\\s+diurno\\b"),
        "REFORÇO" to Regex("\\breforco\\b"),
        "24H" to Regex("\\b24\\s*h(oras|s)?\\b"),
        "12H" to Regex("\\b12\\s*h(oras|s)?\\b"),
        "6H" to Regex("\\b0?6\\s*h(oras|s)?\\b"),
        "M" to Regex("\\b(m|manha|matutino)\\b"),
        "T" to Regex("\\b(t|tarde|vespertino)\\b"),
        "N" to Regex("\\b(n|noite)\\b")
    )

    fun classify(rawMessage: String, settings: AppSettings): LocalClassificationResult {
        // 1. Prioriza o texto atual da resposta (removendo citações antigas)
        val (effectiveRaw, hadQuote) = TextNormalizer.extractCurrentReplyText(rawMessage)
        val normalized = TextNormalizer.normalize(effectiveRaw)

        // 2. Filtro de ruído / mídia sem texto útil
        if (isNoiseMessage(effectiveRaw, normalized)) {
            return LocalClassificationResult.Rejected(
                reason = DiscardReason.NOISE_MEDIA,
                detail = "Mensagem sem texto útil (mídia, áudio, figurinha ou status)"
            )
        }

        // 3. Se havia citação e a resposta atual é fechamento/confirmação -> rejeita imediatamente
        if (hadQuote && closingReplyPatterns.any { it.containsMatchIn(normalized) }) {
            return LocalClassificationResult.Rejected(
                reason = DiscardReason.QUOTED_REPLY_NON_OFFER,
                detail = "Resposta citada de fechamento/confirmação: \"${effectiveRaw.take(80)}\""
            )
        }

        // 4. Exclusões semânticas obrigatórias (caso clínico, uso figurado de 'reforço', promoções/links/cursos/compras)
        checkSemanticExclusions(effectiveRaw, normalized)?.let { exclusionDetail ->
            return LocalClassificationResult.Rejected(
                reason = DiscardReason.SEMANTIC_EXCLUSION,
                detail = exclusionDetail
            )
        }

        // 5. Respostas curtas puramente de fechamento
        val hasStrongOfferVerb = positiveOfferPatterns.any { it.containsMatchIn(normalized) }
        if (closingReplyPatterns.any { it.containsMatchIn(normalized) } && !hasStrongOfferVerb) {
            return LocalClassificationResult.Rejected(
                reason = DiscardReason.NEGATIVE_INTENT,
                detail = "Mensagem de fechamento/confirmação: \"${effectiveRaw.take(80)}\""
            )
        }

        // 6. Blacklist de palavras-chave / locais configurada pelo usuário
        for (blacklisted in settings.blacklistKeywords) {
            val normTerm = TextNormalizer.normalize(blacklisted)
            if (normTerm.isNotBlank() && normalized.contains(normTerm)) {
                return LocalClassificationResult.Rejected(
                    reason = DiscardReason.KEYWORD_BLACKLISTED,
                    detail = "Termo bloqueado encontrado: \"$blacklisted\""
                )
            }
        }

        // 7. Filtro negativo de intenção (pedido de plantão / disponibilidade pessoal)
        val hasNegativeIntent = negativeIntentPatterns.any { it.containsMatchIn(normalized) }
        if (hasNegativeIntent && !hasStrongOfferVerb) {
            return LocalClassificationResult.Rejected(
                reason = DiscardReason.NEGATIVE_INTENT,
                detail = "Identificado pedido de plantão ou disponibilidade pessoal"
            )
        }

        // 8. Descarta opiniões, reclamações e comentários comuns sem verbo de passagem (economiza tokens da IA)
        if (!hasStrongOfferVerb && opinionOrCommentaryPatterns.any { it.containsMatchIn(normalized) }) {
            return LocalClassificationResult.Rejected(
                reason = DiscardReason.NO_SHIFT_MATCH,
                detail = "Comentário/opinião comum sem verbo de passagem de plantão"
            )
        }

        // 9. Identificar categorias (Clínico, Pediatria, Flex e customizadas)
        val detectedCategories = detectCategories(normalized, settings)
        checkCategoryExclusion(detectedCategories, settings)?.let { excludedDetail ->
            return LocalClassificationResult.Rejected(
                reason = DiscardReason.CATEGORY_EXCLUDED,
                detail = excludedDetail
            )
        }
        val primaryCategory = detectedCategories.firstOrNull() ?: "Geral"

        // 10. Identificar turnos com word boundaries (\b) estritos
        val detectedShifts = detectShifts(normalized, settings)
        val shiftSummary = detectedShifts.joinToString(" / ")

        val hasDateTimeOrUnitContext = dateTimeOrUnitContextRegex.containsMatchIn(normalized)
        val hasMedicalContext = hasDateTimeOrUnitContext || detectedCategories.isNotEmpty()
        val wordCount = normalized.split(" ").count { it.isNotBlank() }

        // 11. Oferta válida de alta confiança (verbo explícito de passagem + turno ou contexto de data/unidade)
        if (hasStrongOfferVerb && (detectedShifts.isNotEmpty() || hasMedicalContext)) {
            return LocalClassificationResult.ValidOffer(
                detectedShift = shiftSummary.ifBlank { "Plantão" },
                detectedCategory = primaryCategory,
                confidenceReason = "Alta confiança local: verbo de passagem + turno/contexto"
            )
        }

        // 12. Formato ultra-direto típico de grupo de plantão (ex: "SN hoje UPA", "TSN amanhã clínico")
        // Exige turno + contexto de data/horário/unidade, mensagem concisa (<= 8 palavras) e sem sinal de conversa/opinião
        if (detectedShifts.isNotEmpty() && hasDateTimeOrUnitContext && wordCount <= 8 && !hasNegativeIntent && !isConversationalSentence(normalized)) {
            return LocalClassificationResult.ValidOffer(
                detectedShift = shiftSummary,
                detectedCategory = primaryCategory,
                confidenceReason = "Alta confiança local: formato conciso de passagem ($shiftSummary)"
            )
        }

        // 13. Casos genuinamente ambíguos (candidatos econômicos para IA no modo Híbrido)
        // Exige verbo de oferta OU (turno + contexto de data/horário/unidade em frase não-opinativa)
        if (hasStrongOfferVerb || (detectedShifts.isNotEmpty() && hasDateTimeOrUnitContext && wordCount <= 22 && !isConversationalSentence(normalized))) {
            if (isPureGreeting(normalized)) {
                return LocalClassificationResult.Rejected(
                    reason = DiscardReason.NO_SHIFT_MATCH,
                    detail = "Saudação ou conversa comum sem oferta"
                )
            }
            return LocalClassificationResult.Ambiguous(
                candidateShift = shiftSummary.ifBlank { "Plantão" },
                candidateCategory = primaryCategory,
                ambiguityReason = "Possível oferta de plantão (${shiftSummary.ifBlank { "sem turno explícito" }}) — requer confirmação da IA"
            )
        }

        // 14. Descarte local imediato (evita gastar tokens de IA em conversas aleatórias)
        return LocalClassificationResult.Rejected(
            reason = DiscardReason.NO_SHIFT_MATCH,
            detail = "Sem verbo de oferta nem contexto válido de passagem de plantão"
        )
    }

    private fun checkSemanticExclusions(rawText: String, normalized: String): String? {
        for (pattern in promoCourseShoppingRawPatterns) {
            val match = pattern.find(rawText)
            if (match != null) {
                return "Exclusão semântica (link/preço/promoção): \"${match.value}\""
            }
        }
        for (pattern in promoCourseShoppingNormalizedPatterns) {
            val match = pattern.find(normalized)
            if (match != null) {
                return "Exclusão semântica (promoção/curso/compra): \"${match.value}\""
            }
        }
        for (pattern in clinicalCasePatterns) {
            val match = pattern.find(normalized)
            if (match != null) {
                return "Exclusão semântica (passagem de caso clínico): \"${match.value}\""
            }
        }
        for (pattern in figurativeReforcoPatterns) {
            val match = pattern.find(normalized)
            if (match != null) {
                return "Exclusão semântica (uso figurado de 'reforço'): \"${match.value}\""
            }
        }
        return null
    }

    private fun isConversationalSentence(normalized: String): Boolean {
        // Frases narrativas/opinião com verbos de estado no passado ou opinião pessoal
        val narrativeRegex = Regex("\\b(foi\\s+um|foi\\s+uma|eram|estava\\s+muito|achei|pensei|disseram|falaram|sao\\s+dias|nao\\s+aguento|que\\s+loucura|muito\\s+cheio|muito\\s+lotado)\\b")
        return narrativeRegex.containsMatchIn(normalized)
    }

    private fun isNoiseMessage(raw: String, normalized: String): Boolean {
        if (normalized.isBlank()) return true
        if (normalized.none { it.isLetterOrDigit() }) return true
        if (normalized in noiseExactPatterns) return true
        if (noisePrefixPatterns.any { normalized.startsWith(it) }) return true
        if (mediaEmojiPrefixRegex.matches(raw.trim())) return true
        return false
    }

    private fun isPureGreeting(normalized: String): Boolean {
        val greetingRegex = Regex("^(bom\\s+dia|boa\\s+tarde|boa\\s+noite|ola|oi|e\\s+ai|tudo\\s+bem|pessoal|galera|doutores?|colegas?)[\\s,!?.]*$")
        return greetingRegex.matches(normalized)
    }

    private fun detectCategories(normalized: String, settings: AppSettings): List<String> {
        val found = mutableListOf<String>()
        if (pediatriaRegex.containsMatchIn(normalized)) found.add("Pediatria")
        if (clinicoRegex.containsMatchIn(normalized)) found.add("Clínico")
        if (flexRegex.containsMatchIn(normalized)) found.add("Flex")

        for (custom in settings.customCategoryKeywords) {
            val normCustom = TextNormalizer.normalize(custom)
            if (normCustom.isNotBlank() && Regex("\\b${Regex.escape(normCustom)}\\b").containsMatchIn(normalized)) {
                found.add(custom.trim())
            }
        }
        return found.distinct()
    }

    private fun checkCategoryExclusion(detectedCategories: List<String>, settings: AppSettings): String? {
        if (detectedCategories.isEmpty()) return null

        val allowed = mutableSetOf<String>()
        if (settings.includeClinico) allowed.add("Clínico")
        if (settings.includePediatria) allowed.add("Pediatria")
        if (settings.includeFlex) allowed.add("Flex")
        allowed.addAll(settings.customCategoryKeywords.map { it.trim() }.filter { it.isNotBlank() })

        val hasAnyAllowed = detectedCategories.any { it in allowed }
        if (!hasAnyAllowed) {
            return "Categoria excluída nas configurações: ${detectedCategories.joinToString(", ")}"
        }
        return null
    }

    private fun detectShifts(normalized: String, settings: AppSettings): List<String> {
        val enabledNorm = settings.enabledShifts.map { TextNormalizer.normalize(it).uppercase() }.toSet()
        val found = mutableListOf<String>()

        for ((shiftCode, regex) in shiftPatterns) {
            val codeKey = TextNormalizer.normalize(shiftCode).uppercase()
            if (codeKey in enabledNorm && regex.containsMatchIn(normalized)) {
                if (shiftCode == "M" && "MT" in found) continue
                if (shiftCode == "T" && ("MT" in found || "TSN" in found)) continue
                if (shiftCode == "SN" && "TSN" in found) continue
                if (shiftCode == "N" && ("SN" in found || "TSN" in found)) continue
                found.add(shiftCode)
            }
        }

        for (customShift in settings.customShiftKeywords) {
            val normCustom = TextNormalizer.normalize(customShift)
            if (normCustom.isNotBlank()) {
                val pattern = Regex("\\b${Regex.escape(normCustom)}\\b")
                if (pattern.containsMatchIn(normalized)) {
                    found.add(customShift.trim().uppercase())
                }
            }
        }

        return found.distinct()
    }
}
