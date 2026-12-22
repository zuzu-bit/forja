package com.forja.app.core.data.db

import androidx.room.Room
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.lang.reflect.Modifier

/**
 * Migrarea Room 9 → 10 (Focus/Detox Recap): o bază v9 cu sesiuni existente trece la v10 fără pierderi,
 * tabela `focus_captures` se potrivește exact cu [FocusCaptureEntity] și are indexul `index_focus_captures_session`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Migration9To10Test {
    @After fun close() = V8Schema.closeAll()

    private fun seedV9(name: String) {
        V8Schema.open(name, 8).also { it.writableDatabase; it.close() }
        val v9 = V8Schema.open(name, 9) { db, _, _ -> ForjaDatabase.MIGRATION_8_9.migrate(db) }
        v9.writableDatabase.execSQL(
            "INSERT INTO focus_sessions (startAt, endAt, kind, plannedMin, rules, grown, withered, blockHits, endedBy) " +
                "VALUES (1000, 2000, 'detox', 30, '[]', 1, 0, '{\"com.zhiliaoapp.musically\":2}', 'timer')"
        )
        v9.close()
    }

    private fun migrateTo10(name: String) = V8Schema.open(name, 10) { db, from, to ->
        assertEquals(9, from)
        assertEquals(10, to)
        ForjaDatabase.MIGRATION_9_10.migrate(db)
    }

    @Test fun existingSessionsSurviveAndCapturesTableWorks() {
        seedV9("m910-rows.db")
        val db = migrateTo10("m910-rows.db").writableDatabase

        db.query("SELECT kind, blockHits, endedBy FROM focus_sessions").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("detox", c.getString(0))
            assertEquals("{\"com.zhiliaoapp.musically\":2}", c.getString(1))
            assertEquals("timer", c.getString(2))
        }
        assertEquals(0, V8Schema.count(db, "focus_captures"))

        // Două capturi pentru aceeași aplicație în aceeași sesiune (ieșiri repetate).
        db.execSQL("INSERT INTO focus_captures (session, pkg, label, at, file) VALUES (1, 'com.zhiliaoapp.musically', 'TikTok', 1200, '/f/1_t_1200.jpg')")
        db.execSQL("INSERT INTO focus_captures (session, pkg, label, at, file) VALUES (1, 'com.zhiliaoapp.musically', 'TikTok', 1500, '/f/1_t_1500.jpg')")
        assertEquals(2, V8Schema.count(db, "focus_captures"))
    }

    @Test fun focusCapturesSchemaAndIndexMatchEntity() {
        seedV9("m910-schema.db")
        val db = migrateTo10("m910-schema.db").writableDatabase

        val cls = FocusCaptureEntity::class.java
        val want = cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.associate { f ->
            f.name to when (f.type) {
                java.lang.Long.TYPE, java.lang.Integer.TYPE, java.lang.Boolean.TYPE,
                java.lang.Long::class.java, java.lang.Integer::class.java, java.lang.Boolean::class.java -> "INTEGER"
                java.lang.Double.TYPE, java.lang.Float.TYPE -> "REAL"
                String::class.java -> "TEXT"
                else -> "?" + f.type.name
            }
        }
        val got = V8Schema.columns(db, "focus_captures")
        assertEquals(want.keys.sorted(), got.keys.sorted())
        for ((col, type) in want) {
            assertEquals("focus_captures.$col type", type, got.getValue(col).first)
            assertTrue("focus_captures.$col NOT NULL", got.getValue(col).second)
        }

        val indexes = mutableListOf<String>()
        db.query("PRAGMA index_list(`focus_captures`)").use { c ->
            val nameIdx = c.getColumnIndexOrThrow("name")
            while (c.moveToNext()) indexes += c.getString(nameIdx)
        }
        assertTrue("index_focus_captures_session missing: $indexes", "index_focus_captures_session" in indexes)
    }

    @Test fun roomOpensMigratedV10AndQueriesCapturesAndLastEnded() = runBlocking {
        val name = "m910-room.db"
        seedV9(name)
        assertEquals(9, ForjaDatabase.MIGRATION_9_10.startVersion)
        assertEquals(10, ForjaDatabase.MIGRATION_9_10.endVersion)

        // Room real rulează migrările până la versiunea curentă și validează schema generată KSP.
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
            assertTrue(roomDb.openHelper.writableDatabase.version >= 10)
            val ended = roomDb.focusSessionDao().lastEnded().first()
            assertNotNull(ended)
            assertEquals("detox", ended!!.kind)

            val capDao = roomDb.focusCaptureDao()
            capDao.insert(FocusCaptureEntity(session = ended.id, pkg = "com.zhiliaoapp.musically", label = "TikTok", at = 1500L, file = "/tmp/1.jpg"))
            capDao.insert(FocusCaptureEntity(session = ended.id, pkg = "com.zhiliaoapp.musically", label = "TikTok", at = 1800L, file = "/tmp/2.jpg"))
            assertEquals(2, capDao.countForSession(ended.id))
            assertEquals(listOf(1500L, 1800L), capDao.observeForSession(ended.id).first().map { it.at })
        } finally {
            roomDb.close()
        }
    }
}
