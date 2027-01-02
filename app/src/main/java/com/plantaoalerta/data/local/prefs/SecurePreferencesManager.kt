package com.plantaoalerta.data.local.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Armazenamento criptografado via Android Keystore (AES256-GCM / AES256-SIV)
 * exclusivo para segredos locais (API Key de IA e PIN opt-in de desbloqueio).
 * Estes dados NUNCA são incluídos em backups JSON nem em backups na nuvem.
 */
@Singleton
class SecurePreferencesManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context,
            SECURE_PREFS_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun saveApiKey(apiKey: String) {
        prefs.edit().putString(KEY_AI_API_KEY, apiKey.trim()).apply()
    }

    fun getApiKey(): String = prefs.getString(KEY_AI_API_KEY, "").orEmpty()

    fun hasApiKey(): Boolean = getApiKey().isNotBlank()

    fun clearApiKey() {
        prefs.edit().remove(KEY_AI_API_KEY).apply()
    }

    fun saveUnlockPin(pin: String) {
        val digitsOnly = pin.filter { it.isDigit() }
        if (digitsOnly.length in 4..16) {
            prefs.edit().putString(KEY_UNLOCK_PIN, digitsOnly).apply()
        }
    }

    fun getUnlockPin(): String = prefs.getString(KEY_UNLOCK_PIN, "").orEmpty()

    fun hasUnlockPin(): Boolean = getUnlockPin().length >= 4

    fun clearUnlockPin() {
        prefs.edit().remove(KEY_UNLOCK_PIN).apply()
    }

    // ===== Credenciais opcionais (opt-in) da Soffia Web — nunca gravadas em logs nem exportadas =====

    fun saveSoffiaCredentials(email: String, password: String) {
        prefs.edit()
            .putString(KEY_SOFFIA_EMAIL, email.trim())
            .putString(KEY_SOFFIA_PASSWORD, password)
            .apply()
    }

    fun getSoffiaEmail(): String = prefs.getString(KEY_SOFFIA_EMAIL, "").orEmpty()

    fun getSoffiaPassword(): String = prefs.getString(KEY_SOFFIA_PASSWORD, "").orEmpty()

    fun hasSoffiaCredentials(): Boolean =
        getSoffiaEmail().isNotBlank() && getSoffiaPassword().isNotBlank()

    fun clearSoffiaCredentials() {
        prefs.edit()
            .remove(KEY_SOFFIA_EMAIL)
            .remove(KEY_SOFFIA_PASSWORD)
            .apply()
    }

    companion object {
        const val SECURE_PREFS_FILE = "plantao_secure_prefs"
        private const val KEY_AI_API_KEY = "ai_api_key"
        private const val KEY_UNLOCK_PIN = "auto_unlock_pin"
        private const val KEY_SOFFIA_EMAIL = "soffia_login_email"
        private const val KEY_SOFFIA_PASSWORD = "soffia_login_password"
    }
}
