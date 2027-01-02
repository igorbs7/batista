package com.plantaoalerta.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.plantaoalerta.domain.model.AlertActionTaken
import kotlinx.coroutines.flow.Flow

@Dao
interface ShiftAlertDao {
    @Insert
    suspend fun insert(entity: ShiftAlertEntity): Long

    @Query("SELECT * FROM shift_alerts ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<ShiftAlertEntity>>

    @Query("SELECT * FROM shift_alerts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ShiftAlertEntity?

    @Query("UPDATE shift_alerts SET actionTaken = :action, actionTimestamp = :actionTimestamp WHERE id = :id")
    suspend fun updateAction(id: Long, action: AlertActionTaken, actionTimestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM shift_alerts")
    suspend fun clearAll()
}

@Dao
interface IgnoredMessageDao {
    @Insert
    suspend fun insertRaw(entity: IgnoredMessageEntity): Long

    /**
     * Mantém um buffer circular estrito das últimas 30 mensagens descartadas para diagnóstico.
     */
    @Query(
        """
        DELETE FROM ignored_messages
        WHERE id NOT IN (
            SELECT id FROM ignored_messages
            ORDER BY timestamp DESC, id DESC
            LIMIT :maxEntries
        )
        """
    )
    suspend fun trimToLimit(maxEntries: Int = MAX_DIAGNOSTIC_LOG_SIZE)

    @Transaction
    suspend fun insertAndTrim(entity: IgnoredMessageEntity) {
        insertRaw(entity)
        trimToLimit(MAX_DIAGNOSTIC_LOG_SIZE)
    }

    @Query("SELECT * FROM ignored_messages ORDER BY timestamp DESC, id DESC LIMIT 30")
    fun observeLatest(): Flow<List<IgnoredMessageEntity>>

    @Query("DELETE FROM ignored_messages")
    suspend fun clearAll()

    companion object {
        const val MAX_DIAGNOSTIC_LOG_SIZE = 30
    }
}

@Dao
interface PausedRuleDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: PausedRuleEntity): Long

    @Query("SELECT * FROM paused_rules WHERE resumeAtMillis > :nowMillis ORDER BY resumeAtMillis ASC")
    fun observeActive(nowMillis: Long): Flow<List<PausedRuleEntity>>

    @Query("SELECT * FROM paused_rules WHERE resumeAtMillis > :nowMillis")
    suspend fun getActive(nowMillis: Long): List<PausedRuleEntity>

    @Query("DELETE FROM paused_rules WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM paused_rules WHERE resumeAtMillis <= :nowMillis")
    suspend fun deleteExpired(nowMillis: Long)

    @Query("DELETE FROM paused_rules")
    suspend fun clearAll()
}

@Dao
interface ScheduledSnoozeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ScheduledSnoozeEntity): Long

    @Query("SELECT * FROM scheduled_snoozes WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ScheduledSnoozeEntity?

    @Query("SELECT * FROM scheduled_snoozes WHERE triggerAtMillis > :nowMillis")
    suspend fun getPending(nowMillis: Long): List<ScheduledSnoozeEntity>

    @Query("DELETE FROM scheduled_snoozes WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM scheduled_snoozes WHERE triggerAtMillis <= :cutoffMillis")
    suspend fun deleteOlderThan(cutoffMillis: Long)
}

@Dao
interface DedupDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: DedupEntryEntity)

    @Query("SELECT * FROM dedup_entries WHERE messageHash = :hash LIMIT 1")
    suspend fun findByHash(hash: String): DedupEntryEntity?

    @Query("DELETE FROM dedup_entries WHERE timestamp < :cutoffMillis")
    suspend fun purgeOlderThan(cutoffMillis: Long)
}

@Dao
interface SoffiaShiftDao {
    @Query("SELECT * FROM soffia_active_shifts ORDER BY dataHora ASC, grupo ASC")
    fun observeAll(): Flow<List<SoffiaShiftEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<SoffiaShiftEntity>)

    @Query("DELETE FROM soffia_active_shifts")
    suspend fun clearAll()

    @Transaction
    suspend fun replaceAll(entities: List<SoffiaShiftEntity>) {
        clearAll()
        if (entities.isNotEmpty()) {
            insertAll(entities)
        }
    }
}

@Dao
interface SoffiaSeenHashDao {
    @Query("SELECT * FROM soffia_seen_hashes WHERE normalizedHash = :hash LIMIT 1")
    suspend fun findByHash(hash: String): SoffiaSeenHashEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SoffiaSeenHashEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<SoffiaSeenHashEntity>)

    @Query("DELETE FROM soffia_seen_hashes WHERE lastSeenMillis < :cutoffMillis")
    suspend fun purgeOlderThan(cutoffMillis: Long)

    @Query("SELECT COUNT(*) FROM soffia_seen_hashes")
    suspend fun count(): Int
}
