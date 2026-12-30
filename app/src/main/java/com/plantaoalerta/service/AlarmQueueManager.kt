package com.plantaoalerta.service

import com.plantaoalerta.domain.model.ShiftAlertPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class AlarmQueueState(
    val currentAlert: ShiftAlertPayload? = null,
    val queuedCount: Int = 0,
    val currentPosition: Int = 0,
    val totalInBatch: Int = 0,
    val isRinging: Boolean = false
) {
    val hasQueueBadge: Boolean get() = totalInBatch > 1 && currentAlert != null
    val queueBadgeText: String get() = "$currentPosition de $totalInBatch"
}

/**
 * Gerenciador de fila FIFO para alertas de plantão.
 * Garante que novas ofertas que chegam durante um alarme ativo sejam empilhadas
 * sem sobrescrever nem descartar o alerta atual.
 */
@Singleton
class AlarmQueueManager @Inject constructor() {

    private val lock = Any()
    private val queue = ArrayDeque<ShiftAlertPayload>()
    private var current: ShiftAlertPayload? = null
    private var batchCurrentPosition = 0
    private var batchTotal = 0
    private var ringing = false

    private val _state = MutableStateFlow(AlarmQueueState())
    val state: StateFlow<AlarmQueueState> = _state.asStateFlow()

    /**
     * Enfileira um alerta. Retorna true se este alerta se tornou imediatamente o alerta ativo
     * (fila estava vazia), ou false se foi empilhado aguardando o alerta atual ser tratado.
     */
    fun enqueue(alert: ShiftAlertPayload): Boolean = synchronized(lock) {
        if (current == null) {
            current = alert
            batchCurrentPosition = 1
            batchTotal = 1
            ringing = true
            publishStateLocked()
            true
        } else {
            // Evita duplicar exatamente o mesmo alertId se um re-trigger ocorrer
            if (current?.alertId == alert.alertId || queue.any { it.alertId == alert.alertId }) {
                return@synchronized false
            }
            queue.addLast(alert)
            batchTotal += 1
            publishStateLocked()
            false
        }
    }

    fun getCurrentAlert(): ShiftAlertPayload? = synchronized(lock) { current }

    fun setRinging(isRinging: Boolean) = synchronized(lock) {
        ringing = isRinging
        publishStateLocked()
    }

    /**
     * Remove o alerta atual e avança para o próximo da fila FIFO (se houver).
     * Retorna o próximo alerta ou null se a fila ficou vazia.
     */
    fun advanceToNext(): ShiftAlertPayload? = synchronized(lock) {
        val next = queue.removeFirstOrNull()
        if (next != null) {
            current = next
            batchCurrentPosition += 1
            ringing = true
        } else {
            current = null
            batchCurrentPosition = 0
            batchTotal = 0
            ringing = false
        }
        publishStateLocked()
        next
    }

    fun clearAll() = synchronized(lock) {
        queue.clear()
        current = null
        batchCurrentPosition = 0
        batchTotal = 0
        ringing = false
        publishStateLocked()
    }

    private fun publishStateLocked() {
        _state.value = AlarmQueueState(
            currentAlert = current,
            queuedCount = queue.size,
            currentPosition = batchCurrentPosition,
            totalInBatch = batchTotal,
            isRinging = ringing
        )
    }
}
