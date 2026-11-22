package com.example.meditationapplication

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.meditationapplication.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    @Test
    fun migration1To2KeepsDataAndAddsSyncFields() {
        helper.createDatabase(DB_NAME, 1).use { db ->
            db.execSQL(
                "INSERT INTO sessions (type, meditation_id, started_at, duration_sec) VALUES " +
                    "('GUIDED', 'calm_evening', 1000, 600), ('TIMER', NULL, 2000, 900)"
            )
            db.execSQL("INSERT INTO favorites (meditation_id, added_at) VALUES ('deep_sleep', 1234)")
        }

        val db = helper.runMigrationsAndValidate(DB_NAME, 2, true, AppDatabase.MIGRATION_1_2)

        db.query("SELECT uuid, synced, duration_sec FROM sessions ORDER BY started_at").use { c ->
            assertEquals(2, c.count)
            val uuids = buildSet {
                while (c.moveToNext()) {
                    assertTrue(c.getString(0).matches(UUID_V4))
                    assertEquals(0, c.getInt(1))
                    add(c.getString(0))
                }
            }
            assertEquals(2, uuids.size)
        }
        db.query("SELECT added_at, updated_at, deleted_at, synced FROM favorites").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1234L, c.getLong(0))
            assertEquals(1234L, c.getLong(1))
            assertTrue(c.isNull(2))
            assertEquals(0, c.getInt(3))
        }
    }

    private companion object {
        const val DB_NAME = "migration-test"
        val UUID_V4 = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
    }
}
