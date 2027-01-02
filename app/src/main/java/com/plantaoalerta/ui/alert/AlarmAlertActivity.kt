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
import com.plantaoalerta.shizuku.ShizukuManager
import com.plantaoalerta.soffia.SoffiaAppLauncher
import com.plantaoalerta.ui.theme.PlantaoAlertaTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Activity de alerta em tela cheia exibida sobre a tela bloqueada (setShowWhenLocked + setTurnScreenOn).
 * Coordena o fluxo de abertura de notificação com suporte opcional ao Modo Turbo (Shizuku) e
 * fallback automático e silencioso para o modo padrão:
 * 1) Encerra alarme, vibração e restaura volume/roteamento de áudio imediatamente.
 * 2) Copia mensagem padrão para o Clipboard (Plano B garantido + base para KEYCODE_PASTE).
 * 3) Se bloqueado + Auto-PIN opt-in: tenta Shizuku (`input keyevent/swipe/text`) com fallback para
 *    KeyguardManager + AccessibilityService / desbloqueio manual.
 * 4) Dispara a PendingIntent do chat exato (com auxiliar BAL via Shizuku se necessário) e injeta
 *    o texto predefinido (Acessibilidade ou Shizuku ASCII/KEYCODE_PASTE) SEM enviar automaticamente.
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

    @Inject
    lateinit var shizukuManager: ShizukuManager

    @Inject
    lateinit var soffiaAppLauncher: SoffiaAppLauncher

    private val isUnlockingToOpen = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureLockScreenWindow()

        setContent {
            PlantaoAlertaTheme {
                val queueState by queueManager.state.collectAsState()
                val settings by repository.settingsFlow.collectAsState(initial = AppSettings())
                val unlocking by isUnlockingToOpen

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

        // 1. Encerra alarme, vibração e restaura volume/alto-falante imediatamente
        AlarmForegroundService.sendAction(this, AlarmForegroundService.ACTION_OPEN_ALERT)

        // 2. Plano B (Clipboard): apenas para apps de chat — NUNCA injeta nem copia "Eu" para alertas da Soffia
        val replyMessage = if (alert.isSoffiaOrigin) "" else settings.resolveReplyMessageForGroup(alert.groupTitle)
        if (!alert.isSoffiaOrigin && replyMessage.isNotBlank()) {
            copyToClipboard(replyMessage)
        }

        // 3. Desbloqueio da tela (Shizuku Turbo prioritário se opt-in PIN + Shizuku ativo; fallback automático)
        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val isLocked = keyguardManager?.isKeyguardLocked == true

        if (isLocked && keyguardManager != null) {
            val canTryShizukuPin = settings.autoPinUnlockEnabled &&
                settings.shizukuTurboEnabled &&
                securePrefs.hasUnlockPin() &&
                shizukuManager.isReady()

            if (canTryShizukuPin) {
                lifecycleScope.launch {
                    val attempted = shizukuManager.unlockScreenWithPin(securePrefs.getUnlockPin())
                    if (attempted) {
                        delay(520L)
                    }
                    if (!keyguardManager.isKeyguardLocked) {
                        // Desbloqueado com sucesso pelo Shizuku Turbo!
                        openTargetChatAndArmPrefill(alert, replyMessage, settings)
                    } else {
                        // Fallback silencioso para KeyguardManager + AccessibilityService / desbloqueio manual
                        requestStandardKeyguardUnlock(keyguardManager, alert, replyMessage, settings)
                    }
                }
            } else {
                requestStandardKeyguardUnlock(keyguardManager, alert, replyMessage, settings)
            }
        } else {
            openTargetChatAndArmPrefill(alert, replyMessage, settings)
        }
    }

    private fun requestStandardKeyguardUnlock(
        keyguardManager: KeyguardManager,
        alert: ShiftAlertPayload,
        replyMessage: String,
        settings: AppSettings
    ) {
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
    }

    private fun openTargetChatAndArmPrefill(
        alert: ShiftAlertPayload,
        replyMessage: String,
        settings: AppSettings
    ) {
        lifecycleScope.launch {
            try {
                // Alertas vindos da Soffia Web: abre diretamente o app nativo da Soffia (ou fallback WebView),
                // com injeção automática de texto ("Eu") explicitamente desativada.
                if (alert.isSoffiaOrigin) {
                    accessibilityBridge.clearPrefill()
                    val opened = soffiaAppLauncher.openSoffia(this@AlarmAlertActivity, settings)
                    if (!opened && settings.shizukuTurboEnabled && shizukuManager.isReady()) {
                        val nativePkg = soffiaAppLauncher.resolveNativeSoffiaApp(settings)?.packageName
                        if (!nativePkg.isNullOrBlank()) {
                            shizukuManager.launchPackageAux(nativePkg)
                        }
                    }
                    return@launch
                }

                val accessibilityRunning = accessibilityBridge.isAccessibilityRunning.value
                if (settings.autoPrefillEnabled && accessibilityRunning) {
                    accessibilityBridge.armPrefill(
                        targetPackage = alert.packageName,
                        messageText = replyMessage,
                        groupTitle = alert.groupTitle
                    )
                }

                var launched = pendingIntentRegistry.launchChatWithFallback(this@AlarmAlertActivity, alert)

                // Auxiliar BAL (Android 14+): se PendingIntent/launch padrão falhou, tenta abrir via Shizuku
                if (!launched && settings.shizukuTurboEnabled && shizukuManager.isReady()) {
                    launched = shizukuManager.launchPackageAux(alert.packageName)
                }

                // Injeção rápida via Shizuku (ASCII ou KEYCODE_PASTE para acentos/emojis) caso Acessibilidade
                // esteja desativada ou não conclua a tempo — executada em escopo independente da Activity
                if (launched && settings.autoPrefillEnabled && settings.shizukuTurboEnabled && shizukuManager.isReady()) {
                    val waitBeforeShizukuPasteMs = if (accessibilityRunning) 950L else 650L
                    CoroutineScope(Dispatchers.IO).launch {
                        delay(waitBeforeShizukuPasteMs)
                        val stillPendingOrNoAcc = !accessibilityRunning || accessibilityBridge.peekValidPrefill() != null
                        if (stillPendingOrNoAcc) {
                            accessibilityBridge.clearPrefill()
                            shizukuManager.injectReplyText(replyMessage)
                        }
                    }
                }

                if (alert.isTest) {
                    val msg = if (launched) {
                        "Teste concluído! Mensagem \"$replyMessage\" copiada e pré-preenchimento acionado."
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
