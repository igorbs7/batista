package com.plantaoalerta.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.soffia.SoffiaSyncService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Restaura automaticamente agendamentos exatos (Adiar/Snooze, regras pausadas e
 * sincronização de horário de silêncio) após reinicialização ou atualização do app.
 */
@AndroidEntryPoint
class BootCompletedReceiver : BroadcastReceiver() {

    @Inject
    lateinit var exactAlarmScheduler: ExactAlarmScheduler

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in setOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
            )
        ) {
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                exactAlarmScheduler.restoreAllAfterBoot()
                PlantaoTileService.requestRefresh(context)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * Recebe disparos exatos do AlarmManager para:
 * - Reativar alertas adiados ("Adiar" / Snooze)
 * - Encerrar pausas temporárias de regras ("Desativar regra por...")
 * - Atualizar estado do Quick Settings Tile em transições de Horário de Silêncio
 */
@AndroidEntryPoint
class AlarmActionReceiver : BroadcastReceiver() {

    @Inject
    lateinit var repository: PlantaoRepository

    @Inject
    lateinit var exactAlarmScheduler: ExactAlarmScheduler

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    ACTION_TRIGGER_SNOOZE -> {
                        val snoozeId = intent.getLongExtra(EXTRA_SNOOZE_ID, -1L)
                        if (snoozeId > 0L) {
                            val record = repository.getScheduledSnooze(snoozeId)
                            repository.deleteScheduledSnooze(snoozeId)
                            if (record != null) {
                                AlarmForegroundService.enqueueAlert(context, record.second)
                            }
                        }
                    }

                    ACTION_RESUME_PAUSED_RULE -> {
                        val ruleId = intent.getLongExtra(EXTRA_PAUSED_RULE_ID, -1L)
                        if (ruleId > 0L) {
                            repository.removePausedRule(ruleId)
                        }
                        PlantaoTileService.requestRefresh(context)
                    }

                    ACTION_SYNC_QUIET_HOURS -> {
                        PlantaoTileService.requestRefresh(context)
                        val settings = repository.getSettings()
                        if (settings.quietWindows.any { it.enabled }) {
                            exactAlarmScheduler.scheduleNextQuietHoursSync()
                        }
                    }

                    ACTION_SOFFIA_SYNC_TICK -> {
                        val settings = repository.getSettings()
                        if (settings.soffiaEnabled) {
                            SoffiaSyncService.startSync(context)
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_TRIGGER_SNOOZE = "com.plantaoalerta.alarm.TRIGGER_SNOOZE"
        const val ACTION_RESUME_PAUSED_RULE = "com.plantaoalerta.alarm.RESUME_PAUSED_RULE"
        const val ACTION_SYNC_QUIET_HOURS = "com.plantaoalerta.alarm.SYNC_QUIET_HOURS"
        const val ACTION_SOFFIA_SYNC_TICK = "com.plantaoalerta.alarm.SOFFIA_SYNC_TICK"

        const val EXTRA_SNOOZE_ID = "extra_snooze_id"
        const val EXTRA_PAUSED_RULE_ID = "extra_paused_rule_id"
    }
}
