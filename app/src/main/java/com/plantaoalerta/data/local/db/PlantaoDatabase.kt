package com.plantaoalerta.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.plantaoalerta.domain.model.AlertActionTaken
import com.plantaoalerta.domain.model.ApprovalMethod
import com.plantaoalerta.domain.model.DiscardReason

class PlantaoTypeConverters {
    @TypeConverter
    fun fromApprovalMethod(value: ApprovalMethod): String = value.name

    @TypeConverter
    fun toApprovalMethod(value: String): ApprovalMethod =
        runCatching { ApprovalMethod.valueOf(value) }.getOrDefault(ApprovalMethod.LOCAL)

    @TypeConverter
    fun fromAlertActionTaken(value: AlertActionTaken): String = value.name

    @TypeConverter
    fun toAlertActionTaken(value: String): AlertActionTaken =
        runCatching { AlertActionTaken.valueOf(value) }.getOrDefault(AlertActionTaken.PENDING)

    @TypeConverter
    fun fromDiscardReason(value: DiscardReason): String = value.name

    @TypeConverter
    fun toDiscardReason(value: String): DiscardReason =
        runCatching { DiscardReason.valueOf(value) }.getOrDefault(DiscardReason.NO_SHIFT_MATCH)

    @TypeConverter
    fun fromPauseScope(value: PauseScope): String = value.name

    @TypeConverter
    fun toPauseScope(value: String): PauseScope =
        runCatching { PauseScope.valueOf(value) }.getOrDefault(PauseScope.GROUP)
}

@Database(
    entities = [
        ShiftAlertEntity::class,
        IgnoredMessageEntity::class,
        PausedRuleEntity::class,
        ScheduledSnoozeEntity::class,
        DedupEntryEntity::class
    ],
    version = 2,
    exportSchema = true
)
@TypeConverters(PlantaoTypeConverters::class)
abstract class PlantaoDatabase : RoomDatabase() {
    abstract fun shiftAlertDao(): ShiftAlertDao
    abstract fun ignoredMessageDao(): IgnoredMessageDao
    abstract fun pausedRuleDao(): PausedRuleDao
    abstract fun scheduledSnoozeDao(): ScheduledSnoozeDao
    abstract fun dedupDao(): DedupDao

    companion object {
        const val DATABASE_NAME = "plantao_alerta.db"

        /**
         * Migração segura da v1 (1.0.0) -> v2 (1.1.0):
         * Adiciona a coluna `aiModelUsed` na tabela `shift_alerts` preservando
         * integralmente o histórico, pausas e logs do usuário.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE shift_alerts ADD COLUMN aiModelUsed TEXT NOT NULL DEFAULT ''")
            }
        }
    }
}
