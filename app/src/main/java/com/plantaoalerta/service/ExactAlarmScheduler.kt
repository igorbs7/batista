package com.plantaoalerta.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.plantaoalerta.data.local.db.PausedRuleEntity
import com.plantaoalerta.data.local.db.ScheduledSnoozeEntity
import com.plantaoalerta.data.repository.PlantaoRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gerencia agendamentos exatos via AlarmManager (SCHEDULE_EXACT_ALARM) para
 * garantir execução pontual mesmo em modo Doze:
 * - Adiar (Snooze)
 * - Reativação automática de "Desativar regra por..."
 * - Restauração automática após reinicialização do dispositivo (BOOT_COMPLETED)
 */
@Singleton
class ExactAlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: PlantaoRepository
) {
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun canScheduleExact(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun scheduleSnooze(snooze: ScheduledSnoozeEntity) {
        val intent = Intent(context, AlarmActionReceiver::class.java).apply {
            action = AlarmActionReceiver.ACTION_TRIGGER_SNOOZE
            putExtra(AlarmActionReceiver.EXTRA_SNOOZE_ID, snooze.id)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_SNOOZE_BASE + (snooze.id % 10_000).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleExactAt(snooze.triggerAtMillis, pi)
    }

    fun scheduleRuleResume(rule: PausedRuleEntity) {
        val intent = Intent(context, AlarmActionReceiver::class.java).apply {
            action = AlarmActionReceiver.ACTION_RESUME_PAUSED_RULE
            putExtra(AlarmActionReceiver.EXTRA_PAUSED_RULE_ID, rule.id)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_PAUSE_BASE + (rule.id % 10_000).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleExactAt(rule.resumeAtMillis, pi)
    }

    fun cancelRuleResume(ruleId: Long) {
        val intent = Intent(context, AlarmActionReceiver::class.java).apply {
            action = AlarmActionReceiver.ACTION_RESUME_PAUSED_RULE
            putExtra(AlarmActionReceiver.EXTRA_PAUSED_RULE_ID, ruleId)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_PAUSE_BASE + (ruleId % 10_000).toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            alarmManager.cancel(pi)
            pi.cancel()
        }
    }

    /**
     * Agenda verificação exata na próxima virada de horário de silêncio para sincronizar
     * o estado do Quick Settings Tile e notificações após boot ou alteração de janela.
     */
    fun scheduleNextQuietHoursSync() {
        val nextBoundary = Calendar.getInstance().apply {
            add(Calendar.MINUTE, 15)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val intent = Intent(context, AlarmActionReceiver::class.java).apply {
            action = AlarmActionReceiver.ACTION_SYNC_QUIET_HOURS
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_QUIET_SYNC,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleExactAt(nextBoundary, pi)
    }

    /**
     * Agenda o próximo ciclo exato da Soffia Web (mínimo 2 minutos, padrão 3 minutos —
     * contornando a limitação mínima de 15 minutos do WorkManager).
     */
    fun scheduleNextSoffiaSync(intervalMinutes: Int) {
        val safeMinutes = intervalMinutes.coerceIn(2, 60)
        val triggerAt = System.currentTimeMillis() + safeMinutes * 60_000L
        val intent = Intent(context, AlarmActionReceiver::class.java).apply {
            action = AlarmActionReceiver.ACTION_SOFFIA_SYNC_TICK
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_SOFFIA_SYNC,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleExactAt(triggerAt, pi)
    }

    fun cancelSoffiaSync() {
        val intent = Intent(context, AlarmActionReceiver::class.java).apply {
            action = AlarmActionReceiver.ACTION_SOFFIA_SYNC_TICK
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_SOFFIA_SYNC,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            alarmManager.cancel(pi)
            pi.cancel()
        }
    }

    suspend fun restoreAllAfterBoot() {
        val pendingSnoozes = repository.getPendingSnoozes()
        pendingSnoozes.forEach { scheduleSnooze(it) }

        val activePauses = repository.getActivePausedRules()
        activePauses.forEach { scheduleRuleResume(it) }

        val settings = repository.getSettings()
        if (settings.quietWindows.any { it.enabled }) {
            scheduleNextQuietHoursSync()
        }
        if (settings.soffiaEnabled) {
            scheduleNextSoffiaSync(settings.soffiaCheckIntervalMinutes)
        }
    }

    private fun scheduleExactAt(triggerAtMillis: Long, pendingIntent: PendingIntent) {
        val safeTrigger = maxOf(triggerAtMillis, System.currentTimeMillis() + 1_000L)
        try {
            if (canScheduleExact()) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    safeTrigger,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    safeTrigger,
                    pendingIntent
                )
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                safeTrigger,
                pendingIntent
            )
        }
    }

    companion object {
        private const val REQUEST_CODE_SNOOZE_BASE = 20_000
        private const val REQUEST_CODE_PAUSE_BASE = 40_000
        private const val REQUEST_CODE_QUIET_SYNC = 60_001
        private const val REQUEST_CODE_SOFFIA_SYNC = 60_002
    }
}
