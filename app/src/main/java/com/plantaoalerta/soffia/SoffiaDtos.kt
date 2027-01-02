package com.plantaoalerta.soffia

import androidx.annotation.Keep
import kotlinx.serialization.Serializable

/**
 * DTO protegido com @Keep para desserialização segura do JSON extraído do DOM da Soffia Web
 * mesmo em builds Release com ProGuard/R8 ativado.
 */
@Keep
@Serializable
data class SoffiaExtractedCardDto(
    val grupo: String = "",
    val local: String = "",
    /** "TROCA" ou "CESSAO" */
    val modalidade: String = "CESSAO",
    val colega: String = "",
    val dataHora: String = "",
    val turno: String = "",
    val rawText: String = ""
)

@Keep
@Serializable
data class SoffiaScrapePayloadDto(
    /** "OK", "SESSION_EXPIRED", "DOM_MISSING" */
    val status: String = "DOM_MISSING",
    val url: String = "",
    val anchorFound: Boolean = false,
    val clickedMobileTab: Boolean = false,
    val closedPopups: Int = 0,
    val cards: List<SoffiaExtractedCardDto> = emptyList(),
    val domSnippet: String = ""
)

enum class SoffiaMonitorStatus(val label: String) {
    IDLE("Inativo"),
    CHECKING("Sincronizando..."),
    CONNECTED("Conectado"),
    SESSION_EXPIRED("Sessão expirada"),
    WAITING_NETWORK("Aguardando rede"),
    PAUSED_QUIET_HOURS("Pausado (Horário de Silêncio)"),
    PAUSED_GLOBAL("Pausado"),
    DOM_ERROR("Erro de leitura/DOM")
}

data class SoffiaRuntimeState(
    val status: SoffiaMonitorStatus = SoffiaMonitorStatus.IDLE,
    val lastSyncMillis: Long = 0L,
    val lastLoginMillis: Long = 0L,
    val activeShiftsCount: Int = 0,
    val consecutiveDomErrors: Int = 0,
    val lastDomSnippet: String = "",
    val lastUrl: String = "",
    val lastStatusDetail: String = ""
)

data class SoffiaSyncResult(
    val status: SoffiaMonitorStatus,
    val syncedCount: Int = 0,
    val newAlertsCount: Int = 0,
    val sessionExpired: Boolean = false,
    val domError: Boolean = false,
    val currentUrl: String = "",
    val message: String
)
