package com.plantaoalerta.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ApprovalMethod(val label: String) {
    LOCAL("Local"),
    AI("IA"),
    LOCAL_AI("IA Local"),
    SOFFIA_WEB("Soffia Web"),
    FALLBACK("Fallback"),
    TEST("Teste")
}

@Serializable
enum class AlertActionTaken(val label: String) {
    PENDING("Pendente"),
    OPENED("Aberto"),
    SNOOZED("Adiado"),
    DISMISSED("Dispensado"),
    CANCELLED("Cancelado"),
    RULE_PAUSED("Regra Pausada"),
    EXPIRED("Expirado")
}

@Serializable
enum class DiscardReason(val label: String, val description: String) {
    GROUP_SUMMARY("Resumo do Sistema", "Notificação agrupada (FLAG_GROUP_SUMMARY) ignorada"),
    STATUS_NOTIFICATION("Status/Serviço", "Notificação de status/sincronização do app"),
    MONITORING_PAUSED("Monitoramento Pausado", "Monitoramento desativado pelo usuário ou Tile"),
    QUIET_HOURS("Horário de Silêncio", "Dentro da janela de silêncio agendada"),
    APP_NOT_MONITORED("App Não Monitorado", "Pacote fora da lista de apps selecionados"),
    OUTSIDE_WHITELIST("Fora da Whitelist", "Grupo/remetente não corresponde estritamente à whitelist"),
    GROUP_BLACKLISTED("Grupo na Blacklist", "Grupo/remetente bloqueado na blacklist"),
    RULE_PAUSED("Regra Pausada", "Monitoramento pausado temporariamente para esta regra/grupo"),
    DUPLICATE("Duplicata", "Mensagem idêntica já recebida dentro da janela de deduplicação"),
    NOISE_MEDIA("Ruído / Mídia", "Áudio, figurinha, imagem sem legenda ou chamada"),
    QUOTED_REPLY_NON_OFFER("Resposta Citada", "Resposta curta/fechamento citando mensagem antiga"),
    NEGATIVE_INTENT("Intenção Negativa", "Pedido de plantão, disponibilidade pessoal ou já fechado"),
    SEMANTIC_EXCLUSION("Exclusão Semântica", "Caso clínico, uso figurado de 'reforço', promoção, curso ou link"),
    CATEGORY_EXCLUDED("Categoria Excluída", "Tipo de plantão desabilitado nas configurações"),
    KEYWORD_BLACKLISTED("Blacklist de Termos", "Contém palavra-chave ou local excluído"),
    NO_SHIFT_MATCH("Sem Oferta/Turno", "Conversa comum ou sem contexto real de oferta de plantão"),
    AI_REJECTED("IA: Falso Positivo", "Classificador IA determinou que não é oferta disponível"),
    AI_TIMEOUT_DISCARDED("Falha/Erro IA (Fallback)", "Descartado silenciosamente por timeout, erro HTTP, JSON inválido ou modelo indisponível")
}

@Serializable
data class ShiftAlertPayload(
    val alertId: Long,
    val notificationKey: String,
    val packageName: String,
    val appName: String,
    val groupTitle: String,
    val senderName: String,
    val originalMessage: String,
    val detectedShift: String,
    val detectedCategory: String,
    val approvalMethod: ApprovalMethod,
    val aiModelUsed: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val isTest: Boolean = false,
    val isSoffiaOrigin: Boolean = false,
    val soffiaModality: String = ""
)

data class ExtractedNotificationMessage(
    val notificationKey: String,
    val packageName: String,
    val appName: String,
    val groupTitle: String,
    val senderName: String,
    val messageText: String,
    val messageTimestamp: Long
)

enum class PauseDurationOption(val label: String, val durationMillis: Long?) {
    ONE_HOUR("1 hora", 60L * 60L * 1000L),
    THREE_HOURS("3 horas", 3L * 60L * 60L * 1000L),
    SIX_HOURS("6 horas", 6L * 60L * 60L * 1000L),
    TWELVE_HOURS("12 horas", 12L * 60L * 60L * 1000L),
    REST_OF_TODAY("Resto de hoje", null)
}
