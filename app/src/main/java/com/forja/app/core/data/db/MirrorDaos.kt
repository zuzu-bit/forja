package com.forja.app.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

// Mirror (v9): DAO-urile tabelelor noi. Pachetul D scrie focus_sessions / breath_sessions, pachetul C game_plays.

@Dao
interface FocusSessionDao {
    @Insert suspend fun insert(s: FocusSessionEntity): Long
    @Update suspend fun update(s: FocusSessionEntity)
    @Query("SELECT * FROM focus_sessions WHERE id = :id") suspend fun byId(id: Long): FocusSessionEntity?
    @Query("SELECT * FROM focus_sessions WHERE startAt >= :since ORDER BY startAt DESC") fun since(since: Long): Flow<List<FocusSessionEntity>>
    @Query("SELECT * FROM focus_sessions WHERE startAt >= :from AND startAt < :to ORDER BY startAt") suspend fun between(from: Long, to: Long): List<FocusSessionEntity>
    @Query("SELECT * FROM focus_sessions WHERE endAt IS NOT NULL ORDER BY endAt DESC LIMIT 1") fun lastEnded(): Flow<FocusSessionEntity?>
}

@Dao
interface FocusCaptureDao {
    @Insert suspend fun insert(c: FocusCaptureEntity): Long
    @Query("SELECT * FROM focus_captures WHERE session = :sid ORDER BY at ASC") fun observeForSession(sid: Long): Flow<List<FocusCaptureEntity>>
    @Query("SELECT * FROM focus_captures WHERE session = :sid ORDER BY at ASC") suspend fun forSession(sid: Long): List<FocusCaptureEntity>
    @Query("SELECT COUNT(*) FROM focus_captures WHERE session = :sid") suspend fun countForSession(sid: Long): Int
    @Query("SELECT DISTINCT session FROM focus_captures ORDER BY session DESC LIMIT :keep") suspend fun recentSessionIds(keep: Int): List<Long>
    @Query("DELETE FROM focus_captures WHERE session NOT IN (SELECT DISTINCT session FROM focus_captures ORDER BY session DESC LIMIT :keep)") suspend fun pruneKeepSessions(keep: Int)
}

data class ActivityMediaCount(val activityId: Long, val cnt: Int)

@Dao
interface ActivityMediaDao {
    @Insert suspend fun insert(item: ActivityMediaEntity): Long
    @Insert suspend fun insertAll(items: List<ActivityMediaEntity>)
    @Query("DELETE FROM activity_media WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT * FROM activity_media WHERE activityId = :activityId ORDER BY at ASC") fun observeForActivity(activityId: Long): Flow<List<ActivityMediaEntity>>
    @Query("SELECT * FROM activity_media WHERE activityId = :activityId ORDER BY at ASC") suspend fun forActivity(activityId: Long): List<ActivityMediaEntity>
    @Query("SELECT activityId, COUNT(*) AS cnt FROM activity_media GROUP BY activityId") fun countsByActivity(): Flow<List<ActivityMediaCount>>
    @Query("SELECT DISTINCT activityId FROM activity_media ORDER BY activityId DESC LIMIT :keep") suspend fun recentActivityIds(keep: Int): List<Long>
    @Query("DELETE FROM activity_media WHERE activityId NOT IN (SELECT DISTINCT activityId FROM activity_media ORDER BY activityId DESC LIMIT :keep)") suspend fun pruneKeepActivities(keep: Int)
}

@Dao
interface BreathSessionDao {
    @Insert suspend fun insert(s: BreathSessionEntity): Long
    @Query("SELECT * FROM breath_sessions WHERE startAt >= :since ORDER BY startAt DESC") fun since(since: Long): Flow<List<BreathSessionEntity>>
    @Query("SELECT * FROM breath_sessions WHERE startAt >= :from AND startAt < :to ORDER BY startAt") suspend fun between(from: Long, to: Long): List<BreathSessionEntity>
}

@Dao
interface GamePlayDao {
    @Insert suspend fun insert(p: GamePlayEntity): Long
    @Query("SELECT * FROM game_plays WHERE game = :game ORDER BY at DESC LIMIT :limit") suspend fun recent(game: String, limit: Int): List<GamePlayEntity>
    @Query("SELECT * FROM game_plays WHERE at >= :since ORDER BY at DESC") fun since(since: Long): Flow<List<GamePlayEntity>>
    /** Păstrează ultimele `keep` jocuri (jurnalul nu crește la nesfârșit). */
    @Query("DELETE FROM game_plays WHERE id NOT IN (SELECT id FROM game_plays ORDER BY at DESC LIMIT :keep)") suspend fun trim(keep: Int)
}

@Dao
interface MediaIndexCacheDao {
    @Query("SELECT * FROM media_index_cache WHERE mediaId IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<MediaIndexCacheEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<MediaIndexCacheEntity>)

    @Query("UPDATE media_index_cache SET semanticTag = :tag, updatedAt = :at WHERE mediaId = :mediaId")
    suspend fun updateSemanticTag(mediaId: Long, tag: String, at: Long)

    @Query("DELETE FROM media_index_cache WHERE mediaId NOT IN (SELECT mediaId FROM media_index_cache ORDER BY updatedAt DESC LIMIT :keep)")
    suspend fun pruneKeep(keep: Int)
}

@Dao
interface InventoryUndoDao {
    @Insert
    suspend fun insertAll(items: List<InventoryUndoLogEntity>)

    @Query("SELECT runId FROM inventory_undo_log ORDER BY id DESC LIMIT 1")
    suspend fun latestRunId(): String?

    @Query("SELECT runId FROM inventory_undo_log ORDER BY id DESC LIMIT 1")
    fun observeLatestRunId(): Flow<String?>

    @Query("SELECT * FROM inventory_undo_log WHERE runId = :runId ORDER BY id ASC")
    suspend fun forRun(runId: String): List<InventoryUndoLogEntity>

    @Query("DELETE FROM inventory_undo_log WHERE runId = :runId")
    suspend fun deleteRun(runId: String)

    @Query("DELETE FROM inventory_undo_log WHERE runId NOT IN (SELECT DISTINCT runId FROM inventory_undo_log ORDER BY id DESC LIMIT :keep)")
    suspend fun pruneKeepRuns(keep: Int)
}
