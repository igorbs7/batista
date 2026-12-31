package com.plantaoalerta

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioAttributes
import androidx.core.content.getSystemService
import com.plantaoalerta.shizuku.ShizukuManager
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class PlantaoAlertaApp : Application() {

    @Inject
    lateinit var shizukuManager: ShizukuManager

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        // Inicializa listeners do Shizuku com segurança (no-op silencioso se não instalado)
        shizukuManager.initialize()
    }

    private fun createNotificationChannels() {
        val manager = getSystemService<NotificationManager>() ?: return

        val alarmChannel = NotificationChannel(
            CHANNEL_SHIFT_ALARM,
            "Alertas de Plantão (Tela Cheia)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Dispara alertas persistentes em tela cheia quando um plantão médico é detectado."
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
            enableLights(true)
            enableVibration(false)
            setSound(
                null,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }

        val statusChannel = NotificationChannel(
            CHANNEL_MONITOR_STATUS,
            "Status do Monitoramento",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Notificações discretas de status de regras pausadas ou reiniciadas."
            setShowBadge(false)
        }

        manager.createNotificationChannel(alarmChannel)
        manager.createNotificationChannel(statusChannel)
    }

    companion object {
        const val CHANNEL_SHIFT_ALARM = "plantao_shift_alarm_v1"
        const val CHANNEL_MONITOR_STATUS = "plantao_monitor_status_v1"
    }
}
