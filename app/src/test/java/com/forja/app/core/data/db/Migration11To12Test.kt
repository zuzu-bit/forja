package com.forja.app.core.data.db

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Modifier

/**
 * Migrarea Room 11 → 12 (Inventar v3): datele existente din v8..v11 supraviețuiesc intacte, iar tabelele
 * `media_index_cache` și `inventory_undo_log` (+ indexul `index_inventory_undo_log_runId`) corespund 1:1 cu entitățile.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Migration11To12Test {
    @After fun close() = V8Schema.closeAll()

    private fun seedV11(name: String) {
        V8Schema.open(name, 8).also { it.writableDatabase; it.close() }
        V8Schema.open(name, 9) { db, _, _ -> ForjaDatabase.MIGRATION_8_9.migrate(db) }.also { it.writableDatabase; it.close() }
        V8Schema.open(name, 10) { db, _, _ -> ForjaDatabase.MIGRATION_9_10.migrate(db) }.also { it.writableDatabase; it.close() }
        val v11 = V8Schema.open(name, 11) { db, _, _ -> ForjaDatabase.MIGRATION_10_11.migrate(db) }
        v11.writableDatabase.apply {
            execSQL("INSERT INTO activities (startAt, endAt, distanceM, durationS, kcal, polyline, type) VALUES (1000, 2000, 4100.0, 1200, 240, '44.4,26.1', 'run')")
            execSQL("INSERT INTO activity_media (activityId, kind, camera, at, file, thumb, durationS, distanceM) VALUES (1, 'photo', 'back', 1500, '/a/1.jpg', '', 0, 500.0)")
        }
        v11.close()
    }

    private fun assertEntityMatchesTable(db: androidx.sqlite.db.SupportSQLiteDatabase, cls: Class<*>, table: String) {
        val want = cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.associate { f ->
            f.name to when (f.type) {
                java.lang.Long.TYPE, java.lang.Integer.TYPE, java.lang.Boolean.TYPE,
                java.lang.Long::class.java, java.lang.Integer::class.java, java.lang.Boolean::class.java -> "INTEGER"
                java.lang.Double.TYPE, java.lang.Float.TYPE, java.lang.Double::class.java, java.lang.Float::class.java -> "REAL"
                String::class.java -> "TEXT"
                else -> "?" + f.type.name
            }
        }
        val got = V8Schema.columns(db, table)
        assertEquals("$table columns", want.keys.sorted(), got.keys.sorted())
        for ((col, type) in want) assertEquals("$table.$col type", type, got.getValue(col).first)
        for (f in cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) && it.type.isPrimitive }) {
            assertTrue("$table.${f.name} NOT NULL", got.getValue(f.name).second)
        }
    }

    @Test fun v12TablesAndIndexesMatchEntities() {
        val name = "m1112-schema.db"
        seedV11(name)
        val db = V8Schema.open(name, 12) { sq, from, to ->
            assertEquals(11, from)
            assertEquals(12, to)
            ForjaDatabase.MIGRATION_11_12.migrate(sq)
        }.writableDatabase

        assertEntityMatchesTable(db, MediaIndexCacheEntity::class.java, "media_index_cache")
        assertEntityMatchesTable(db, InventoryUndoLogEntity::class.java, "inventory_undo_log")

        val indexes = mutableListOf<String>()
        db.query("PRAGMA index_list(`inventory_undo_log`)").use { c ->
            val idx = c.getColumnIndexOrThrow("name")
            while (c.moveToNext()) indexes += c.getString(idx)
        }
        assertTrue("index_inventory_undo_log_runId missing: $indexes", "index_inventory_undo_log_runId" in indexes)
    }

    @Test fun roomOpensMigratedV12AndPersistsCacheAndUndoLog() = runBlocking {
        val name = "m1112-room.db"
        seedV11(name)
        val roomDb = Room.databaseBuilder(RuntimeEnvironment.getApplication(), ForjaDatabase::class.java, name)
            .addMigrations(
                ForjaDatabase.MIGRATION_8_9,
                ForjaDatabase.MIGRATION_9_10,
                ForjaDatabase.MIGRATION_10_11,
                ForjaDatabase.MIGRATION_11_12
            )
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals(12, roomDb.openHelper.writableDatabase.version)
            assertEquals(1, roomDb.activityDao().all().first().size)

            val cacheDao = roomDb.mediaIndexCacheDao()
            cacheDao.upsertAll(
                listOf(
                    MediaIndexCacheEntity(
                        mediaId = 42L,
                        dateModified = 1700000L,
                        sizeBytes = 4_200_000L,
                        sha256 = "abc123",
                        dHash = 998877L,
                        meanR = 0.4,
                        meanG = 0.5,
                        meanB = 0.3,
                        centerBlurVar = 185.0,
                        exposureScore = 0.91,
                        contrast = 0.22,
                        isScreenshot = false,
                        semanticTag = "Călătorii",
                        updatedAt = 9000L
                    )
                )
            )
            val cached = cacheDao.byIds(listOf(42L))
            assertEquals(1, cached.size)
            assertEquals("Călătorii", cached.first().semanticTag)
            assertEquals(185.0, cached.first().centerBlurVar, 0.001)

            val undoDao = roomDb.inventoryUndoDao()
            undoDao.insertAll(
                listOf(
                    InventoryUndoLogEntity(
                        runId = "r_test",
                        appliedAt = 5000L,
                        itemId = "m:42",
                        uri = "content://media/external/images/media/42",
                        oldPath = "WhatsApp/Media/",
                        newPath = "Pictures/FORJA/Acte/",
                        wasTrashed = false
                    )
                )
            )
            assertEquals("r_test", undoDao.latestRunId())
            assertEquals(1, undoDao.forRun("r_test").size)
            undoDao.deleteRun("r_test")
            assertNull(undoDao.latestRunId())
        } finally {
            roomDb.close()
        }
    }
}
