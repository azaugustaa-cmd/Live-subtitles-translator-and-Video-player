package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [TranslationRecordEntity::class, CachedTranslation::class],
    version = 2,
    exportSchema = false,
)
abstract class SubGlassDatabase : RoomDatabase() {
    abstract fun translationDao(): TranslationDao
    abstract fun translationCacheDao(): TranslationCacheDao

    companion object {
        /** Adds the cache table; without this, updating the app would erase the translation log. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `translation_cache` (`cacheKey` TEXT NOT NULL, " +
                        "`sourceLanguageCode` TEXT NOT NULL, `originalText` TEXT NOT NULL, " +
                        "`translatedText` TEXT NOT NULL, `usedAtMs` INTEGER NOT NULL, PRIMARY KEY(`cacheKey`))"
                )
            }
        }

        @Volatile
        private var instance: SubGlassDatabase? = null

        fun getInstance(context: Context): SubGlassDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SubGlassDatabase::class.java,
                    "subglass_local.db",
                ).addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
