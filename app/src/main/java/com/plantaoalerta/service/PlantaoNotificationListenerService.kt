package com.plantaoalerta.service

import android.app.Notification
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.domain.filter.HybridFilterEngine
import com.plantaoalerta.domain.filter.TextNormalizer
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.DiscardReason
import com.plantaoalerta.domain.model.ExtractedNotificationMessage
import com.plantaoalerta.domain.model.FilterDecision
import com.plantaoalerta.domain.model.SourceFilterMode
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Collections
import javax.inject.Inject

@AndroidEntryPoint
class PlantaoNotificationListenerService : NotificationListenerService() {

    @Inject
    lateinit var repository: PlantaoRepository

    @Inject
    lateinit var filterEngine: HybridFilterEngine

    @Inject
    lateinit var pendingIntentRegistry: PendingIntentRegistry

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Mantém assinaturas das mensagens individuais já lidas em notificações agrupadas
     * (MessagingStyle) para evitar reprocessar mensagens anteriores do mesmo bundle.
     */
    private val processedMessagingSignatures = Collections.synchronizedMap(
        object : LinkedHashMap<String, Long>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
                size > 400
        }
    )

    private val statusTextBlacklist = listOf(
        "procurando novas mensagens",
        "checking for new messages",
        "conectando",
        "connecting",
        "fazendo backup",
        "backing up",
        "whatsapp web esta ativo",
        "whatsapp web is currently active",
        "sincronizando",
        "atualizando mensagens",
        "novas mensagens em",
        "chamada em andamento",
        "ongoing voice call"
    )

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        // Nunca monitora o próprio app
        if (sbn.packageName == packageName) return

        val notification = sbn.notification ?: return

        // 1. Filtro imediato de resumo agrupado do sistema (FLAG_GROUP_SUMMARY)
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
            return
        }

        // 2. Filtro imediato de notificações de serviço/progresso/chamada/ongoing
        if (isSystemStatusOrServiceNotification(notification)) {
            return
        }

        val appName = resolveAppLabel(sbn.packageName)
        val extractedMessages = extractIndividualMessages(sbn, appName)
        if (extractedMessages.isEmpty()) return

        // Mantém sempre a PendingIntent mais recente desta conversa atualizada no registro
        val firstGroup = extractedMessages.first().groupTitle
        pendingIntentRegistry.registerLatestForNotification(
            notificationKey = sbn.key,
            packageName = sbn.packageName,
            groupTitle = firstGroup,
            pendingIntent = notification.contentIntent
        )

        serviceScope.launch {
            val settings = repository.getSettings()
            for (msg in extractedMessages) {
                processSingleMessage(sbn, msg, settings)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private suspend fun processSingleMessage(
        sbn: StatusBarNotification,
        msg: ExtractedNotificationMessage,
        settings: AppSettings
    ) {
        // Verifica app monitorado
        if (!settings.monitorAllApps && msg.packageName !in settings.monitoredPackages) {
            return
        }

        // Verifica textos típicos de status do app (ex: "Procurando novas mensagens")
        val normText = TextNormalizer.normalize(msg.messageText)
        if (statusTextBlacklist.any { normText.contains(it) }) {
            repository.logIgnoredMessage(
                packageName = msg.packageName,
                appName = msg.appName,
                groupTitle = msg.groupTitle,
                senderName = msg.senderName,
                messageText = msg.messageText,
                reason = DiscardReason.STATUS_NOTIFICATION,
                detail = "Notificação de status/sincronização ignorada"
            )
            return
        }

        // Verifica se monitoramento global está ativo
        if (!settings.isMonitoringEnabled) {
            repository.logIgnoredMessage(
                packageName = msg.packageName,
                appName = msg.appName,
                groupTitle = msg.groupTitle,
                senderName = msg.senderName,
                messageText = msg.messageText,
                reason = DiscardReason.MONITORING_PAUSED,
                detail = "Monitoramento pausado pelo usuário ou Quick Settings Tile"
            )
            return
        }

        // Verifica Horário de Silêncio
        if (settings.isWithinQuietHours()) {
            repository.logIgnoredMessage(
                packageName = msg.packageName,
                appName = msg.appName,
                groupTitle = msg.groupTitle,
                senderName = msg.senderName,
                messageText = msg.messageText,
                reason = DiscardReason.QUIET_HOURS,
                detail = "Dentro do horário de silêncio configurado"
            )
            return
        }

        // Verifica pausa temporária ("Desativar regra por...")
        val activePause = repository.isGroupOrGlobalRulePaused(msg.groupTitle)
        if (activePause != null) {
            repository.logIgnoredMessage(
                packageName = msg.packageName,
                appName = msg.appName,
                groupTitle = msg.groupTitle,
                senderName = msg.senderName,
                messageText = msg.messageText,
                reason = DiscardReason.RULE_PAUSED,
                detail = "Regra pausada temporariamente (${activePause.scope.name})"
            )
            return
        }

        // Verifica Whitelist / Blacklist de grupos/contatos (ANTES de chamar IA ou dedup)
        val sourceCheckFailure = checkSourceWhitelistOrBlacklist(msg.groupTitle, msg.senderName, settings)
        if (sourceCheckFailure != null) {
            repository.logIgnoredMessage(
                packageName = msg.packageName,
                appName = msg.appName,
                groupTitle = msg.groupTitle,
                senderName = msg.senderName,
                messageText = msg.messageText,
                reason = sourceCheckFailure.first,
                detail = sourceCheckFailure.second
            )
            return
        }

        // Verifica deduplicação (janela configurável, padrão 5 min)
        val isDuplicate = repository.checkAndRecordDuplicate(
            groupTitle = msg.groupTitle,
            messageText = msg.messageText,
            windowMinutes = settings.dedupWindowMinutes
        )
        if (isDuplicate) {
            repository.logIgnoredMessage(
                packageName = msg.packageName,
                appName = msg.appName,
                groupTitle = msg.groupTitle,
                senderName = msg.senderName,
                messageText = msg.messageText,
                reason = DiscardReason.DUPLICATE,
                detail = "Mensagem idêntica recebida nos últimos ${settings.dedupWindowMinutes} min"
            )
            return
        }

        // Executa o Motor de Filtragem e Classificação Inteligente (Local / IA / Híbrido)
        when (val decision = filterEngine.evaluate(msg.groupTitle, msg.messageText, settings)) {
            is FilterDecision.Approved -> {
                val payload = repository.recordApprovedAlert(
                    notificationKey = msg.notificationKey,
                    packageName = msg.packageName,
                    appName = msg.appName,
                    groupTitle = msg.groupTitle,
                    senderName = msg.senderName,
                    originalMessage = msg.messageText,
                    detectedShift = decision.detectedShift,
                    detectedCategory = decision.detectedCategory,
                    approvalMethod = decision.approvalMethod,
                    approvalDetail = decision.detail,
                    isTest = false
                )

                // Registra PendingIntent original associada ao alerta criado
                pendingIntentRegistry.registerForAlert(
                    alertId = payload.alertId,
                    notificationKey = msg.notificationKey,
                    packageName = msg.packageName,
                    groupTitle = msg.groupTitle,
                    pendingIntent = sbn.notification.contentIntent
                )

                // Dispara alarme persistente em tela cheia (enfileirando FIFO se já houver outro ativo)
                AlarmForegroundService.enqueueAlert(applicationContext, payload)
            }

            is FilterDecision.Discarded -> {
                repository.logIgnoredMessage(
                    packageName = msg.packageName,
                    appName = msg.appName,
                    groupTitle = msg.groupTitle,
                    senderName = msg.senderName,
                    messageText = msg.messageText,
                    reason = decision.reason,
                    detail = decision.detail
                )
            }
        }
    }

    /**
     * Extrai cada mensagem individualmente de notificações agrupadas usando
     * NotificationCompat.MessagingStyle e o extra `android.messages`, evitando concatenação
     * ou perda de texto em grupos movimentados.
     */
    private fun extractIndividualMessages(
        sbn: StatusBarNotification,
        appName: String
    ): List<ExtractedNotificationMessage> {
        val notification = sbn.notification
        val extras = notification.extras ?: Bundle.EMPTY
        val fallbackTitle = extras.getCharSequence(NotificationCompat.EXTRA_CONVERSATION_TITLE)?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: appName

        val results = mutableListOf<ExtractedNotificationMessage>()

        // 1. Tenta extrair via NotificationCompat.MessagingStyle (lê android.messages estruturado)
        val messagingStyle = runCatching {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        }.getOrNull()

        if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
            val groupTitle = messagingStyle.conversationTitle?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: fallbackTitle

            for (m in messagingStyle.messages) {
                val text = m.text?.toString()?.trim().orEmpty()
                if (text.isBlank()) continue
                val sender = m.person?.name?.toString()?.takeIf { it.isNotBlank() } ?: groupTitle
                val msgTime = if (m.timestamp > 0L) m.timestamp else sbn.postTime
                val sig = "${sbn.key}|$msgTime|${TextNormalizer.normalize(sender)}|${TextNormalizer.normalize(text)}"

                if (processedMessagingSignatures.putIfAbsent(sig, msgTime) == null) {
                    results.add(
                        ExtractedNotificationMessage(
                            notificationKey = sbn.key,
                            packageName = sbn.packageName,
                            appName = appName,
                            groupTitle = cleanGroupTitle(groupTitle),
                            senderName = sender,
                            messageText = text,
                            messageTimestamp = msgTime
                        )
                    )
                }
            }
            return results
        }

        // 2. Fallback direto para o extra raw `android.messages` (Parcelable[] de Bundles)
        val rawMessages = getRawMessagesBundles(extras)
        if (!rawMessages.isNullOrEmpty()) {
            for (bundle in rawMessages) {
                val text = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
                if (text.isBlank()) continue
                val sender = extractSenderFromBundle(bundle) ?: fallbackTitle
                val msgTime = bundle.getLong("time", sbn.postTime)
                val sig = "${sbn.key}|$msgTime|${TextNormalizer.normalize(sender)}|${TextNormalizer.normalize(text)}"

                if (processedMessagingSignatures.putIfAbsent(sig, msgTime) == null) {
                    results.add(
                        ExtractedNotificationMessage(
                            notificationKey = sbn.key,
                            packageName = sbn.packageName,
                            appName = appName,
                            groupTitle = cleanGroupTitle(fallbackTitle),
                            senderName = sender,
                            messageText = text,
                            messageTimestamp = msgTime
                        )
                    )
                }
            }
            return results
        }

        // 3. Fallback padrão (EXTRA_BIG_TEXT / EXTRA_TEXT / EXTRA_TEXT_LINES)
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!textLines.isNullOrEmpty()) {
            for (line in textLines) {
                val rawLine = line?.toString()?.trim().orEmpty()
                if (rawLine.isBlank()) continue
                val (sender, body) = splitSenderAndBody(rawLine, fallbackTitle)
                val sig = "${sbn.key}|${sbn.postTime}|${TextNormalizer.normalize(body)}"
                if (processedMessagingSignatures.putIfAbsent(sig, sbn.postTime) == null) {
                    results.add(
                        ExtractedNotificationMessage(
                            notificationKey = sbn.key,
                            packageName = sbn.packageName,
                            appName = appName,
                            groupTitle = cleanGroupTitle(fallbackTitle),
                            senderName = sender,
                            messageText = body,
                            messageTimestamp = sbn.postTime
                        )
                    )
                }
            }
            return results
        }

        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val regularText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
        val chosenText = bigText?.takeIf { it.isNotBlank() } ?: regularText.orEmpty()
        if (chosenText.isNotBlank()) {
            // Se título tiver formato "GRUPO: Remetente", separa grupo e remetente
            val (groupName, senderName) = splitGroupAndSenderFromTitle(fallbackTitle)
            results.add(
                ExtractedNotificationMessage(
                    notificationKey = sbn.key,
                    packageName = sbn.packageName,
                    appName = appName,
                    groupTitle = cleanGroupTitle(groupName),
                    senderName = senderName,
                    messageText = chosenText,
                    messageTimestamp = sbn.postTime
                )
            )
        }
        return results
    }

    @Suppress("DEPRECATION")
    private fun getRawMessagesBundles(extras: Bundle): List<Bundle>? {
        val parcelables = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java)
        } else {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        } ?: return null
        return parcelables.mapNotNull { it as? Bundle }
    }

    @Suppress("DEPRECATION")
    private fun extractSenderFromBundle(bundle: Bundle): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val person = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                bundle.getParcelable("sender_person", android.app.Person::class.java)
            } else {
                bundle.getParcelable("sender_person")
            }
            person?.name?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return bundle.getCharSequence("sender")?.toString()?.takeIf { it.isNotBlank() }
    }

    private fun checkSourceWhitelistOrBlacklist(
        groupTitle: String,
        senderName: String,
        settings: AppSettings
    ): Pair<DiscardReason, String>? {
        val normGroup = TextNormalizer.normalize(groupTitle)
        val normSender = TextNormalizer.normalize(senderName)

        return when (settings.sourceFilterMode) {
            SourceFilterMode.WHITELIST -> {
                if (settings.whitelistedGroups.isEmpty()) {
                    return DiscardReason.OUTSIDE_WHITELIST to
                        "Whitelist vazia — adicione seus grupos de plantão nas configurações"
                }
                val matched = settings.whitelistedGroups.any { entry ->
                    val normEntry = TextNormalizer.normalize(entry)
                    normEntry.isNotBlank() &&
                        (normGroup.contains(normEntry) || normSender.contains(normEntry))
                }
                if (!matched) {
                    DiscardReason.OUTSIDE_WHITELIST to "Origem \"$groupTitle\" fora da whitelist"
                } else {
                    null
                }
            }

            SourceFilterMode.BLACKLIST -> {
                val blocked = settings.blacklistedGroups.firstOrNull { entry ->
                    val normEntry = TextNormalizer.normalize(entry)
                    normEntry.isNotBlank() &&
                        (normGroup.contains(normEntry) || normSender.contains(normEntry))
                }
                if (blocked != null) {
                    DiscardReason.GROUP_BLACKLISTED to "Origem bloqueada pela blacklist: \"$blocked\""
                } else {
                    null
                }
            }
        }
    }

    private fun isSystemStatusOrServiceNotification(notification: Notification): Boolean {
        val flags = notification.flags
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return true
        if ((flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) return true

        val category = notification.category
        if (category in setOf(
                Notification.CATEGORY_SERVICE,
                Notification.CATEGORY_PROGRESS,
                Notification.CATEGORY_CALL,
                Notification.CATEGORY_TRANSPORT,
                Notification.CATEGORY_SYSTEM
            )
        ) {
            return true
        }
        return false
    }

    private fun cleanGroupTitle(rawTitle: String): String {
        // Remove contadores automáticos do WhatsApp como "UPA HORIZONTE (3 mensagens)"
        return rawTitle
            .replace(Regex("\\s*\\(\\d+\\s+mensage(m|ns)\\)\\s*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\(\\d+\\s+messages?\\)\\s*$", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun splitGroupAndSenderFromTitle(title: String): Pair<String, String> {
        val idx = title.indexOf(':')
        return if (idx in 1 until title.length - 1) {
            title.substring(0, idx).trim() to title.substring(idx + 1).trim()
        } else {
            title.trim() to title.trim()
        }
    }

    private fun splitSenderAndBody(line: String, fallbackSender: String): Pair<String, String> {
        val idx = line.indexOf(':')
        return if (idx in 1..40 && idx < line.length - 1) {
            line.substring(0, idx).trim() to line.substring(idx + 1).trim()
        } else {
            fallbackSender to line
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        return when (pkg) {
            "com.whatsapp" -> "WhatsApp"
            "com.whatsapp.w4b" -> "WhatsApp Business"
            "org.telegram.messenger", "org.telegram.messenger.web" -> "Telegram"
            else -> runCatching {
                val info = packageManager.getApplicationInfo(pkg, PackageManager.GET_META_DATA)
                packageManager.getApplicationLabel(info).toString()
            }.getOrDefault(pkg)
        }
    }
}
