package com.forja.app.core.data.db

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Modifier

/**
 * Migrarea Room 10 → 11 (Amintiri foto/video în alergări): activitățile și capturile Focus existente supraviețuiesc,
 * tabela `activity_media` și indexul ei corespund exact cu [ActivityMediaEntity], iar Room real o deschide curat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Migration10To11Test {
    @After fun close() = V8Schema.closeAll()

    private fun seedV10(name: String) {
        V8Schema.open(name, 8).also { it.writableDatabase; it.close() }
        V8Schema.open(name, 9) { db, _, _ -> ForjaDatabase.MIGRATION_8_9.migrate(db) }.also { it.writableDatabase; it.close() }
        val v10 = V8Schema.open(name, 10) { db, _, _ -> ForjaDatabase.MIGRATION_9_10.migrate(db) }
        v10.writableDatabase.apply {
            execSQL("INSERT INTO activities (startAt, endAt, distanceM, durationS, kcal, polyline, type) VALUES (1000, 2000, 3200.0, 960, 198, '44.4,26.1;44.41,26.11', 'run')")
            execSQL("INSERT INTO focus_captures (session, pkg, label, at, file) VALUES (1, 'com.instagram.android', 'Instagram', 1500, '/f/1.jpg')")
        }
        v10.close()
    }

    private fun migrateTo11(name: String) = V8Schema.open(name, 11) { db, from, to ->
        assertEquals(10, from)
        assertEquals(11, to)
        ForjaDatabase.MIGRATION_10_11.migrate(db)
    }

    @Test fun activityMediaSchemaAndIndexMatchEntity() {
        seedV10("m1011-schema.db")
        val db = migrateTo11("m1011-schema.db").writableDatabase

        val cls = ActivityMediaEntity::class.java
        val want = cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.associate { f ->
            f.name to when (f.type) {
                java.lang.Long.TYPE, java.lang.Integer.TYPE, java.lang.Boolean.TYPE,
                java.lang.Long::class.java, java.lang.Integer::class.java -> "INTEGER"
                java.lang.Double.TYPE, java.lang.Float.TYPE, java.lang.Double::class.java -> "REAL"
                String::class.java -> "TEXT"
                else -> "?" + f.type.name
            }
        }
        val got = V8Schema.columns(db, "activity_media")
        assertEquals(want.keys.sorted(), got.keys.sorted())
        for ((col, type) in want) assertEquals("activity_media.$col type", type, got.getValue(col).first)
        for (f in cls.declaredFields.filter { !Modifier.isStatic(it.modifiers) && it.type.isPrimitive }) {
            assertTrue("activity_media.${f.name} NOT NULL", got.getValue(f.name).second)
        }
        assertEquals("lat nullable", false, got.getValue("lat").second)
        assertEquals("lng nullable", false, got.getValue("lng").second)

        val indexes = mutableListOf<String>()
        db.query("PRAGMA index_list(`activity_media`)").use { c ->
            val idx = c.getColumnIndexOrThrow("name")
            while (c.moveToNext()) indexes += c.getString(idx)
        }
        assertTrue("index_activity_media_activityId missing: $indexes", "index_activity_media_activityId" in indexes)
    }

    @Test fun roomOpensMigratedV11AndQueriesRunMedia() = runBlocking {
        val name = "m1011-room.db"
        seedV10(name)
        assertEquals(10, ForjaDatabase.MIGRATION_10_11.startVersion)
        assertEquals(11, ForjaDatabase.MIGRATION_10_11.endVersion)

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
            assertTrue(roomDb.openHelper.writableDatabase.version >= 11)
            val activities = roomDb.activityDao().all().first()
            assertEquals(1, activities.size)
            val aid = activities.first().id

            val mediaDao = roomDb.activityMediaDao()
            mediaDao.insertAll(
                listOf(
                    ActivityMediaEntity(activityId = aid, kind = "photo", camera = "back", at = 1200L, file = "/m/p1.jpg", distanceM = 450.0, lat = 44.4, lng = 26.1),
                    ActivityMediaEntity(activityId = aid, kind = "video", camera = "front", at = 1600L, file = "/m/v1.mp4", thumb = "/m/v1_th.jpg", durationS = 5, distanceM = 1200.0)
                )
            )
            val list = mediaDao.observeForActivity(aid).first()
            assertEquals(2, list.size)
            assertEquals(listOf("photo", "video"), list.map { it.kind })
            assertEquals(listOf("back", "front"), list.map { it.camera })
            val counts = mediaDao.countsByActivity().first().associate { it.activityId to it.cnt }
            assertEquals(2, counts[aid])
        } finally {
            roomDb.close()
        }
    }
}
