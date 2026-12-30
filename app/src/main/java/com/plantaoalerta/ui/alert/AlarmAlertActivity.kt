package com.plantaoalerta.ui.alert

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.plantaoalerta.data.local.prefs.SecurePreferencesManager
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.ShiftAlertPayload
import com.plantaoalerta.service.AccessibilityBridge
import com.plantaoalerta.service.AlarmForegroundService
import com.plantaoalerta.service.AlarmQueueManager
import com.plantaoalerta.service.PendingIntentRegistry
import com.plantaoalerta.ui.theme.PlantaoAlertaTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Activity de alerta em tela cheia exibida sobre a tela bloqueada (setShowWhenLocked + setTurnScreenOn).
 * Coordena o fluxo de abertura de notificação:
 * 1) Encerra alarme imediatamente e restaura volume.
 * 2) Copia mensagem padrão para o Clipboard (Plano B garantido).
 * 3) Solicita desbloqueio via KeyguardManager (+ PIN opt-in via AccessibilityService quando ativado).
 * 4) Dispara a PendingIntent do chat exato (com fallback para PendingIntent mais recente / app)
 *    e arma o pré-preenchimento sincronizado sem envio automático.
 */
@AndroidEntryPoint
class AlarmAlertActivity : ComponentActivity() {

    @Inject
    lateinit var queueManager: AlarmQueueManager

    @Inject
    lateinit var repository: PlantaoRepository

    @Inject
    lateinit var pendingIntentRegistry: PendingIntentRegistry

    @Inject
    lateinit var accessibilityBridge: AccessibilityBridge

    @Inject
    lateinit var securePrefs: SecurePreferencesManager

    // Impede que a Activity feche antes de concluir requestDismissKeyguard() + PendingIntent
    private val isUnlockingToOpen = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureLockScreenWindow()

        setContent {
            PlantaoAlertaTheme {
                val queueState by queueManager.state.collectAsState()
                val settings by repository.settingsFlow.collectAsState(initial = AppSettings())
                val unlocking by isUnlockingToOpen

                // Fecha a Activity automaticamente assim que a fila esvaziar (e não houver unlock em andamento)
                LaunchedEffect(queueState.currentAlert, unlocking) {
                    if (queueState.currentAlert == null && !unlocking) {
                        finish()
                    }
                }

                AlarmAlertScreen(
                    queueState = queueState,
                    snoozeMinutes = settings.snoozeMinutes,
                    shakeEnabled = settings.shakeToCancelEnabled,
                    onSnooze = {
                        AlarmForegroundService.sendAction(this, AlarmForegroundService.ACTION_SNOOZE_ALERT)
                    },
                    onOpenNotification = {
                        val current = queueState.currentAlert
                        if (current != null) {
                            handleOpenNotificationFlow(current, settings)
                        }
                    },
                    onDismissNotification = {
                        AlarmForegroundService.sendAction(this, AlarmForegroundService.ACTION_DISMISS_ALERT)
                    },
                    onCancelAlarm = {
                        AlarmForegroundService.sendAction(this, AlarmForegroundService.ACTION_CANCEL_ALARM)
                    },
                    onPauseRule = { durationOption, scope ->
                        AlarmForegroundService.pauseRuleAndAdvance(this, durationOption, scope)
                    }
                )
            }
        }
    }

    private fun configureLockScreenWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun handleOpenNotificationFlow(alert: ShiftAlertPayload, settings: AppSettings) {
        isUnlockingToOpen.value = true

        // 1. Encerra alarme, vibração e restaura volume imediatamente
        AlarmForegroundService.sendAction(this, AlarmForegroundService.ACTION_OPEN_ALERT)

        // 2. Plano B (Fallback de Clipboard): sempre copia a mensagem predefinida antes de sair
        val replyMessage = settings.resolveReplyMessageForGroup(alert.groupTitle)
        copyToClipboard(replyMessage)

        // 3. Desbloqueio da tela (KeyguardManager + PIN automático opt-in)
        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isLocked = keyguardManager?.isKeyguardLocked == true

        if (isLocked && keyguardManager != null) {
            // Se o usuário habilitou explicitamente o desbloqueio por PIN e o serviço de acessibilidade está ativo
            if (settings.autoPinUnlockEnabled &&
                accessibilityBridge.isAccessibilityRunning.value &&
                securePrefs.hasUnlockPin()
            ) {
                accessibilityBridge.armPinUnlock(securePrefs.getUnlockPin())
            }

            keyguardManager.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        accessibilityBridge.clearPinUnlock()
                        openTargetChatAndArmPrefill(alert, replyMessage, settings)
                    }

                    override fun onDismissCancelled() {
                        accessibilityBridge.clearPinUnlock()
                        isUnlockingToOpen.value = false
                    }

                    override fun onDismissError() {
                        accessibilityBridge.clearPinUnlock()
                        openTargetChatAndArmPrefill(alert, replyMessage, settings)
                    }
                }
            )
        } else {
            openTargetChatAndArmPrefill(alert, replyMessage, settings)
        }
    }

    private fun openTargetChatAndArmPrefill(
        alert: ShiftAlertPayload,
        replyMessage: String,
        settings: AppSettings
    ) {
        lifecycleScope.launch {
            try {
                if (settings.autoPrefillEnabled && accessibilityBridge.isAccessibilityRunning.value) {
                    accessibilityBridge.armPrefill(
                        targetPackage = alert.packageName,
                        messageText = replyMessage,
                        groupTitle = alert.groupTitle
                    )
                }

                val launched = pendingIntentRegistry.launchChatWithFallback(this@AlarmAlertActivity, alert)
                if (alert.isTest) {
                    val msg = if (launched) {
                        "Teste concluído! Mensagem \"$replyMessage\" copiada e pré-preenchimento armado."
                    } else {
                        "Teste concluído! Mensagem \"$replyMessage\" copiada para a área de transferência."
                    }
                    Toast.makeText(this@AlarmAlertActivity, msg, Toast.LENGTH_LONG).show()
                } else if (!launched) {
                    Toast.makeText(
                        this@AlarmAlertActivity,
                        "Não foi possível abrir o app. \"$replyMessage\" já está copiado.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } finally {
                isUnlockingToOpen.value = false
                // Fecha a tela de alerta apenas se não houver próximo item já aguardando na fila FIFO
                if (queueManager.getCurrentAlert() == null) {
                    finish()
                }
            }
        }
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Resposta PlantãoAlerta", text))
    }

    companion object {
        const val EXTRA_ALERT_ID = "extra_alert_id"
    }
}
