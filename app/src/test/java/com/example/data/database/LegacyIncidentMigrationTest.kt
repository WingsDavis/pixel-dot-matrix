package com.example.data.database

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.entity.IncidentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LegacyIncidentMigrationTest {
    @Test
    fun migrationsPreserveEveryLegacyFieldAndAssignStableIncidentState() {
        legacyHelper().use { helper ->
            val db = helper.writableDatabase
            val original = legacyRows(db)

            AppDatabase.MIGRATION_4_5.migrate(db)
            assertEquals(original, legacyRows(db))
            assertIncidents(db)

            AppDatabase.MIGRATION_5_6.migrate(db)
            assertEquals(original, legacyRows(db))
            assertIncidents(db)
        }
    }

    @Test
    fun uniqueIndexRejectsDuplicateLegacyIdWithoutReplacingTheOriginal() {
        legacyHelper().use { helper ->
            val db = helper.writableDatabase
            AppDatabase.MIGRATION_4_5.migrate(db)
            AppDatabase.MIGRATION_5_6.migrate(db)

            db.query("PRAGMA index_info(index_panic_logs_incidentId)").use { cursor ->
                assertEquals(1, cursor.count)
                assertTrue(cursor.moveToFirst())
                assertEquals("incidentId", cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
            val insert = "INSERT INTO panic_logs (timestamp, stepsTaken, incidentId) VALUES (1700000090000, 0, ?)"
            db.execSQL(insert, arrayOf("new-incident"))
            val beforeDuplicate = legacyRows(db)
            assertThrows(SQLiteConstraintException::class.java) {
                db.execSQL(insert, arrayOf("legacy-42"))
            }
            assertEquals(beforeDuplicate, legacyRows(db))
        }
    }

    private fun assertIncidents(db: SupportSQLiteDatabase) {
        val expected = mapOf(
            3 to IncidentStatus.OPEN,
            7 to IncidentStatus.OPEN,
            12 to IncidentStatus.PENDING_DETAIL,
            19 to IncidentStatus.PENDING_DETAIL,
            42 to IncidentStatus.CLOSED,
            61 to IncidentStatus.CLOSED,
            83 to IncidentStatus.CLOSED
        )
        db.query("SELECT id, incidentId, incidentType, sourceDevice, incidentStatus FROM panic_logs").use { cursor ->
            assertEquals(expected.size, cursor.count)
            while (cursor.moveToNext()) {
                val id = cursor.getInt(0)
                assertEquals("legacy-$id", cursor.getString(1))
                assertEquals("PANIC", cursor.getString(2))
                assertEquals("PHONE", cursor.getString(3))
                assertEquals("Status for legacy-$id", expected.getValue(id), cursor.getString(4))
            }
        }
    }

    private fun legacyRows(db: SupportSQLiteDatabase): List<List<String?>> =
        db.query("SELECT $legacyColumns FROM panic_logs ORDER BY id").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(List(cursor.columnCount) { cursor.getString(it) })
                }
            }
        }

    private val legacyColumns =
        "id, timestamp, heartRateSpike, stepsTaken, resolvedAt, targetApp, triggerReason, forensicNotes, taskName"

    private fun legacyHelper(): SupportSQLiteOpenHelper {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val callback = object : SupportSQLiteOpenHelper.Callback(4) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE panic_logs (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        timestamp INTEGER NOT NULL,
                        heartRateSpike INTEGER,
                        stepsTaken INTEGER NOT NULL,
                        resolvedAt INTEGER,
                        targetApp TEXT,
                        triggerReason TEXT,
                        forensicNotes TEXT,
                        taskName TEXT
                    )""".trimIndent()
                )
                db.execSQL(
                    """INSERT INTO panic_logs ($legacyColumns) VALUES
                        (3,  1700000000000, NULL, 0, NULL,          NULL, NULL, NULL, NULL),
                        (7,  1700000010000, 115,  4, NULL,          'com.chat', NULL, NULL, 'Review'),
                        (12, 1700000020000, 120,  3, 1700000025000, NULL, NULL, NULL, 'Writing'),
                        (19, 1700000030000, NULL, 0, 1700000035000, '', '', '', NULL),
                        (42, 1700000040000, 127,  9, 1700000045000, 'com.mail', NULL, NULL, 'Draft'),
                        (61, 1700000050000, NULL, 2, 1700000055000, NULL, 'Notification', NULL, NULL),
                        (83, 1700000060000, 108,  1, 1700000065000, NULL, NULL, 'Couldn''t focus', 'Debug')
                    """.trimIndent()
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                error("The test runs each migration explicitly")
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context).callback(callback).build()
        return FrameworkSQLiteOpenHelperFactory().create(config)
    }
}
