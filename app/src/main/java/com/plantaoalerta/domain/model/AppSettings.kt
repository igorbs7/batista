package com.plantaoalerta.domain.model

import kotlinx.serialization.Serializable
import java.util.Calendar

@Serializable
enum class SourceFilterMode {
    WHITELIST,
    BLACKLIST
}

@Serializable
enum class FilterMode {
    LOCAL_ONLY,
    AI_ONLY,
    HYBRID
}

@Serializable
enum class AiProvider(val displayName: String, val defaultModel: String, val defaultBaseUrl: String) {
    GEMINI("Google Gemini", "gemini-2.5-flash", "https://generativelanguage.googleapis.com"),
    OPENAI("OpenAI / ChatGPT", "gpt-4o-mini", "https://api.openai.com/v1"),
    ANTHROPIC("Anthropic / Claude", "claude-3-5-haiku-latest", "https://api.anthropic.com/v1"),
    OPENAI_COMPATIBLE("Groq / OpenRouter / Outro", "llama-3.1-8b-instant", "https://api.groq.com/openai/v1"),
    LOCAL_ON_DEVICE("Modelo Local (Offline / On-Device)", "", "")
}

@Serializable
enum class AiFallbackPolicy {
    /** Padrão obrigatório: descarta silenciosamente em caso de falha/timeout/erro da IA */
    DISCARD,
    /** Mantido apenas para compatibilidade de deserialização de backups antigos; tratado como DISCARD */
    TREAT_AS_VALID
}

@Serializable
enum class SoffiaOpenTarget(val label: String) {
    NATIVE_APP_PREFERRED("App nativo da Soffia (padrão)"),
    INTERNAL_WEBVIEW("WebView interna")
}

@Serializable
enum class VibrationPattern(val displayName: String, val timings: LongArray) {
    GENTLE("Suave", longArrayOf(0, 300, 500, 300, 700)),
    CONTINUOUS("Contínua", longArrayOf(0, 1000, 200)),
    URGENT_PULSE("Pulso Urgente", longArrayOf(0, 400, 150, 400, 150, 600, 400)),
    SOS("SOS Médico", longArrayOf(0, 150, 100, 150, 100, 150, 250, 450, 100, 450, 100, 450, 250, 150, 100, 150, 100, 150, 600))
}

@Serializable
data class QuietWindow(
    val id: String = "default",
    val label: String = "Horário de Silêncio",
    val enabled: Boolean = false,
    /** Dias da semana no padrão java.util.Calendar (SUNDAY=1 .. SATURDAY=7) */
    val daysOfWeek: Set<Int> = setOf(
        Calendar.SUNDAY,
        Calendar.MONDAY,
        Calendar.TUESDAY,
        Calendar.WEDNESDAY,
        Calendar.THURSDAY,
        Calendar.FRIDAY,
        Calendar.SATURDAY
    ),
    val startHour: Int = 23,
    val startMinute: Int = 0,
    val endHour: Int = 6,
    val endMinute: Int = 0
) {
    fun isActiveAt(calendar: Calendar): Boolean {
        if (!enabled) return false
        val day = calendar.get(Calendar.DAY_OF_WEEK)
        val currentMinutes = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        val startMinutes = startHour * 60 + startMinute
        val endMinutes = endHour * 60 + endMinute

        return if (startMinutes <= endMinutes) {
            day in daysOfWeek && currentMinutes in startMinutes until endMinutes
        } else {
            val prevDay = if (day == Calendar.SUNDAY) Calendar.SATURDAY else day - 1
            (day in daysOfWeek && currentMinutes >= startMinutes) ||
                (prevDay in daysOfWeek && currentMinutes < endMinutes)
        }
    }
}

