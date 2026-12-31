package com.plantaoalerta.domain.ai

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import com.plantaoalerta.domain.ai.dto.LocalModelItemDto
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class DeviceResourceSnapshot(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val isLowMemory: Boolean,
    val freeStorageMb: Long
)

data class ResourceEligibility(
    val isCompatible: Boolean,
    val warningMessage: String? = null
)

/**
 * Verifica compatibilidade real de RAM (ActivityManager.MemoryInfo) e armazenamento (StatFs)
 * antes de baixar ou carregar modelos locais de IA na memória, prevenindo OutOfMemoryError e travamentos.
 */
@Singleton
class DeviceResourceChecker @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun getModelsDirectory(): File {
        val dir = File(context.filesDir, "local_llm_models")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun inspect(): DeviceResourceSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalRamMb = memInfo.totalMem / BYTES_PER_MB
        val availableRamMb = memInfo.availMem / BYTES_PER_MB

        val dir = getModelsDirectory()
        val statFs = StatFs(dir.absolutePath)
        val freeStorageMb = statFs.availableBytes / BYTES_PER_MB

        return DeviceResourceSnapshot(
            totalRamMb = totalRamMb,
            availableRamMb = availableRamMb,
            isLowMemory = memInfo.lowMemory,
            freeStorageMb = freeStorageMb
        )
    }

    fun checkDownloadEligibility(model: LocalModelItemDto): ResourceEligibility {
        val snap = inspect()
        val requiredStorageMb = (model.sizeMb * 1.25).toLong() + STORAGE_SAFETY_MARGIN_MB
        if (snap.freeStorageMb < requiredStorageMb) {
            return ResourceEligibility(
                isCompatible = false,
                warningMessage = "Armazenamento insuficiente: livres ${snap.freeStorageMb} MB, necessários pelo menos ${requiredStorageMb} MB (inclui margem de segurança)."
            )
        }

        val requiredTotalRamMb = model.estimatedRamMb.toLong() + TOTAL_RAM_HEADROOM_MB
        if (snap.totalRamMb in 1 until requiredTotalRamMb) {
            return ResourceEligibility(
                isCompatible = false,
                warningMessage = "RAM total insuficiente (${snap.totalRamMb} MB) para ${model.name} (recomendado >= ${requiredTotalRamMb} MB)."
            )
        }

        return ResourceEligibility(isCompatible = true)
    }

    fun checkLoadEligibility(model: LocalModelItemDto): ResourceEligibility {
        val snap = inspect()
        if (snap.isLowMemory) {
            return ResourceEligibility(
                isCompatible = false,
                warningMessage = "Sistema em estado de pouca memória (lowMemory). Modelo local não será carregado para evitar travamento."
            )
        }

        val minAvailRamMb = (model.estimatedRamMb * 0.85).toLong().coerceAtLeast(450L)
        if (snap.availableRamMb in 1 until minAvailRamMb) {
            return ResourceEligibility(
                isCompatible = false,
                warningMessage = "RAM livre insuficiente (${snap.availableRamMb} MB livres; necessário >= ${minAvailRamMb} MB para ${model.name})."
            )
        }

        return ResourceEligibility(isCompatible = true)
    }

    companion object {
        private const val BYTES_PER_MB = 1024L * 1024L
        private const val STORAGE_SAFETY_MARGIN_MB = 300L
        private const val TOTAL_RAM_HEADROOM_MB = 512L
    }
}
