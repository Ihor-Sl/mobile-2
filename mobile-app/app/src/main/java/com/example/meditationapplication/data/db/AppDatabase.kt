package com.example.meditationapplication.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** База даних meditation.db з таблицями sessions і favorites. */
@Database(
    entities = [SessionEntity::class, FavoriteEntity::class],
    version = 2,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun favoriteDao(): FavoriteDao

    companion object {
        const val NAME = "meditation.db"

        /** Додає поля для синхронізації. Наявні записи зберігаються і стають несинхронізованими. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN uuid TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sessions ADD COLUMN synced INTEGER NOT NULL DEFAULT 0")
                // UUID v4 у канонічному вигляді: саме так його повертає PostgreSQL
                db.execSQL(
                    """
                    UPDATE sessions SET uuid =
                        lower(hex(randomblob(4))) || '-' ||
                        lower(hex(randomblob(2))) || '-4' ||
                        substr(lower(hex(randomblob(2))), 2) || '-' ||
                        substr('89ab', abs(random()) % 4 + 1, 1) ||
                        substr(lower(hex(randomblob(2))), 2) || '-' ||
                        lower(hex(randomblob(6)))
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX index_sessions_uuid ON sessions (uuid)")

                db.execSQL("ALTER TABLE favorites ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE favorites ADD COLUMN deleted_at INTEGER")
                db.execSQL("ALTER TABLE favorites ADD COLUMN synced INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE favorites SET updated_at = added_at")
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