@Serializable
data class AppSettings(
    val appDisplayName: String = "PlantãoAlerta",
    val isMonitoringEnabled: Boolean = true,
    val monitorAllApps: Boolean = false,
    val monitoredPackages: Set<String> = DEFAULT_MONITORED_PACKAGES,
    val sourceFilterMode: SourceFilterMode = SourceFilterMode.WHITELIST,
    val whitelistedGroups: List<String> = emptyList(),
    val blacklistedGroups: List<String> = emptyList(),
    val dedupWindowMinutes: Int = 5,
    val quietWindows: List<QuietWindow> = listOf(QuietWindow()),

    // Motor de filtragem e gestão de modelos (Nuvem e Local)
    val filterMode: FilterMode = FilterMode.HYBRID,
    val aiProvider: AiProvider = AiProvider.GEMINI,
    val aiModel: String = "gemini-2.5-flash",
    val customAiBaseUrl: String = "https://api.groq.com/openai/v1",
    val aiTimeoutSeconds: Int = 3,
    val aiFallbackPolicy: AiFallbackPolicy = AiFallbackPolicy.DISCARD,
    val cachedCloudModels: Map<String, List<String>> = emptyMap(),
    val selectedLocalModelId: String = "",
    val localCatalogUrl: String = DEFAULT_LOCAL_CATALOG_URL,
    val cachedLocalCatalogJson: String = "",

    // Categorias e turnos
    val includeClinico: Boolean = true,
    val includePediatria: Boolean = true,
    val includeFlex: Boolean = true,
    val customCategoryKeywords: List<String> = emptyList(),
    val enabledShifts: Set<String> = DEFAULT_SHIFTS,
    val customShiftKeywords: List<String> = emptyList(),
    val blacklistKeywords: List<String> = emptyList(),

    // Alarme, áudio e vibração
    val ringtoneUri: String = "",
    val bypassSilentMode: Boolean = true,
    val forceSpeakerOutput: Boolean = false,
    val forceMinVolumeEnabled: Boolean = true,
    val minVolumePercent: Int = 80,
    val vibrationEnabled: Boolean = true,
    val vibrationPattern: VibrationPattern = VibrationPattern.URGENT_PULSE,
    val vibrationIntensity: Int = 220,
    val autoSilenceSeconds: Int = 120,
    val snoozeMinutes: Int = 5,
    val shakeToCancelEnabled: Boolean = true,

    // Resposta rápida, desbloqueio e Modo Turbo (Shizuku)
    val defaultReplyMessage: String = "Eu",
    val perGroupReplyMessages: Map<String, String> = emptyMap(),
    val autoPrefillEnabled: Boolean = true,
    val autoPinUnlockEnabled: Boolean = false,
    val shizukuTurboEnabled: Boolean = true,

    // Módulo Soffia Web (web.soffia.co)
    val soffiaEnabled: Boolean = false,
    val soffiaCheckIntervalMinutes: Int = 3,
    val soffiaQuickLoginEnabled: Boolean = false,
    val soffiaAlertCessao: Boolean = true,
    val soffiaAlertTroca: Boolean = false,
    val soffiaAlertOnFirstSync: Boolean = false,
    val soffiaAllowedGroups: List<String> = emptyList(),
    val soffiaAllowedLocations: List<String> = emptyList(),
    val soffiaBlockedLocations: List<String> = emptyList(),
    val soffiaOpenTarget: SoffiaOpenTarget = SoffiaOpenTarget.NATIVE_APP_PREFERRED,
    val soffiaManualAppPackage: String = "",
    val soffiaLastLoginMillis: Long = 0L,
    val soffiaLastSyncMillis: Long = 0L,
    val soffiaNeedsInitialSilentSeed: Boolean = false,

    // Onboarding
    val onboardingCompleted: Boolean = false
) {
    fun resolveReplyMessageForGroup(groupTitle: String): String {
        val normalized = groupTitle.trim().lowercase()
        val match = perGroupReplyMessages.entries.firstOrNull { (key, _) ->
            val k = key.trim().lowercase()
            k.isNotEmpty() && (normalized == k || normalized.contains(k))
        }
        return match?.value?.takeIf { it.isNotBlank() } ?: defaultReplyMessage
    }

    fun isWithinQuietHours(now: Calendar = Calendar.getInstance()): Boolean {
        return quietWindows.any { it.isActiveAt(now) }
    }

    fun effectiveBaseUrl(): String {
        return when (aiProvider) {
            AiProvider.OPENAI_COMPATIBLE -> customAiBaseUrl.trim().trimEnd('/').ifBlank { aiProvider.defaultBaseUrl }
            else -> aiProvider.defaultBaseUrl
        }
    }

    companion object {
        val DEFAULT_MONITORED_PACKAGES = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger"
        )

        val DEFAULT_SHIFTS = setOf(
            "M", "T", "N", "MT", "SN", "TSN", "REFORÇO", "12H", "24H", "6H"
        )

        const val DEFAULT_LOCAL_CATALOG_URL =
            "https://huggingface.co/datasets/plantaoalerta/litert-catalog/resolve/main/models.json"
    }
}
