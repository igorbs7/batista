package com.plantaoalerta.soffia

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.plantaoalerta.PlantaoAlertaApp
import com.plantaoalerta.R
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.service.ExactAlarmScheduler
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ForegroundService efêmero (`foregroundServiceType="dataSync"` no Android 14+) acordado pelo
 * AlarmManager exato a cada 2–3 minutos para executar a leitura headless da Soffia Web,
 * reagendar o próximo ciclo exato e encerrar-se imediatamente para preservar bateria.
 */
@AndroidEntryPoint
class SoffiaSyncService : Service() {

    @Inject
    lateinit var soffiaWebMonitor: SoffiaWebMonitor

    @Inject
    lateinit var repository: PlantaoRepository

    @Inject
    lateinit var exactAlarmScheduler: ExactAlarmScheduler

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteForeground()
        acquireShortWakeLock()

        serviceScope.launch {
            try {
                val result = soffiaWebMonitor.runSyncCycle(isManual = false)
                val settings = repository.getSettings()
                if (settings.soffiaEnabled && !result.sessionExpired) {
                    // Se aguardando rede, aplica backoff suave (ou próximo ciclo normal)
                    val delayMinutes = settings.soffiaCheckIntervalMinutes.coerceAtLeast(2)
                    exactAlarmScheduler.scheduleNextSoffiaSync(delayMinutes)
                }
            } finally {
                releaseWakeLock()
                ServiceCompat.stopForeground(this@SoffiaSyncService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun promoteForeground() {
        val notification: Notification = NotificationCompat.Builder(this, PlantaoAlertaApp.CHANNEL_SOFFIA_SYNC)
            .setSmallIcon(R.drawable.ic_notification_bell)
            .setContentTitle("PlantãoAlerta • Soffia Web")
            .setContentText("Verificando plantões disponíveis...")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun acquireShortWakeLock() {
        releaseWakeLock()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PlantaoAlerta:SoffiaSyncLock").apply {
            setReferenceCounted(false)
            acquire(30_000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 9210

        fun startSync(context: Context) {
            val intent = Intent(context, SoffiaSyncService::class.java)
            runCatching { context.startForegroundService(intent) }
        }
    }
}
