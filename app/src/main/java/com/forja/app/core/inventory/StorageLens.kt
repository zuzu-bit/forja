package com.forja.app.core.inventory

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Telemetrie instantă (< 150 ms) din MediaStore pentru Space Lens Sunburst & Bubbles pe ecranul principal Inventar și
 * pentru mini-inelul din FocusScreen. Nu decodează pixeli: citește doar coloanele indexate și coliziunile de mărime.
 */
data class StorageSlice(
    val id: String,
    val name: String,
    val bytes: Long,
    val count: Int,
    val pct: Int,
    val note: String,
    val reclaimable: Boolean = false
)

data class StorageSnapshot(
    val totalBytes: Long = 0L,
    val totalCount: Int = 0,
    val reclaimableBytes: Long = 0L,
    val reclaimableCount: Int = 0,
    val docCount: Int = 0,
    val slices: List<StorageSlice> = emptyList()
)

object StorageLens {

    suspend fun snapshot(context: Context, docCountHint: Int = 0, docBytesHint: Long = 0L): StorageSnapshot = withContext(Dispatchers.IO) {
        if (!MediaAccess.canRead(context)) {
            return@withContext emptySnapshot(docCountHint, docBytesHint)
        }
        val cr = context.contentResolver
        val collection = MediaQuery.collection()
        val cols = mutableListOf(
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DISPLAY_NAME
        )
        if (Build.VERSION.SDK_INT >= 29) cols += MediaStore.MediaColumns.RELATIVE_PATH

        var selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val args = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        if (Build.VERSION.SDK_INT >= 30) {
            selection += " AND ${MediaStore.MediaColumns.IS_TRASHED} = 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        }

        var camBytes = 0L; var camCount = 0
        var vidBytes = 0L; var vidCount = 0; var bigVids = 0
        var chatBytes = 0L; var chatCount = 0
        var scrBytes = 0L; var scrCount = 0
        var oldScrBytes = 0L; var oldScrCount = 0
        var dupEstBytes = 0L; var dupEstCount = 0
        val seenSizes = HashSet<Long>(4096)
        val now = System.currentTimeMillis()

        try {
            cr.query(collection, cols.toTypedArray(), selection, args, null)?.use { c ->
                val szC = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val mmC = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val bnC = c.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val dtC = c.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val daC = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val nmC = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val rpC = if (Build.VERSION.SDK_INT >= 29) c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) else -1

                var row = 0
                while (c.moveToNext()) {
                    if ((++row and 511) == 0) currentCoroutineContext().ensureActive()
                    val sz = if (szC >= 0 && !c.isNull(szC)) c.getLong(szC).coerceAtLeast(0L) else 0L
                    val mime = (if (mmC >= 0) c.getString(mmC) else null) ?: "image/*"
                    val bucket = (if (bnC >= 0) c.getString(bnC) else null) ?: ""
                    val name = (if (nmC >= 0) c.getString(nmC) else null) ?: ""
                    val rel = (if (rpC >= 0) c.getString(rpC) else null) ?: ""
                    val taken = if (dtC >= 0 && !c.isNull(dtC)) c.getLong(dtC) else 0L
                    val added = if (daC >= 0 && !c.isNull(daC)) c.getLong(daC) * 1000L else 0L
                    val ts = if (taken > 0) taken else added

                    val isVideo = mime.startsWith("video/")
                    val isSizeCollision = !isVideo && sz > 80_000L && !seenSizes.add(sz)
                    val isScreen = !isVideo && InvAssemble.looksLikeScreenshot(name, bucket, rel)
                    val isOldScreen = isScreen && ts > 0 && (now - ts) > InvRules.OLD_SCREENSHOT_MS
                    val lower = "$bucket $rel".lowercase(Locale.ROOT)
                    val isReceived = "whatsapp" in lower || "telegram" in lower || "messenger" in lower || "viber" in lower || "download" in lower

                    when {
                        isSizeCollision -> { dupEstBytes += sz; dupEstCount++ }
                        isOldScreen -> { oldScrBytes += sz; oldScrCount++; scrBytes += sz; scrCount++ }
                        isVideo -> { vidBytes += sz; vidCount++; if (sz > 100_000_000L) bigVids++ }
                        isScreen -> { scrBytes += sz; scrCount++ }
                        isReceived -> { chatBytes += sz; chatCount++ }
                        else -> { camBytes += sz; camCount++ }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { }

        val reclaimBytes = dupEstBytes + oldScrBytes
        val reclaimCount = dupEstCount + oldScrCount
        val keptScrBytes = (scrBytes - oldScrBytes).coerceAtLeast(0L)
        val keptScrCount = (scrCount - oldScrCount).coerceAtLeast(0)

        val rawSlices = buildList {
            if (camCount > 0) add(Triple("camera", "Cameră", Triple(camBytes, camCount, "Poze și albume personale")))
            if (vidCount > 0) add(Triple("video", "Video", Triple(vidBytes, vidCount, if (bigVids > 0) "$bigVids clipuri mari peste 100 MB" else "Clipuri video din galerie")))
            if (chatCount > 0) add(Triple("whatsapp", "Primite", Triple(chatBytes, chatCount, "WhatsApp, chat și descărcări")))
            if (keptScrCount > 0) add(Triple("screens", "Capturi", Triple(keptScrBytes, keptScrCount, "Capturi recente din ultimele 90 zile")))
            if (docCountHint > 0) add(Triple("docs", "Documente", Triple(max(docBytesHint, docCountHint * 350_000L), docCountHint, "PDF, acte și fișiere din dosar")))
            if (reclaimCount > 0) add(Triple("reclaim", "Eliberabil", Triple(reclaimBytes, reclaimCount, "$dupEstCount posibile dubluri · $oldScrCount capturi vechi")))
        }

        val sumBytes = max(1L, rawSlices.sumOf { it.third.first })
        val slices = rawSlices.map { (id, label, data) ->
            val (b, cnt, note) = data
            val pct = max(4, ((b.toDouble() / sumBytes) * 100.0).roundToInt())
            StorageSlice(id = id, name = label, bytes = b, count = cnt, pct = pct, note = note, reclaimable = id == "reclaim")
        }

        StorageSnapshot(
            totalBytes = camBytes + vidBytes + chatBytes + scrBytes + dupEstBytes + docBytesHint,
            totalCount = camCount + vidCount + chatCount + scrCount + dupEstCount + docCountHint,
            reclaimableBytes = reclaimBytes,
            reclaimableCount = reclaimCount,
            docCount = docCountHint,
            slices = slices
        )
    }

    private fun emptySnapshot(docCount: Int, docBytes: Long): StorageSnapshot {
        val slices = if (docCount > 0) listOf(
            StorageSlice("docs", "Documente", max(docBytes, docCount * 350_000L), docCount, 100, "Fișiere găsite în dosar")
        ) else emptyList()
        return StorageSnapshot(docBytes, docCount, 0L, 0, docCount, slices)
    }
}
