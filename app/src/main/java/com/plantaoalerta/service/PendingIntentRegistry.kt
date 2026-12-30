package com.plantaoalerta.service

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.plantaoalerta.domain.filter.TextNormalizer
import com.plantaoalerta.domain.model.ShiftAlertPayload
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Mantém referências atualizadas de PendingIntents de notificações por alertId, sbn.key e grupo.
 * Resolve automaticamente casos de CanceledException quando o WhatsApp atualiza a notificação
 * da mesma conversa antes do usuário tocar em "Abrir notificação".
 */
@Singleton
class PendingIntentRegistry @Inject constructor() {

    private val byAlertId = ConcurrentHashMap<Long, PendingIntent>()
    private val latestByNotificationKey = ConcurrentHashMap<String, PendingIntent>()
    private val latestByGroupKey = ConcurrentHashMap<String, PendingIntent>()

    fun registerLatestForNotification(
        notificationKey: String,
        packageName: String,
        groupTitle: String,
        pendingIntent: PendingIntent?
    ) {
        if (pendingIntent == null) return
        if (notificationKey.isNotBlank()) {
            latestByNotificationKey[notificationKey] = pendingIntent
        }
        val groupKey = buildGroupKey(packageName, groupTitle)
        latestByGroupKey[groupKey] = pendingIntent
    }

    fun registerForAlert(
        alertId: Long,
        notificationKey: String,
        packageName: String,
        groupTitle: String,
        pendingIntent: PendingIntent?
    ) {
        if (pendingIntent == null) return
        byAlertId[alertId] = pendingIntent
        registerLatestForNotification(notificationKey, packageName, groupTitle, pendingIntent)
    }

    fun clearAlert(alertId: Long) {
        byAlertId.remove(alertId)
    }

    /**
     * Tenta abrir o chat exato usando a PendingIntent da notificação original.
     * Caso tenha expirado (CanceledException), tenta a referência mais recente da mesma conversa
     * (sbn.key ou grupo) e, como último fallback, abre o app de mensagens diretamente.
     */
    fun launchChatWithFallback(context: Context, payload: ShiftAlertPayload): Boolean {
        val candidates = linkedSetOf<PendingIntent>()
        // Prioriza a PendingIntent mais recente da chave de conversa para evitar CanceledException
        latestByNotificationKey[payload.notificationKey]?.let { candidates.add(it) }
        byAlertId[payload.alertId]?.let { candidates.add(it) }
        latestByGroupKey[buildGroupKey(payload.packageName, payload.groupTitle)]?.let { candidates.add(it) }

        for (pi in candidates) {
            if (trySendPendingIntent(pi)) {
                clearAlert(payload.alertId)
                return true
            }
        }

        // Fallback: abrir o aplicativo de mensagens diretamente
        clearAlert(payload.alertId)
        val launchIntent = context.packageManager.getLaunchIntentForPackage(payload.packageName)
            ?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        if (launchIntent != null) {
            return runCatching {
                context.startActivity(launchIntent)
                true
            }.getOrDefault(false)
        }
        return false
    }

    private fun trySendPendingIntent(pendingIntent: PendingIntent): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                pendingIntent.send(options.toBundle())
            } else {
                pendingIntent.send()
            }
            true
        } catch (_: PendingIntent.CanceledException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun buildGroupKey(packageName: String, groupTitle: String): String =
        "$packageName::${TextNormalizer.normalize(groupTitle)}"
}
