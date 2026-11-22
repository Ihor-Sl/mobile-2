package com.example.meditationapplication.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Запис таблиці favorites. Медитація може бути в обраному не більше одного разу,
 * тому meditation_id є первинним ключем. Зв'язок з каталогом логічний (без FOREIGN KEY).
 * Видалення м'яке: запис із deleted_at передає факт видалення на інші пристрої.
 */
@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey
    @ColumnInfo(name = "meditation_id") val meditationId: String,
    /** Час додавання, мс від 01.01.1970 (UTC); використовується для сортування. */
    @ColumnInfo(name = "added_at") val addedAt: Long,
    /** Час останньої зміни; під час синхронізації перемагає новіший запис. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = addedAt,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val synced: Boolean = false,
)

@Dao
interface FavoriteDao {
    @Query("SELECT meditation_id FROM favorites WHERE deleted_at IS NULL ORDER BY added_at DESC")
    fun observeIds(): Flow<List<String>>

    @Query("SELECT * FROM favorites WHERE meditation_id = :id")
    suspend fun get(id: String): FavoriteEntity?

    @Upsert
    suspend fun upsert(favorite: FavoriteEntity)

    @Query("SELECT * FROM favorites WHERE synced = 0")
    suspend fun getUnsynced(): List<FavoriteEntity>

    @Query("DELETE FROM favorites")
    suspend fun clear()
}
