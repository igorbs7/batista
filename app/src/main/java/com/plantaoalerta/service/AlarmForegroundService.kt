package com.plantaoalerta.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.plantaoalerta.PlantaoAlertaApp
import com.plantaoalerta.R
import com.plantaoalerta.data.local.db.PauseScope
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.domain.model.AlertActionTaken
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.ApprovalMethod
import com.plantaoalerta.domain.model.PauseDurationOption
import com.plantaoalerta.domain.model.ShiftAlertPayload
import com.plantaoalerta.shizuku.ShizukuManager
import com.plantaoalerta.ui.alert.AlarmAlertActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Calendar
import javax.inject.Inject

/**
 * ForegroundService de Alarme Persistente (foregroundServiceType="mediaPlayback"):
 * - Reproduz toque usando AudioAttributes.USAGE_ALARM (toca mesmo no silencioso/vibratório).
 * - Salva e restaura o volume original do STREAM_ALARM quando o volume mínimo forçado está ativo.
 * - Gerencia vibração customizada, timeout de auto-silenciamento, sacudida para cancelar e fila FIFO.
 */
@AndroidEntryPoint
class AlarmForegroundService : Service() {

    @Inject
    lateinit var repository: PlantaoRepository

    @Inject
    lateinit var queueManager: AlarmQueueManager

    @Inject
    lateinit var exactAlarmScheduler: ExactAlarmScheduler

    @Inject
    lateinit var pendingIntentRegistry: PendingIntentRegistry

    @Inject
    lateinit var shizukuManager: ShizukuManager

    @Inject
    lateinit var json: Json

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaPlayer: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var shakeDetector: ShakeDetector? = null
    private var autoSilenceJob: Job? = null

    private var savedOriginalAlarmVolume: Int? = null
    private var savedSpeakerphoneOn: Boolean? = null
    private var savedAudioMode: Int? = null
    private var appliedCommunicationSpeaker: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ENQUEUE_ALERT -> {
                val payloadJson = intent.getStringExtra(EXTRA_ALERT_PAYLOAD_JSON)
                val payload = payloadJson?.let {
                    runCatching { json.decodeFromString<ShiftAlertPayload>(it) }.getOrNull()
                }
                if (payload != null) {
                    handleEnqueueAlert(payload)
                }
            }

            ACTION_TRIGGER_TEST_ALARM -> {
                serviceScope.launch {
                    val payload = repository.recordApprovedAlert(
                        notificationKey = "test_alert_${System.currentTimeMillis()}",
                        packageName = "com.whatsapp",
                        appName = "WhatsApp",
                        groupTitle = "UPA HORIZONTE - FIXOS",
                        senderName = "Teste PlantãoAlerta",
                        originalMessage = "Passo SN hoje na UPA Horizonte - Clínico (Teste)",
                        detectedShift = "SN",
                        detectedCategory = "Clínico",
                        approvalMethod = ApprovalMethod.TEST,
                        approvalDetail = "Disparo simulado via Configurações",
                        isTest = true
                    )
                    handleEnqueueAlert(payload)
                }
            }

            ACTION_OPEN_ALERT -> {
                // Encerra áudio, vibração e restaura volume imediatamente; mantém ou avança fila
                handleUserActionAndAdvance(AlertActionTaken.OPENED)
            }

            ACTION_DISMISS_ALERT -> {
                handleUserActionAndAdvance(AlertActionTaken.DISMISSED)
            }

            ACTION_CANCEL_ALARM -> {
                handleUserActionAndAdvance(AlertActionTaken.CANCELLED)
            }

            ACTION_SNOOZE_ALERT -> {
                handleSnoozeCurrentAlert()
            }

