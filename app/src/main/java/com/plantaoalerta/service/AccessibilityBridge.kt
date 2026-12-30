package com.plantaoalerta.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class PendingPrefillRequest(
    val targetPackage: String,
    val messageText: String,
    val groupTitle: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val timeoutMillis: Long = 2_500L
) {
    fun isExpired(now: Long = System.currentTimeMillis()): Boolean =
        (now - createdAtMillis) > timeoutMillis
}

class PendingPinUnlockRequest(
    private var pinDigits: CharArray,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val timeoutMillis: Long = 4_000L
) {
    fun isExpired(now: Long = System.currentTimeMillis()): Boolean =
        (now - createdAtMillis) > timeoutMillis

    fun consumeDigits(): CharArray {
        val copy = pinDigits.copyOf()
        pinDigits.fill('\u0000')
        return copy
    }

    fun wipe() {
        pinDigits.fill('\u0000')
    }
}

/**
 * Ponte segura entre AlarmAlertActivity e PlantaoAccessibilityService para coordenar:
 * 1) Pré-preenchimento sincronizado (até 2,5s) da mensagem padrão sem enviar automaticamente.
 * 2) Desbloqueio automático opt-in via PIN, com limpeza imediata dos dígitos da memória.
 */
@Singleton
class AccessibilityBridge @Inject constructor() {

    private val lock = Any()

    @Volatile
    private var prefillRequest: PendingPrefillRequest? = null

    @Volatile
    private var pinUnlockRequest: PendingPinUnlockRequest? = null

    private val _isAccessibilityRunning = MutableStateFlow(false)
    val isAccessibilityRunning: StateFlow<Boolean> = _isAccessibilityRunning.asStateFlow()

    fun setServiceConnected(connected: Boolean) {
        _isAccessibilityRunning.value = connected
    }

    fun armPrefill(targetPackage: String, messageText: String, groupTitle: String) {
        synchronized(lock) {
            prefillRequest = PendingPrefillRequest(
                targetPackage = targetPackage,
                messageText = messageText,
                groupTitle = groupTitle
            )
        }
    }

    fun peekValidPrefill(): PendingPrefillRequest? = synchronized(lock) {
        val req = prefillRequest ?: return@synchronized null
        if (req.isExpired()) {
            prefillRequest = null
            null
        } else {
            req
        }
    }

    fun clearPrefill() = synchronized(lock) {
        prefillRequest = null
    }

    fun armPinUnlock(pin: String) {
        val digits = pin.filter { it.isDigit() }
        if (digits.length < 4) return
        synchronized(lock) {
            pinUnlockRequest?.wipe()
            pinUnlockRequest = PendingPinUnlockRequest(digits.toCharArray())
        }
    }

    fun consumeValidPinDigits(): CharArray? = synchronized(lock) {
        val req = pinUnlockRequest ?: return@synchronized null
        pinUnlockRequest = null
        if (req.isExpired()) {
            req.wipe()
            null
        } else {
            req.consumeDigits()
        }
    }

    fun hasPendingPinUnlock(): Boolean = synchronized(lock) {
        val req = pinUnlockRequest ?: return@synchronized false
        if (req.isExpired()) {
            req.wipe()
            pinUnlockRequest = null
            false
        } else {
            true
        }
    }

    fun clearPinUnlock() = synchronized(lock) {
        pinUnlockRequest?.wipe()
        pinUnlockRequest = null
    }
}
