package com.example.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/** An answer from a paid service, kept so the same line is never bought twice. */
@Entity(tableName = "translation_cache")
data class CachedTranslation(
    @PrimaryKey val cacheKey: String,
    val sourceLanguageCode: String,
    val originalText: String,
    val translatedText: String,
    val usedAtMs: Long,
)

@Dao
interface TranslationCacheDao {
    @Query("SELECT * FROM translation_cache WHERE cacheKey = :key")
    suspend fun find(key: String): CachedTranslation?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(line: CachedTranslation)

    @Query(
        "DELETE FROM translation_cache WHERE cacheKey NOT IN " +
            "(SELECT cacheKey FROM translation_cache ORDER BY usedAtMs DESC LIMIT :keep)"
    )
    suspend fun trim(keep: Int)

    @Query("DELETE FROM translation_cache")
    suspend fun clear()
}
