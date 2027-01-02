package com.plantaoalerta.data.local.backup

import android.content.Context
import android.net.Uri
import com.plantaoalerta.data.local.prefs.SettingsDataStore
import com.plantaoalerta.domain.model.AppSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class RulesBackupPayload(
    val schemaVersion: Int = 1,
    val exportedAtMillis: Long = System.currentTimeMillis(),
    val note: String = "Backup PlantaoAlerta - API Key e PIN de desbloqueio sao intencionalmente excluidos por seguranca.",
    val settings: AppSettings
)

@Singleton
class RulesBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsDataStore: SettingsDataStore,
    private val json: Json
) {
    /**
     * Exporta todas as regras, whitelists, blacklists, horários, turnos e mensagens padrão em JSON.
     * Por segurança, API Key e PIN residem apenas no EncryptedSharedPreferences e nunca entram aqui.
     */
    suspend fun exportToUri(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val currentSettings = settingsDataStore.getCurrentSettings()
            val sanitized = currentSettings.copy(
                // Nunca habilitar autoPinUnlock ou quickLogin automaticamente em um backup importado
                autoPinUnlockEnabled = false,
                soffiaQuickLoginEnabled = false
            )
            val payload = RulesBackupPayload(settings = sanitized)
            val serialized = json.encodeToString(payload)

            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(serialized.toByteArray(Charsets.UTF_8))
                stream.flush()
            } ?: error("Não foi possível abrir o destino de exportação")
        }
    }

    suspend fun importFromUri(uri: Uri): Result<AppSettings> = withContext(Dispatchers.IO) {
        runCatching {
            val rawText = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader(Charsets.UTF_8).readText()
            } ?: error("Não foi possível ler o arquivo de backup")

            val payload = json.decodeFromString<RulesBackupPayload>(rawText)
            val current = settingsDataStore.getCurrentSettings()

            val merged = payload.settings.copy(
                // Preserva o estado local de onboarding e opt-in de PIN do dispositivo atual
                onboardingCompleted = current.onboardingCompleted,
                autoPinUnlockEnabled = current.autoPinUnlockEnabled
            )
            settingsDataStore.replaceSettings(merged)
            merged
        }
    }
}
