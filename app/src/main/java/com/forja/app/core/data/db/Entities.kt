package com.forja.app.core.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "exercises")
data class ExerciseEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val sets: Int,
    val reps: Int,
    val load: String,        // „62,5" · „corp" · „2×14"
    val loadLabel: String,   // „KG" · „SARCINĂ"
    val videoFront: String,
    val videoSide: String,
    val thumb: String
)

@Entity(tableName = "plans")
data class PlanEntity(
    @PrimaryKey val id: Int,
    val name: String,
    val meta: String,        // „FORȚĂ · 45 MIN · SALĂ"
    val cover: String,
    val position: Int
)

@Entity(tableName = "plan_exercises", primaryKeys = ["planId", "position"])
data class PlanExerciseEntity(
    val planId: Int,
    val position: Int,
    val exerciseId: Int
)

@Entity(tableName = "workout_sessions")
data class WorkoutSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val planId: Int,
    val planName: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val totalSets: Int = 0,
    /** v9: id stabil pentru site (UUID), în locul lui w{id}; null până îl dă pachetul C. */
    val cloudId: String? = null,
    /** v9: contul Firebase al cui e rândul (Journals.claim); null = încă neatribuit. */
    val ownerUid: String? = null
)

@Entity(tableName = "set_logs")
data class SetLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val exerciseId: Int,
    val exerciseName: String,
    val setNo: Int,
    val reps: Int,
    val load: String,
    val at: Long
)

@Entity(tableName = "meals")
data class MealEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epochDay: Long,      // ziua locală
    val mealType: Int,       // 0 mic dejun · 1 prânz · 2 cină · 3 gustare
    val name: String,
    val kcal: Int,
    val protein: Int,
    val carbs: Int,
    val fat: Int,
    val grams: Int,
    val source: String,      // „EXACT · COD DE BARE" · „ESTIMAT" · „MANUAL"
    val confidence: String,  // „ridicată" · „medie" · „—"
    val at: Long,
    val confirmed: Boolean = true,
    val barcode: String? = null,
    val photoPath: String? = null,   // miniatura mesei, salvată în aplicație
    /** v9: ce a găsit analiza (JSON: componente[], scor, sfat, model); null la mesele manuale sau mai vechi. */
    val details: String? = null,
    /** v9: id stabil pentru site (UUID), în locul lui m{id}. */
    val cloudId: String? = null,
    /** v9: contul Firebase al cui e rândul (Journals.claim). */
    val ownerUid: String? = null
)

@Entity(tableName = "sleep_sessions")
data class SleepSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startAt: Long,
    val endAt: Long? = null,
    val movements: Int = 0,
    val score: Int = 0,
    val deepMin: Int = 0,
    val lightMin: Int = 0,
    val remMin: Int = 0,
    val phases: String = "", // hipnogramă: „startMin,endMin,tip;…" (deep|light|rem|awake)
    val summary: String = "",        // rezumatul de dimineață (AI, două propoziții)
    val recordedUntil: Long = 0L,    // înregistrarea completă e disponibilă până la…
    /** v9: contul Firebase al cui e noaptea (Journals.claim). */
    val ownerUid: String? = null
)

/** Eveniment de somn detectat local: sforăit / vorbit / sunet / mișcare, cu clip de 5s. */
@Entity(tableName = "sleep_events")
data class SleepEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val type: String,        // snore · talk · sound · move
    val at: Long,
    val durationS: Int,
    val intensity: Int,      // 1 Redus · 2 Moderat · 3 Puternic
    val clipPath: String? = null,
    val transcript: String? = null   // ce a auzit Whisper, dacă a fost vorbire
)

@Entity(tableName = "activities")
data class ActivityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startAt: Long,
    val endAt: Long,
    val distanceM: Double,
    val durationS: Long,
    val kcal: Int,
    val polyline: String,    // „lat,lng;lat,lng;…"
    val type: String = "run", // run · walk · ride
    /** v9: id stabil pentru site (UUID), în locul lui a{id}. */
    val cloudId: String? = null,
    /** v9: contul Firebase al cui e tura (Journals.claim). */
    val ownerUid: String? = null
)

@Entity(tableName = "focus_rules")
data class FocusRuleEntity(
    @PrimaryKey val packageName: String,
    val label: String,
    val untilHour: Int,      // blocat până la ora HH:MM azi
    val untilMinute: Int,
    val enabled: Boolean = true
)

// ── Explorare (v4.0): zonele deblocate la plimbare și locurile unde ai STAT ──

/** O celulă de ~150 m (grilă Web-Mercator) prin care ai trecut. id = "x_y". */
@Entity(tableName = "explore_cells")
data class ExploreCellEntity(
    @PrimaryKey val id: String,
    val minLat: Double,
    val minLng: Double,
    val maxLat: Double,
    val maxLng: Double,
    val firstAt: Long,
    val lastAt: Long,
    val visits: Int = 1,
    /** Cum ai cucerit-o prima dată: walk · run · ride (după viteza medie). Din mașină nu se cucerește. */
    val mode: String = "walk"
)

