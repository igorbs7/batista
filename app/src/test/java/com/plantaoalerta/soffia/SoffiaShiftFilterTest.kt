package com.plantaoalerta.soffia

import com.plantaoalerta.domain.model.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoffiaShiftFilterTest {

    private val filter = SoffiaShiftFilter()
    private val defaultSettings = AppSettings(
        soffiaAlertCessao = true,
        soffiaAlertTroca = false,
        includeClinico = true,
        includePediatria = false,
        includeFlex = true
    )

    @Test
    fun `aprova cessao clinica SN e extrai sigla corretamente`() {
        val card = SoffiaExtractedCardDto(
            grupo = "CLINICOS - HORIZONTE IGC",
            local = "UPA HORIZONTE",
            modalidade = "CESSAO",
            colega = "Larissa Caroline Ferreira Rocha",
            dataHora = "2027-01-09 19:00:00",
            turno = "19h00 - 07h00 (SN)"
        )
        val result = filter.evaluate(card, defaultSettings)
        assertTrue(result.approved)
        assertEquals("SN", result.normalizedShift)
        assertEquals("Clínico", result.detectedCategory)
    }

    @Test
    fun `ignora troca quando soffiaAlertTroca estiver desativado`() {
        val card = SoffiaExtractedCardDto(
            grupo = "FLEX - HORIZONTE IGC",
            local = "UPA HORIZONTE",
            modalidade = "TROCA",
            colega = "Dr. Joao",
            dataHora = "2027-01-10 07:00:00",
            turno = "07h00 - 19h00 (MT)"
        )
        val resultOff = filter.evaluate(card, defaultSettings)
        assertFalse(resultOff.approved)

        val resultOn = filter.evaluate(card, defaultSettings.copy(soffiaAlertTroca = true))
        assertTrue(resultOn.approved)
        assertEquals("MT", resultOn.normalizedShift)
    }

    @Test
    fun `bloqueia pediatria e termos da blacklist na Soffia`() {
        val pedCard = SoffiaExtractedCardDto(
            grupo = "PEDIATRIA - UPA HORIZONTE",
            local = "UPA HORIZONTE",
            modalidade = "CESSAO",
            colega = "Dra. Ana",
            dataHora = "2027-01-11 19:00:00",
            turno = "19h00 - 07h00 (SN)"
        )
        assertFalse(filter.evaluate(pedCard, defaultSettings).approved)

        val blockedLocSettings = defaultSettings.copy(soffiaBlockedLocations = listOf("UPA SUL"))
        val locCard = SoffiaExtractedCardDto(
            grupo = "REFORÇO FLEX - UPA SUL",
            local = "UPA SUL",
            modalidade = "CESSAO",
            colega = "Dr. Carlos",
            dataHora = "2027-01-12 19:00:00",
            turno = "19h00 - 07h00 (SN)"
        )
        assertFalse(filter.evaluate(locCard, blockedLocSettings).approved)
    }

    @Test
    fun `hash normalizado e imune a variacoes de caixa, acentos e espacos`() {
        val c1 = SoffiaExtractedCardDto(
            grupo = "  REFORÇO   FLEX - UPA HORIZONTE ",
            local = "UPA HORIZONTE",
            modalidade = "CESSAO",
            colega = "Larissa   Caroline",
            dataHora = "2027-01-09 19:00:00",
            turno = "SN"
        )
        val c2 = SoffiaExtractedCardDto(
            grupo = "reforco flex - upa horizonte",
            local = "UPA HORIZONTE",
            modalidade = "cessao",
            colega = "larissa caroline",
            dataHora = "2027-01-09  19:00:00",
            turno = "SN"
        )
        val c3 = c1.copy(modalidade = "TROCA")

        assertEquals(filter.computeNormalizedHash(c1), filter.computeNormalizedHash(c2))
        assertNotEquals(filter.computeNormalizedHash(c1), filter.computeNormalizedHash(c3))
    }
}
