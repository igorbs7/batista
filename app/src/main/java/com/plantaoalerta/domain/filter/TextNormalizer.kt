package com.plantaoalerta.domain.filter

import java.security.MessageDigest
import java.text.Normalizer

object TextNormalizer {
    private val combiningMarksRegex = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val multiSpaceRegex = Regex("\\s+")
    private val dedupStripRegex = Regex("[^a-z0-9\\s]")

    /**
     * Remove acentos, converte para minúsculas e normaliza espaços.
     */
    fun normalize(input: String): String {
        val decomposed = Normalizer.normalize(input.trim(), Normalizer.Form.NFD)
        val withoutAccents = combiningMarksRegex.replace(decomposed, "")
        return multiSpaceRegex.replace(withoutAccents.lowercase(), " ").trim()
    }

    /**
     * Gera hash SHA-256 determinístico combinando grupo normalizado + texto normalizado
     * para deduplicação precisa dentro da janela configurada.
     */
    fun computeDedupHash(groupTitle: String, messageText: String): String {
        val normGroup = dedupStripRegex.replace(normalize(groupTitle), "")
        val normText = dedupStripRegex.replace(normalize(messageText), "")
        val payload = "$normGroup::$normText"
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Separa possível trecho citado da resposta atual do remetente.
     * Retorna Pair(textoAtualParaAnalisar, haviaCitacao).
     */
    fun extractCurrentReplyText(rawText: String): Pair<String, Boolean> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return "" to false

        val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size <= 1) {
            // Checa formato inline: "texto citado" resposta atual
            val inlineQuoteRegex = Regex("^[\"\u201C\u00AB](.{4,180}?)[\"\u201D\u00BB]\\s*[-:\\u2014]?\\s*(.+)$")
            val match = inlineQuoteRegex.find(trimmed)
            if (match != null) {
                val reply = match.groupValues[2].trim()
                if (reply.isNotEmpty()) return reply to true
            }
            return trimmed to false
        }

        // Padrões de citação em notificações WhatsApp / Telegram
        val quotedLineIndices = mutableSetOf<Int>()
        for (i in lines.indices) {
            val line = lines[i]
            val norm = normalize(line)
            val isQuoteMarker = line.startsWith(">") ||
                line.startsWith("|") ||
                line.startsWith("\u201C") ||
                line.startsWith("\"") ||
                norm.startsWith("respondendo a ") ||
                norm.startsWith("replying to ") ||
                norm.startsWith("em resposta a ")
            if (isQuoteMarker) {
                quotedLineIndices.add(i)
            }
        }

        if (quotedLineIndices.isNotEmpty()) {
            val nonQuotedLines = lines.filterIndexed { idx, _ -> idx !in quotedLineIndices }
            if (nonQuotedLines.isNotEmpty()) {
                return nonQuotedLines.joinToString(" ").trim() to true
            }
        }

        return trimmed to false
    }
}