            ACTION_PAUSE_RULE -> {
                val optionName = intent.getStringExtra(EXTRA_PAUSE_OPTION)
                val scopeName = intent.getStringExtra(EXTRA_PAUSE_SCOPE)
                val option = runCatching {
                    PauseDurationOption.valueOf(optionName ?: "")
                }.getOrDefault(PauseDurationOption.ONE_HOUR)
                val scope = runCatching {
                    PauseScope.valueOf(scopeName ?: "")
                }.getOrDefault(PauseScope.GROUP)
                handlePauseRuleAndAdvance(option, scope)
            }
        }
        return START_NOT_STICKY
    }

    private fun handleEnqueueAlert(payload: ShiftAlertPayload) {
        val becameCurrent = queueManager.enqueue(payload)
        serviceScope.launch {
            val settings = repository.getSettings()
            val activeAlert = queueManager.getCurrentAlert() ?: payload
            promoteToForeground(activeAlert, settings)

            if (becameCurrent) {
                startAlarmEffects(settings)
                launchFullScreenAlertActivity(activeAlert, settings)
            }
        }
    }

    private fun handleUserActionAndAdvance(actionTaken: AlertActionTaken) {
        val finishedAlert = queueManager.getCurrentAlert()
        stopAudioAndVibrationImmediately()

        serviceScope.launch {
            if (finishedAlert != null) {
                repository.updateAlertAction(finishedAlert.alertId, actionTaken)
                if (actionTaken != AlertActionTaken.OPENED) {
                    pendingIntentRegistry.clearAlert(finishedAlert.alertId)
                }
            }

            val nextAlert = queueManager.advanceToNext()
            if (nextAlert != null) {
                val settings = repository.getSettings()
                promoteToForeground(nextAlert, settings)
                startAlarmEffects(settings)
                launchFullScreenAlertActivity(nextAlert, settings)
            } else {
                restoreOriginalAlarmVolume()
                stopSelfCleanly()
            }
        }
    }

    private fun handleSnoozeCurrentAlert() {
        val currentAlert = queueManager.getCurrentAlert()
        stopAudioAndVibrationImmediately()

        serviceScope.launch {
            val settings = repository.getSettings()
            if (currentAlert != null) {
                repository.updateAlertAction(currentAlert.alertId, AlertActionTaken.SNOOZED)
                val triggerAt = System.currentTimeMillis() + settings.snoozeMinutes.coerceAtLeast(1) * 60_000L
                val saved = repository.saveScheduledSnooze(currentAlert, triggerAt)
                exactAlarmScheduler.scheduleSnooze(saved)
            }

            val nextAlert = queueManager.advanceToNext()
            if (nextAlert != null) {
                promoteToForeground(nextAlert, settings)
                startAlarmEffects(settings)
                launchFullScreenAlertActivity(nextAlert, settings)
            } else {
                restoreOriginalAlarmVolume()
                stopSelfCleanly()
            }
        }
    }

    private fun handlePauseRuleAndAdvance(option: PauseDurationOption, scope: PauseScope) {
        val currentAlert = queueManager.getCurrentAlert()
        stopAudioAndVibrationImmediately()

        serviceScope.launch {
            if (currentAlert != null) {
                repository.updateAlertAction(currentAlert.alertId, AlertActionTaken.RULE_PAUSED)
                val resumeAtMillis = computeResumeTimestamp(option)
                val rule = repository.addPausedRule(
                    scope = scope,
                    groupPattern = if (scope == PauseScope.GROUP) currentAlert.groupTitle else "",
                    resumeAtMillis = resumeAtMillis
                )
                exactAlarmScheduler.scheduleRuleResume(rule)
            }

            val nextAlert = queueManager.advanceToNext()
            if (nextAlert != null) {
                val settings = repository.getSettings()
                promoteToForeground(nextAlert, settings)
                startAlarmEffects(settings)
                launchFullScreenAlertActivity(nextAlert, settings)
            } else {
                restoreOriginalAlarmVolume()
                stopSelfCleanly()
            }
        }
    }

    private fun promoteToForeground(alert: ShiftAlertPayload, settings: AppSettings) {
        val notification = buildFullScreenAlarmNotification(alert, settings)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildFullScreenAlarmNotification(
        alert: ShiftAlertPayload,
        settings: AppSettings
    ): Notification {
        val fullScreenIntent = Intent(this, AlarmAlertActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_USER_ACTION
            )
        }

        val fullScreenPi = PendingIntent.getActivity(
            this,
            1001,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = Intent(this, AlarmForegroundService::class.java).apply {
            action = ACTION_CANCEL_ALARM
        }
        val cancelPi = PendingIntent.getService(
            this,
            1002,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val queueState = queueManager.state.value
        val badgeSuffix = if (queueState.hasQueueBadge) " (${queueState.queueBadgeText})" else ""

        return NotificationCompat.Builder(this, PlantaoAlertaApp.CHANNEL_SHIFT_ALARM)
            .setSmallIcon(R.drawable.ic_notification_bell)
            .setContentTitle("${settings.appDisplayName} - ${alert.groupTitle}$badgeSuffix")
            .setContentText("${alert.detectedShift} • ${alert.originalMessage}")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(fullScreenPi, true)
            .setContentIntent(fullScreenPi)
            .addAction(0, "Cancelar alarme", cancelPi)
            .build()
    }

    private fun launchFullScreenAlertActivity(alert: ShiftAlertPayload, settings: AppSettings) {
        val intent = Intent(this, AlarmAlertActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra(AlarmAlertActivity.EXTRA_ALERT_ID, alert.alertId)
        }
        runCatching { startActivity(intent) }

        // Auxiliar BAL (Android 14+): se o Shizuku estiver ativo, garante abertura imediata da tela de alerta
        if (settings.shizukuTurboEnabled && shizukuManager.isReady()) {
            serviceScope.launch {
                shizukuManager.launchAlertActivityAux()
            }
        }
    }

    private fun startAlarmEffects(settings: AppSettings) {
        stopAudioAndVibrationImmediately()
        acquireWakeLock(settings.autoSilenceSeconds)

        // Volume mínimo forçado no canal STREAM_ALARM (salva original apenas 1 vez por sessão de alarme)
        applyForcedMinimumVolumeIfEnabled(settings)

        // Áudio via MediaPlayer com AudioAttributes.USAGE_ALARM
        startAlarmAudio(settings)

        // Vibração configurável
        if (settings.vibrationEnabled) {
            startVibration(settings)
        }

        // Acelerômetro para cancelar alarme ao sacudir
        if (settings.shakeToCancelEnabled) {
            shakeDetector = ShakeDetector(this) {
                handleUserActionAndAdvance(AlertActionTaken.CANCELLED)
            }.also { it.start() }
        }

        queueManager.setRinging(true)

        // Timeout de auto-silenciamento
        val timeoutSec = settings.autoSilenceSeconds.coerceIn(10, 600)
        autoSilenceJob?.cancel()
        autoSilenceJob = serviceScope.launch {
            delay(timeoutSec * 1_000L)
            handleAutoSilenceExpired()
        }
    }

    private fun handleAutoSilenceExpired() {
        val currentAlert = queueManager.getCurrentAlert()
        stopAudioAndVibrationImmediately()

        serviceScope.launch {
            if (currentAlert != null) {
                repository.updateAlertAction(currentAlert.alertId, AlertActionTaken.EXPIRED)
            }
            val nextAlert = queueManager.advanceToNext()
            if (nextAlert != null) {
                val settings = repository.getSettings()
                promoteToForeground(nextAlert, settings)
                startAlarmEffects(settings)
                launchFullScreenAlertActivity(nextAlert, settings)
            } else {
                restoreOriginalAlarmVolume()
                stopSelfCleanly()
            }
        }
    }

    private fun applyForcedMinimumVolumeIfEnabled(settings: AppSettings) {
        if (!settings.forceMinVolumeEnabled) return
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        if (maxVol <= 0) return

        if (savedOriginalAlarmVolume == null) {
            savedOriginalAlarmVolume = currentVol
        }

        val targetMin = ((settings.minVolumePercent.coerceIn(10, 100) / 100f) * maxVol)
            .toInt()
            .coerceIn(1, maxVol)
        if (currentVol < targetMin) {
            runCatching {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, targetMin, 0)
            }
        }
    }

    private fun restoreOriginalAlarmVolume() {
        val original = savedOriginalAlarmVolume ?: return
        savedOriginalAlarmVolume = null
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, original, 0)
        }
    }

    private fun startAlarmAudio(settings: AppSettings) {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (!settings.bypassSilentMode && audioManager != null &&
            audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL
        ) {
            return
        }

        val targetUri: Uri = settings.ringtoneUri
            .takeIf { it.isNotBlank() }
            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(
                if (settings.bypassSilentMode) AudioAttributes.USAGE_ALARM
                else AudioAttributes.USAGE_NOTIFICATION_RINGTONE
            )
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // Roteia explicitamente para o alto-falante interno quando configurado (ignora Bluetooth)
        val builtInSpeaker = if (settings.forceSpeakerOutput) {
            applyForceSpeakerRouting(audioManager)
        } else {
            null
        }

        runCatching {
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(audioAttributes)
                setDataSource(this@AlarmForegroundService, targetUri)
                if (builtInSpeaker != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    setPreferredDevice(builtInSpeaker)
                }
                isLooping = true
                prepare()
                start()
            }
        }.onFailure {
            // Fallback para toque padrão de alarme caso URI personalizada não exista mais
            val fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            runCatching {
                mediaPlayer = MediaPlayer().apply {
                    setAudioAttributes(audioAttributes)
                    setDataSource(this@AlarmForegroundService, fallbackUri)
                    if (builtInSpeaker != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        setPreferredDevice(builtInSpeaker)
                    }
                    isLooping = true
                    prepare()
                    start()
                }
            }
        }
    }

    /**
     * Força a saída de áudio do alarme no alto-falante interno do aparelho mesmo com fones/carro
     * Bluetooth conectados, salvando o roteamento original para restauração imediata ao encerrar.
     */
    @Suppress("DEPRECATION")
    private fun applyForceSpeakerRouting(audioManager: AudioManager?): AudioDeviceInfo? {
        if (audioManager == null) return null

        val outputSpeaker = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val commSpeaker = audioManager.availableCommunicationDevices
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (commSpeaker != null) {
                runCatching {
                    if (audioManager.setCommunicationDevice(commSpeaker)) {
                        appliedCommunicationSpeaker = true
                    }
                }
            }
        } else {
            if (savedSpeakerphoneOn == null) {
                savedSpeakerphoneOn = audioManager.isSpeakerphoneOn
            }
            if (savedAudioMode == null) {
                savedAudioMode = audioManager.mode
            }
            runCatching {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                audioManager.isSpeakerphoneOn = true
            }
        }
        return outputSpeaker
    }

    @Suppress("DEPRECATION")
    private fun restoreOriginalAudioRouting() {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (appliedCommunicationSpeaker) {
                appliedCommunicationSpeaker = false
                runCatching { audioManager.clearCommunicationDevice() }
            }
        } else {
            savedSpeakerphoneOn?.let { orig ->
                savedSpeakerphoneOn = null
                runCatching { audioManager.isSpeakerphoneOn = orig }
            }
            savedAudioMode?.let { origMode ->
                savedAudioMode = null
                runCatching { audioManager.mode = origMode }
            }
        }
    }

    private fun startVibration(settings: AppSettings) {
        val vibrator = getVibratorCompat() ?: return
        if (!vibrator.hasVibrator()) return

        val timings = settings.vibrationPattern.timings
        val amp = settings.vibrationIntensity.coerceIn(1, 255)
        val amplitudes = IntArray(timings.size) { index ->
            if (index % 2 == 0) 0 else amp
        }

        val effect = if (vibrator.hasAmplitudeControl()) {
            VibrationEffect.createWaveform(timings, amplitudes, 0)
        } else {
            VibrationEffect.createWaveform(timings, 0)
        }

        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_ALARM))
        } else {
            vibrator.vibrate(effect, audioAttrs)
        }
    }

    private fun stopAudioAndVibrationImmediately() {
        autoSilenceJob?.cancel()
        autoSilenceJob = null

        shakeDetector?.stop()
        shakeDetector = null

        runCatching {
            mediaPlayer?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        mediaPlayer = null

        runCatching { getVibratorCompat()?.cancel() }
        restoreOriginalAudioRouting()
        queueManager.setRinging(false)
    }

    private fun acquireWakeLock(timeoutSeconds: Int) {
        releaseWakeLock()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "PlantaoAlerta:AlarmWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire((timeoutSeconds.coerceIn(15, 600) + 15) * 1_000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun stopSelfCleanly() {
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun getVibratorCompat(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun computeResumeTimestamp(option: PauseDurationOption): Long {
        val duration = option.durationMillis
        return if (duration != null) {
            System.currentTimeMillis() + duration
        } else {
            // "Resto de hoje": 23:59:59 do dia atual
            Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
    }

    override fun onDestroy() {
        stopAudioAndVibrationImmediately()
        restoreOriginalAlarmVolume()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 9001

        const val ACTION_ENQUEUE_ALERT = "com.plantaoalerta.action.ENQUEUE_ALERT"
        const val ACTION_TRIGGER_TEST_ALARM = "com.plantaoalerta.action.TRIGGER_TEST_ALARM"
        const val ACTION_OPEN_ALERT = "com.plantaoalerta.action.OPEN_ALERT"
        const val ACTION_DISMISS_ALERT = "com.plantaoalerta.action.DISMISS_ALERT"
        const val ACTION_CANCEL_ALARM = "com.plantaoalerta.action.CANCEL_ALARM"
        const val ACTION_SNOOZE_ALERT = "com.plantaoalerta.action.SNOOZE_ALERT"
        const val ACTION_PAUSE_RULE = "com.plantaoalerta.action.PAUSE_RULE"

        const val EXTRA_ALERT_PAYLOAD_JSON = "extra_alert_payload_json"
        const val EXTRA_PAUSE_OPTION = "extra_pause_option"
        const val EXTRA_PAUSE_SCOPE = "extra_pause_scope"

        private val helperJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun enqueueAlert(context: Context, payload: ShiftAlertPayload) {
            val intent = Intent(context, AlarmForegroundService::class.java).apply {
                action = ACTION_ENQUEUE_ALERT
                putExtra(EXTRA_ALERT_PAYLOAD_JSON, helperJson.encodeToString(payload))
            }
            context.startForegroundService(intent)
        }

        fun triggerTestAlarm(context: Context) {
            val intent = Intent(context, AlarmForegroundService::class.java).apply {
                action = ACTION_TRIGGER_TEST_ALARM
            }
            context.startForegroundService(intent)
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, AlarmForegroundService::class.java).apply {
                this.action = action
            }
            context.startService(intent)
        }

        fun pauseRuleAndAdvance(context: Context, option: PauseDurationOption, scope: PauseScope) {
            val intent = Intent(context, AlarmForegroundService::class.java).apply {
                action = ACTION_PAUSE_RULE
                putExtra(EXTRA_PAUSE_OPTION, option.name)
                putExtra(EXTRA_PAUSE_SCOPE, scope.name)
            }
            context.startService(intent)
        }
    }
}
