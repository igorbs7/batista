package com.plantaoalerta.data.repository

import com.plantaoalerta.data.local.db.DedupDao
import com.plantaoalerta.data.local.db.DedupEntryEntity
import com.plantaoalerta.data.local.db.IgnoredMessageDao
import com.plantaoalerta.data.local.db.IgnoredMessageEntity
import com.plantaoalerta.data.local.db.PauseScope
import com.plantaoalerta.data.local.db.PausedRuleDao
import com.plantaoalerta.data.local.db.PausedRuleEntity
import com.plantaoalerta.data.local.db.ScheduledSnoozeDao
import com.plantaoalerta.data.local.db.ScheduledSnoozeEntity
import com.plantaoalerta.data.local.db.ShiftAlertDao
import com.plantaoalerta.data.local.db.ShiftAlertEntity
import com.plantaoalerta.data.local.db.SoffiaSeenHashDao
import com.plantaoalerta.data.local.db.SoffiaSeenHashEntity
import com.plantaoalerta.data.local.db.SoffiaShiftDao
import com.plantaoalerta.data.local.db.SoffiaShiftEntity
import com.plantaoalerta.data.local.prefs.SettingsDataStore
import com.plantaoalerta.domain.filter.TextNormalizer
import com.plantaoalerta.domain.model.AlertActionTaken
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.ApprovalMethod
import com.plantaoalerta.domain.model.DiscardReason
import com.plantaoalerta.domain.model.ShiftAlertPayload
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlantaoRepository @Inject constructor(
    private val shiftAlertDao: ShiftAlertDao,
    private val ignoredMessageDao: IgnoredMessageDao,
    private val pausedRuleDao: PausedRuleDao,
    private val scheduledSnoozeDao: ScheduledSnoozeDao,
    private val dedupDao: DedupDao,
    private val soffiaShiftDao: SoffiaShiftDao,
    private val soffiaSeenHashDao: SoffiaSeenHashDao,
    private val settingsDataStore: SettingsDataStore,
    private val json: Json
) {
    val settingsFlow: Flow<AppSettings> = settingsDataStore.settingsFlow

    suspend fun getSettings(): AppSettings = settingsDataStore.getCurrentSettings()

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings =
        settingsDataStore.updateSettings(transform)

    fun observeShiftHistory(): Flow<List<ShiftAlertEntity>> = shiftAlertDao.observeAll()

    fun observeIgnoredMessages(): Flow<List<IgnoredMessageEntity>> = ignoredMessageDao.observeLatest()

    fun observeActivePausedRules(): Flow<List<PausedRuleEntity>> =
        pausedRuleDao.observeActive(System.currentTimeMillis())

    fun observeSoffiaActiveShifts(): Flow<List<SoffiaShiftEntity>> = soffiaShiftDao.observeAll()

    suspend fun replaceSoffiaActiveShifts(shifts: List<SoffiaShiftEntity>) {
        soffiaShiftDao.replaceAll(shifts)
    }

    suspend fun findSoffiaSeenHash(hash: String): SoffiaSeenHashEntity? =
        soffiaSeenHashDao.findByHash(hash)

    suspend fun recordSoffiaSeenHashes(hashes: List<SoffiaSeenHashEntity>) {
        if (hashes.isNotEmpty()) {
            soffiaSeenHashDao.upsertAll(hashes)
        }
    }

    suspend fun purgeOldSoffiaHashes(maxAgeDays: Int = 30) {
        val cutoff = System.currentTimeMillis() - (maxAgeDays.toLong() * 24L * 60L * 60L * 1000L)
        soffiaSeenHashDao.purgeOlderThan(cutoff)
    }

    suspend fun recordApprovedAlert(
        notificationKey: String,
        packageName: String,
        appName: String,
        groupTitle: String,
        senderName: String,
        originalMessage: String,
        detectedShift: String,
        detectedCategory: String,
        approvalMethod: ApprovalMethod,
        approvalDetail: String,
        aiModelUsed: String = "",
        isTest: Boolean = false,
        isSoffiaOrigin: Boolean = false,
        soffiaModality: String = ""
    ): ShiftAlertPayload {
        val now = System.currentTimeMillis()
        val id = shiftAlertDao.insert(
            ShiftAlertEntity(
                timestamp = now,
                packageName = packageName,
                appName = appName,
                groupTitle = groupTitle,
                senderName = senderName,
                originalMessage = originalMessage, // Texto completo e integral (sem truncamento)
                detectedShift = detectedShift,
                detectedCategory = detectedCategory,
                approvalMethod = approvalMethod,
                approvalDetail = approvalDetail,
                actionTaken = AlertActionTaken.PENDING,
                notificationKey = notificationKey,
                isTest = isTest,
                aiModelUsed = aiModelUsed
            )
        )
        return ShiftAlertPayload(
            alertId = id,
            notificationKey = notificationKey,
            packageName = packageName,
            appName = appName,
            groupTitle = groupTitle,
            senderName = senderName,
            originalMessage = originalMessage,
            detectedShift = detectedShift,
            detectedCategory = detectedCategory,
            approvalMethod = approvalMethod,
            aiModelUsed = aiModelUsed,
            timestamp = now,
            isTest = isTest,
            isSoffiaOrigin = isSoffiaOrigin,
            soffiaModality = soffiaModality
        )
    }

    suspend fun updateAlertAction(alertId: Long, action: AlertActionTaken) {
        if (alertId > 0L) {
            shiftAlertDao.updateAction(alertId, action, System.currentTimeMillis())
        }
    }

    suspend fun logIgnoredMessage(
        packageName: String,
        appName: String,
        groupTitle: String,
        senderName: String,
        messageText: String,
        reason: DiscardReason,
        detail: String
    ) {
        val summarizedText = if (messageText.length > 160) {
            messageText.take(157).trimEnd() + "..."
        } else {
            messageText
        }
        ignoredMessageDao.insertAndTrim(
            IgnoredMessageEntity(
                timestamp = System.currentTimeMillis(),
                packageName = packageName,
                appName = appName,
                groupTitle = groupTitle,
                senderName = senderName,
                messageText = summarizedText,
                discardReason = reason,
                reasonDetail = detail.take(260)
            )
        )
    }

    suspend fun clearShiftHistory() = shiftAlertDao.clearAll()

    suspend fun clearIgnoredLog() = ignoredMessageDao.clearAll()

    /**
     * Verifica se a mensagem é duplicada dentro da janela configurada e registra o hash se for nova.
     * Retorna true se FOR duplicata (deve ser ignorada).
     */
    suspend fun checkAndRecordDuplicate(
        groupTitle: String,
        messageText: String,
        windowMinutes: Int
    ): Boolean {
        val now = System.currentTimeMillis()
        val windowMillis = windowMinutes.coerceAtLeast(0) * 60_000L
        if (windowMillis == 0L) return false

        val hash = TextNormalizer.computeDedupHash(groupTitle, messageText)
        val existing = dedupDao.findByHash(hash)
        if (existing != null && (now - existing.timestamp) < windowMillis) {
            return true
        }

        dedupDao.upsert(
            DedupEntryEntity(
                messageHash = hash,
                groupKey = TextNormalizer.normalize(groupTitle),
                timestamp = now
            )
        )
        // Limpa entradas mais antigas que 2x a janela ou 24h para manter tabela enxuta
        val retentionCutoff = now - maxOf(windowMillis * 2, 24 * 60 * 60_000L)
        dedupDao.purgeOlderThan(retentionCutoff)
        return false
    }

    suspend fun isGroupOrGlobalRulePaused(groupTitle: String): PausedRuleEntity? {
        val now = System.currentTimeMillis()
        pausedRuleDao.deleteExpired(now)
        val active = pausedRuleDao.getActive(now)
        val normGroup = TextNormalizer.normalize(groupTitle)
        return active.firstOrNull { rule ->
            when (rule.scope) {
                PauseScope.GLOBAL -> true
                PauseScope.GROUP -> {
                    val normPattern = TextNormalizer.normalize(rule.groupPattern)
                    normPattern.isNotBlank() && (normGroup == normPattern || normGroup.contains(normPattern))
                }
            }
        }
    }

    suspend fun addPausedRule(scope: PauseScope, groupPattern: String, resumeAtMillis: Long): PausedRuleEntity {
        val entity = PausedRuleEntity(
            scope = scope,
            groupPattern = groupPattern,
            resumeAtMillis = resumeAtMillis
        )
        val id = pausedRuleDao.insert(entity)
        return entity.copy(id = id)
    }

    suspend fun getActivePausedRules(): List<PausedRuleEntity> {
        val now = System.currentTimeMillis()
        pausedRuleDao.deleteExpired(now)
        return pausedRuleDao.getActive(now)
    }

    suspend fun removePausedRule(id: Long) = pausedRuleDao.deleteById(id)

    suspend fun saveScheduledSnooze(payload: ShiftAlertPayload, triggerAtMillis: Long): ScheduledSnoozeEntity {
        val entity = ScheduledSnoozeEntity(
            alertId = payload.alertId,
            payloadJson = json.encodeToString(payload),
            triggerAtMillis = triggerAtMillis
        )
        val id = scheduledSnoozeDao.insert(entity)
        return entity.copy(id = id)
    }

    suspend fun getScheduledSnooze(id: Long): Pair<ScheduledSnoozeEntity, ShiftAlertPayload>? {
        val entity = scheduledSnoozeDao.getById(id) ?: return null
        val payload = runCatching { json.decodeFromString<ShiftAlertPayload>(entity.payloadJson) }.getOrNull()
            ?: return null
        return entity to payload
    }

    suspend fun getPendingSnoozes(): List<ScheduledSnoozeEntity> {
        val now = System.currentTimeMillis()
        scheduledSnoozeDao.deleteOlderThan(now - 60_000L)
        return scheduledSnoozeDao.getPending(now)
    }

    suspend fun deleteScheduledSnooze(id: Long) = scheduledSnoozeDao.deleteById(id)
}
