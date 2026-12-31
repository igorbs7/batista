package com.plantaoalerta.service

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Monitora o estado vivo de conexão do PlantaoNotificationListenerService.
 * Após atualizações de APK (sideloading), o Android frequentemente mantém a permissão
 * marcada como ativa nas Configurações mas desconecta o binder do serviço.
 * Permite detectar essa inconsistência na abertura do app e acionar requestRebind().
 */
@Singleton
class NotificationListenerStateMonitor @Inject constructor() {

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    fun markConnected() {
        _isConnected.value = true
    }

    fun markDisconnected() {
        _isConnected.value = false
    }

    fun requestRebind(context: Context): Boolean {
        return runCatching {
            NotificationListenerService.requestRebind(
                ComponentName(context, PlantaoNotificationListenerService::class.java)
            )
            true
        }.getOrDefault(false)
    }
}
