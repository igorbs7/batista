package com.plantaoalerta.domain.filter

import com.plantaoalerta.domain.ai.dto.AiJsonResponseParser
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.DiscardReason
import com.plantaoalerta.domain.model.LocalClassificationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalShiftClassifierTest {

    private val classifier = LocalShiftClassifier()
    private val defaultSettings = AppSettings()

    @Test
    fun `aprova oferta clara de passagem de plantao`() {
        val result = classifier.classify("Passo SN hoje na UPA Horizonte clínico", defaultSettings)
        assertTrue(result is LocalClassificationResult.ValidOffer)
        val valid = result as LocalClassificationResult.ValidOffer
        assertEquals("SN", valid.detectedShift)
        assertEquals("Clínico", valid.detectedCategory)
    }

    @Test
    fun `aprova formato direto de vaga disponivel TSN`() {
        val result = classifier.classify("Disponível vaga de TSN amanhã PS adulto", defaultSettings)
        assertTrue(result is LocalClassificationResult.ValidOffer)
        val valid = result as LocalClassificationResult.ValidOffer
        assertEquals("TSN", valid.detectedShift)
    }

    @Test
    fun `descarta opinioes e conversa comum localmente sem enviar para IA`() {
        val messages = listOf(
            "Segunda e sexta são dias terríveis",
            "O reforço TSN também foi uma ideia brilhante",
            "Acho que o plantão ontem foi muito cheio"
        )
        for (msg in messages) {
            val result = classifier.classify(msg, defaultSettings)
            assertTrue("Esperava descarte local imediato para: $msg (foi $result)", result is LocalClassificationResult.Rejected)
        }
    }

    @Test
    fun `bloqueia exclusoes semanticas de caso clinico, reforco figurado e promocoes`() {
        val semanticCases = listOf(
            "Passando caso de paciente suspeito de dengue pro chefe",
            "Passo caso do leito 4 para o plantonista",
            "Reforço o pedido para preencherem a folha de ponto",
            "Reforço que amanhã teremos reunião de escala",
            "Mensagem para reforçar a escala do mês",
            "Último dia de Black November MedCof com desconto no extensivo de residência!",
            "Seu pacote do AliExpress: pedido a caminho, entrega hoje",
            "Confira o ranking do simulado em https://medcof.com.br/ranking",
            "Entre no bot do grupo em t.me/ofertas_med",
            "Aproveite por apenas R$ 99,90 antes que expira"
        )
        for (msg in semanticCases) {
            val result = classifier.classify(msg, defaultSettings)
            assertTrue("Esperava exclusão semântica para: $msg (foi $result)", result is LocalClassificationResult.Rejected)
            assertEquals(DiscardReason.SEMANTIC_EXCLUSION, (result as LocalClassificationResult.Rejected).reason)
        }
    }

    @Test
    fun `rejeita pedido de plantao e disponibilidade pessoal`() {
        val cases = listOf(
            "Estou disponível para plantões M ou T amanhã",
            "Procuro SN hoje ou amanhã",
            "Alguém passando plantão hoje?",
            "Quero cobrir MT no sábado"
        )
        for (msg in cases) {
            val result = classifier.classify(msg, defaultSettings)
            assertTrue("Esperava rejeição para: $msg", result is LocalClassificationResult.Rejected)
            assertEquals(DiscardReason.NEGATIVE_INTENT, (result as LocalClassificationResult.Rejected).reason)
        }
    }

    @Test
    fun `rejeita resposta citada de fechamento mesmo citando oferta antiga`() {
        val quoted = "> Passo SN hoje na UPA Horizonte\njá peguei, obrigado!"
        val result = classifier.classify(quoted, defaultSettings)
        assertTrue(result is LocalClassificationResult.Rejected)
        assertEquals(DiscardReason.QUOTED_REPLY_NON_OFFER, (result as LocalClassificationResult.Rejected).reason)
    }

    @Test
    fun `respeita exclusao de categoria Pediatria`() {
        val noPedSettings = defaultSettings.copy(includePediatria = false)
        val result = classifier.classify("Passo SN hoje no PS Ped", noPedSettings)
        assertTrue(result is LocalClassificationResult.Rejected)
        assertEquals(DiscardReason.CATEGORY_EXCLUDED, (result as LocalClassificationResult.Rejected).reason)
    }

    @Test
    fun `respeita blacklist de locais e palavras-chave`() {
        val settings = defaultSettings.copy(blacklistKeywords = listOf("Telemedicina", "Hospital Sul"))
        val result = classifier.classify("Alguém cobre 12h amanhã no Hospital Sul?", settings)
        assertTrue(result is LocalClassificationResult.Rejected)
        assertEquals(DiscardReason.KEYWORD_BLACKLISTED, (result as LocalClassificationResult.Rejected).reason)
    }

    @Test
    fun `ignora midia sem legenda e ruido`() {
        val noises = listOf("📷 Foto", "Áudio", "Figurinha", "Chamada de voz perdida", "🔥🔥")
        for (msg in noises) {
            val result = classifier.classify(msg, defaultSettings)
            assertTrue("Esperava ruído para: $msg", result is LocalClassificationResult.Rejected)
            assertEquals(DiscardReason.NOISE_MEDIA, (result as LocalClassificationResult.Rejected).reason)
        }
    }

    @Test
    fun `parser JSON tolerante extrai JSON dentro de markdown e texto extra`() {
        val rawMarkdown = """
            Claro! Aqui está a classificação:
            ```json
            {"oferta": true, "turno": "sn"}
            ```
            Espero ter ajudado.
        """.trimIndent()

        val parsed = AiJsonResponseParser.parseOfferResponse(rawMarkdown)
        assertTrue(parsed.isSuccess)
        assertTrue(parsed.getOrThrow().oferta)
        assertEquals("SN", parsed.getOrThrow().turno)

        val rawStringBool = """Resposta: {"oferta": "false", "turno": "OUTRO"}"""
        val parsedFalse = AiJsonResponseParser.parseOfferResponse(rawStringBool)
        assertTrue(parsedFalse.isSuccess)
        assertFalse(parsedFalse.getOrThrow().oferta)
        assertEquals("Plantão", parsedFalse.getOrThrow().turno)

        val invalid = AiJsonResponseParser.parseOfferResponse("Desculpe, não entendi.")
        assertTrue(invalid.isFailure)
    }

    @Test
    fun `dedup hash normaliza acentos e pontuacao corretamente`() {
        val h1 = TextNormalizer.computeDedupHash("UPA Horizonte - Fixos", "Passo SN hoje!!")
        val h2 = TextNormalizer.computeDedupHash("upa horizonte fixos", "passo sn hoje")
        val h3 = TextNormalizer.computeDedupHash("UPA Centro", "passo sn hoje")
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)
    }
}