/** Un loc = ai stat ≥ prag (implicit 5 h). Nume, stele, notă; recomandat prietenilor → places/{remoteId}. */
@Entity(tableName = "places")
data class PlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val lat: Double,
    val lng: Double,
    val firstAt: Long,
    val lastAt: Long,
    val stayMs: Long,
    val name: String = "",
    val stars: Int = 0,
    val note: String = "",
    val recommended: Boolean = false,
    val remoteId: String? = null,
    val cellId: String = "",
    /** Ultima editare (nume/stele/notă) — câștigă cea mai nouă între telefon și site. */
    val updatedAt: Long = 0L,
    /** De câte ori ai fost aici (o ședere nouă la > 6 h de ultima = o vizită în plus). */
    val visits: Int = 1
)

// ── Mirror (v9): jurnalele noi pentru site; le umplu pachetele C și D ──

/** O sesiune de concentrare sau o pauză de detox, cu ce s-a blocat și de câte ori ai încercat să intri. */
@Entity(tableName = "focus_sessions")
data class FocusSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startAt: Long,
    val endAt: Long? = null,
    /** focus · detox */
    val kind: String = "focus",
    val plannedMin: Int = 0,
    /** JSON: pachetele blocate, ["com.instagram.android", …]. */
    val rules: String = "[]",
    /** Copacul a crescut (sesiune dusă la capăt) / s-a uscat (ieșire înainte). */
    val grown: Boolean = false,
    val withered: Boolean = false,
    /** JSON: încercări de deschidere pe pachet, {"com.instagram.android": 3}. */
    val blockHits: String = "{}",
    /** timer · user · system; null cât rulează. */
    val endedBy: String? = null,
    val cloudId: String? = null,
    val ownerUid: String? = null
)

/** O sesiune de respirație. */
@Entity(tableName = "breath_sessions")
data class BreathSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startAt: Long,
    val endAt: Long,
    /** Tiparul ales (ex. „4-7-8”, „box”). */
    val pattern: String = "",
    val cycles: Int = 0,
    val durationS: Int = 0,
    val completed: Boolean = false,
    val ownerUid: String? = null
)

/** Un joc terminat în ZID sau ASALT (GameStore păstrează progresul; aici e jurnalul, pentru site). */
@Entity(tableName = "game_plays")
data class GamePlayEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    /** zid · asalt */
    val game: String,
    val level: Int = 0,
    /** won · lost · quit */
    val outcome: String = "",
    val stars: Int = 0,
    val score: Int = 0,
    val durationS: Int = 0,
    val ownerUid: String? = null
)

/** Captură locală de ecran făcută când utilizatorul iese spre altă aplicație în timpul unei sesiuni Focus/Detox. */
@Entity(
    tableName = "focus_captures",
    indices = [Index(value = ["session"], name = "index_focus_captures_session")]
)
data class FocusCaptureEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val session: Long,
    val pkg: String,
    val label: String = "",
    val at: Long,
    val file: String
)

/** Poză sau clip video scurt capturat automat în timpul unei ture (alergare/mers/ciclism), strict local. */
@Entity(
    tableName = "activity_media",
    indices = [Index(value = ["activityId"], name = "index_activity_media_activityId")]
)
data class ActivityMediaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val activityId: Long,
    /** "photo" · "video" */
    val kind: String,
    /** "back" · "front" */
    val camera: String,
    val at: Long,
    val file: String,
    /** Miniatura JPEG pentru clipurile video (la poze e gol și se folosește `file`). */
    val thumb: String = "",
    val durationS: Int = 0,
    val distanceM: Double = 0.0,
    val lat: Double? = null,
    val lng: Double? = null
)

/**
 * Cache local de indexare media pentru Inventar v3: evită re-decodarea și re-hash-uirea pozelor neschimbate
 * (verificate după `dateModified` și `sizeBytes`), reducând rulările ulterioare la 1–3 secunde.
 */
@Entity(tableName = "media_index_cache")
data class MediaIndexCacheEntity(
    @PrimaryKey val mediaId: Long,
    val dateModified: Long,
    val sizeBytes: Long,
    val sha256: String? = null,
    val dHash: Long = 0L,
    val meanR: Double = 0.0,
    val meanG: Double = 0.0,
    val meanB: Double = 0.0,
    val centerBlurVar: Double = 0.0,
    val exposureScore: Double = 0.5,
    val contrast: Double = 0.0,
    val isScreenshot: Boolean = false,
    val semanticTag: String? = null,
    val updatedAt: Long = 0L
)

/** Jurnalul ultimei aplicări din Inventar v3, pentru Time-Machine Undo („Anulează tot”). */
@Entity(
    tableName = "inventory_undo_log",
    indices = [Index(value = ["runId"], name = "index_inventory_undo_log_runId")]
)
data class InventoryUndoLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: String,
    val appliedAt: Long,
    val itemId: String,
    val uri: String,
    val oldPath: String,
    val newPath: String,
    val wasTrashed: Boolean = false
)
