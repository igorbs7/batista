package com.plantaoalerta.data.local.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.plantaoalerta.domain.model.AlertActionTaken
import com.plantaoalerta.domain.model.ApprovalMethod
import com.plantaoalerta.domain.model.DiscardReason

@Entity(
    tableName = "shift_alerts",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["groupTitle"]),
        Index(value = ["actionTaken"])
    ]
)
data class ShiftAlertEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val timestamp: Long,
    val packageName: String,
    val appName: String,
    val groupTitle: String,
    val senderName: String,
    /** Texto completo e integral da mensagem que deflagrou o alarme (sem truncamento) */
    val originalMessage: String,
    val detectedShift: String,
    val detectedCategory: String,
    val approvalMethod: ApprovalMethod,
    val approvalDetail: String,
    val actionTaken: AlertActionTaken = AlertActionTaken.PENDING,
    val actionTimestamp: Long? = null,
    val notificationKey: String,
    val isTest: Boolean = false,
    /** Adicionado na versão 2 do Room (MIGRATION_1_2) */
    @ColumnInfo(defaultValue = "")
    val aiModelUsed: String = ""
)

@Entity(
    tableName = "ignored_messages",
    indices = [Index(value = ["timestamp"])]
)
data class IgnoredMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val timestamp: Long,
    val packageName: String,
    val appName: String,
    val groupTitle: String,
    val senderName: String,
    /** Armazenamento resumido (até 160 caracteres) para manter o buffer de diagnóstico leve */
    val messageText: String,
    val discardReason: DiscardReason,
    val reasonDetail: String
)

enum class PauseScope {
    GLOBAL,
    GROUP
}

@Entity(
    tableName = "paused_rules",
    indices = [Index(value = ["resumeAtMillis"])]
)
data class PausedRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val scope: PauseScope,
    val groupPattern: String,
    val resumeAtMillis: Long,
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "scheduled_snoozes",
    indices = [Index(value = ["triggerAtMillis"])]
)
data class ScheduledSnoozeEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val alertId: Long,
    val payloadJson: String,
    val triggerAtMillis: Long
)

@Entity(
    tableName = "dedup_entries",
    indices = [Index(value = ["timestamp"])]
)
data class DedupEntryEntity(
    @PrimaryKey
    val messageHash: String,
    val groupKey: String,
    val timestamp: Long
)

/**
 * Espelho em tempo real dos plantões atualmente visíveis na seção "Disponíveis" da Soffia Web.
 * Adicionado na versão 3 do Room (MIGRATION_2_3).
 */
@Entity(
    tableName = "soffia_active_shifts",
    indices = [
        Index(value = ["lastSyncedMillis"]),
        Index(value = ["modalidade"])
    ]
)
data class SoffiaShiftEntity(
    @PrimaryKey
    val normalizedHash: String,
    val grupo: String,
    val local: String,
    /** "CESSAO" ou "TROCA" */
    val modalidade: String,
    val colega: String,
    val dataHora: String,
    val turno: String,
    val rawSummary: String,
    val matchesUserFilter: Boolean,
    val filterRejectReason: String,
    val firstSeenMillis: Long,
    val lastSyncedMillis: Long
)

/**
 * Cache persistente de hashes normalizados já vistos na Soffia Web (limpeza automática > 30 dias).
 * Adicionado na versão 3 do Room (MIGRATION_2_3).
 */
@Entity(
    tableName = "soffia_seen_hashes",
    indices = [Index(value = ["lastSeenMillis"])]
)
data class SoffiaSeenHashEntity(
    @PrimaryKey
    val normalizedHash: String,
    val firstSeenMillis: Long,
    val lastSeenMillis: Long
)
