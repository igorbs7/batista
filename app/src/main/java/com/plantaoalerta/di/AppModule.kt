package com.plantaoalerta.di

import android.content.Context
import androidx.room.Room
import com.plantaoalerta.data.local.db.DedupDao
import com.plantaoalerta.data.local.db.IgnoredMessageDao
import com.plantaoalerta.data.local.db.PausedRuleDao
import com.plantaoalerta.data.local.db.PlantaoDatabase
import com.plantaoalerta.data.local.db.ScheduledSnoozeDao
import com.plantaoalerta.data.local.db.ShiftAlertDao
import com.plantaoalerta.data.local.db.SoffiaSeenHashDao
import com.plantaoalerta.data.local.db.SoffiaShiftDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
        isLenient = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): PlantaoDatabase =
        Room.databaseBuilder(
            context,
            PlantaoDatabase::class.java,
            PlantaoDatabase.DATABASE_NAME
        )
            .addMigrations(
                PlantaoDatabase.MIGRATION_1_2,
                PlantaoDatabase.MIGRATION_2_3
            )
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideShiftAlertDao(db: PlantaoDatabase): ShiftAlertDao = db.shiftAlertDao()

    @Provides
    fun provideIgnoredMessageDao(db: PlantaoDatabase): IgnoredMessageDao = db.ignoredMessageDao()

    @Provides
    fun providePausedRuleDao(db: PlantaoDatabase): PausedRuleDao = db.pausedRuleDao()

    @Provides
    fun provideScheduledSnoozeDao(db: PlantaoDatabase): ScheduledSnoozeDao = db.scheduledSnoozeDao()

    @Provides
    fun provideDedupDao(db: PlantaoDatabase): DedupDao = db.dedupDao()

    @Provides
    fun provideSoffiaShiftDao(db: PlantaoDatabase): SoffiaShiftDao = db.soffiaShiftDao()

    @Provides
    fun provideSoffiaSeenHashDao(db: PlantaoDatabase): SoffiaSeenHashDao = db.soffiaSeenHashDao()
}
