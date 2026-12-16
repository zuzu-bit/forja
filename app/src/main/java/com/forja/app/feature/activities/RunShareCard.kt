package com.forja.app.feature.activities

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.forja.app.core.data.db.ActivityEntity
import com.forja.app.core.data.db.ActivityMediaEntity
import com.forja.app.core.designsystem.Accent
import com.forja.app.core.designsystem.Accent2
import com.forja.app.core.designsystem.BodySmall
import com.forja.app.core.designsystem.BodyStrong
import com.forja.app.core.designsystem.ChipShape
import com.forja.app.core.designsystem.OnAccent
import com.forja.app.core.designsystem.Radii
import com.forja.app.core.designsystem.SheetShape
import com.forja.app.core.designsystem.StrokeCardStrong
import com.forja.app.core.designsystem.Surface1
import com.forja.app.core.designsystem.Surface2
import com.forja.app.core.designsystem.TextDim
import com.forja.app.core.designsystem.TextSecondary
import com.forja.app.core.designsystem.TitleModule
import com.forja.app.core.designsystem.components.PrimaryButton
import com.forja.app.core.designsystem.components.pressable
import com.forja.app.core.designsystem.monoLabel
import com.forja.app.core.map.MapGeo
import com.forja.app.core.util.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.max

/**
 * Generator de carduri și stickere transparente (stil Strava) pentru distribuirea unei alergări / ture.
 */
object RunShareRenderer {
    enum class Style { POSTER, STICKER }

    data class Pt(val x: Float, val y: Float)

    /** Proiectează punctele GPS (lat, lng) în dreptunghiul țintă păstrând proporțiile reale (cu corecție cos(lat)). */
    fun normalizeRoute(
        points: List<Pair<Double, Double>>,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ): List<Pt> {
        if (points.size < 2) return emptyList()
        val avgLatRad = Math.toRadians(points.map { it.first }.average())
        val cosLat = cos(avgLatRad).coerceAtLeast(0.15)
        val xs = points.map { it.second * cosLat }
        val ys = points.map { -it.first } // nordul în sus
        val minX = xs.min()
        val maxX = xs.max()
        val minY = ys.min()
        val maxY = ys.max()
        val spanX = max(maxX - minX, 1e-6)
        val spanY = max(maxY - minY, 1e-6)
        val w = (right - left).coerceAtLeast(1f)
        val h = (bottom - top).coerceAtLeast(1f)
        val scale = minOf(w / spanX.toFloat(), h / spanY.toFloat())
        val drawW = spanX.toFloat() * scale
        val drawH = spanY.toFloat() * scale
        val ox = left + (w - drawW) / 2f
        val oy = top + (h - drawH) / 2f
        return List(points.size) { i ->
            Pt(
                x = ox + ((xs[i] - minX).toFloat() * scale),
                y = oy + ((ys[i] - minY).toFloat() * scale)
            )
        }
    }

    /** Construiește bitmap-ul final: Card complet 9:16 (1080×1920) sau Sticker transparent (1080×1080). */
    fun render(activity: ActivityEntity, style: Style, backgroundImagePath: String?): Bitmap {
        val points = MapGeo.parsePolyline(activity.polyline)
        val isPoster = style == Style.POSTER
        val w = 1080
        val h = if (isPoster) 1920 else 1080
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        if (isPoster) {
            drawPosterBackground(c, w, h, backgroundImagePath)
        } else {
            c.drawColor(AColor.TRANSPARENT)
        }

        val dateStr = Instant.ofEpochMilli(activity.startAt)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("d MMM · HH:mm"))
            .uppercase()

        val paceOrSpeedLabel = if (activity.type == "ride") "VITEZĂ" else "RITM"
        val paceOrSpeedValue = if (activity.type == "ride") {
            val kmh = if (activity.durationS > 0) activity.distanceM / activity.durationS * 3.6 else 0.0
            "${Fmt.km(kmh * 1000, 1)} km/h"
        } else {
            "${Fmt.pace(if (activity.distanceM >= 50) (activity.durationS / (activity.distanceM / 1000.0)).toLong() else 0)} /km"
        }

        // Traseul GPS
        val routeTop = if (isPoster) 360f else 130f
        val routeBottom = if (isPoster) 1220f else 640f
        val routePts = normalizeRoute(points, 150f, routeTop, w - 150f, routeBottom)
        if (routePts.size >= 2) {
            val path = Path().apply {
                moveTo(routePts.first().x, routePts.first().y)
                for (i in 1 until routePts.size) lineTo(routePts[i].x, routePts[i].y)
            }
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 28f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = AColor.argb(if (isPoster) 90 else 110, 255, 179, 92)
            }
            val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = 11f
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = AColor.rgb(255, 179, 92)
            }
            c.drawPath(path, glowPaint)
            c.drawPath(path, linePaint)

            // Start (verde) și finish (amber)
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
            dotPaint.color = AColor.rgb(47, 190, 113)
            c.drawCircle(routePts.first().x, routePts.first().y, 16f, dotPaint)
            dotPaint.color = AColor.rgb(255, 179, 92)
            c.drawCircle(routePts.last().x, routePts.last().y, 16f, dotPaint)
        }

        val shadowColor = AColor.argb(190, 0, 0, 0)
        val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AColor.rgb(164, 196, 134)
            textSize = 34f
            letterSpacing = 0.18f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setShadowLayer(8f, 0f, 3f, shadowColor)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AColor.WHITE
            textSize = if (isPoster) 84f else 64f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(12f, 0f, 4f, shadowColor)
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AColor.argb(210, 235, 235, 235)
            textSize = 28f
            letterSpacing = 0.14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setShadowLayer(8f, 0f, 3f, shadowColor)
        }
        val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AColor.WHITE
            textSize = if (isPoster) 104f else 84f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(12f, 0f, 4f, shadowColor)
        }
        val smallNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AColor.WHITE
            textSize = if (isPoster) 64f else 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(10f, 0f, 3f, shadowColor)
        }

        if (isPoster) {
            c.drawText("FORJA · ${sportLabel(activity.type).uppercase()}", 84f, 165f, stampPaint)
            c.drawText(dateStr, 84f, 215f, labelPaint)

            val baseY = 1440f
            c.drawText("DISTANȚĂ", 84f, baseY - 108f, labelPaint)
            c.drawText("${Fmt.km(activity.distanceM, 2)} km", 84f, baseY, numPaint)

            val row2Y = 1650f
            c.drawText("TIMP", 84f, row2Y - 72f, labelPaint)
            c.drawText(Fmt.durationMs(activity.durationS), 84f, row2Y, smallNumPaint)

            c.drawText(paceOrSpeedLabel, 430f, row2Y - 72f, labelPaint)
            c.drawText(paceOrSpeedValue, 430f, row2Y, smallNumPaint)

            c.drawText("KCAL", 810f, row2Y - 72f, labelPaint)
            c.drawText("${activity.kcal}", 810f, row2Y, smallNumPaint)

            val brandPaint = Paint(stampPaint).apply { color = AColor.argb(170, 244, 242, 238); textSize = 26f }
            c.drawText("FORJA · TEREN", 84f, 1815f, brandPaint)
        } else {
            // Sticker transparent (stil Strava Stat Sticker)
            val yTop = 760f
            c.drawText("DISTANȚĂ", 84f, yTop - 88f, labelPaint)
            c.drawText("${Fmt.km(activity.distanceM, 2)} km", 84f, yTop, numPaint)

            val yRow2 = 930f
            c.drawText("TIMP", 84f, yRow2 - 60f, labelPaint)
            c.drawText(Fmt.durationMs(activity.durationS), 84f, yRow2, smallNumPaint)

            c.drawText(paceOrSpeedLabel, 440f, yRow2 - 60f, labelPaint)
            c.drawText(paceOrSpeedValue, 440f, yRow2, smallNumPaint)

            val brandPaint = Paint(stampPaint).apply { textSize = 28f; color = AColor.argb(230, 255, 179, 92) }
            c.drawText("FORJA · ${sportLabel(activity.type).uppercase()}", 84f, 1020f, brandPaint)
        }

        return bmp
    }

    private fun drawPosterBackground(c: Canvas, w: Int, h: Int, imagePath: String?) {
        val bgBmp = imagePath?.let { path ->
            val f = File(path)
            if (f.exists()) try { BitmapFactory.decodeFile(f.absolutePath) } catch (_: Exception) { null } else null
        }
        if (bgBmp != null) {
            // Center-crop pe 1080×1920
            val scale = max(w.toFloat() / bgBmp.width, h.toFloat() / bgBmp.height)
            val sw = (w / scale).toInt().coerceAtMost(bgBmp.width)
            val sh = (h / scale).toInt().coerceAtMost(bgBmp.height)
            val sx = ((bgBmp.width - sw) / 2).coerceAtLeast(0)
            val sy = ((bgBmp.height - sh) / 2).coerceAtLeast(0)
            c.drawBitmap(bgBmp, Rect(sx, sy, sx + sw, sy + sh), RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            bgBmp.recycle()

            // Voal cinematic sus și jos ca cifrele să fie 100% lizibile
            val scrim = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    intArrayOf(AColor.argb(175, 10, 10, 11), AColor.argb(75, 10, 10, 11), AColor.argb(225, 10, 10, 11)),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), scrim)
        } else {
            val bg = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    intArrayOf(AColor.rgb(20, 27, 17), AColor.rgb(12, 13, 14), AColor.rgb(10, 10, 11)),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)
            // Linii fine de grilă topografică
            val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = AColor.argb(18, 111, 133, 90)
                strokeWidth = 2f
            }
            for (x in 0..w step 120) c.drawLine(x.toFloat(), 0f, x.toFloat(), h.toFloat(), gridPaint)
            for (y in 0..h step 120) c.drawLine(0f, y.toFloat(), w.toFloat(), y.toFloat(), gridPaint)
        }
    }

    /** Salvează PNG-ul în `cacheDir/shares/` și deschide Share Sheet-ul Android (Instagram, WhatsApp etc.). */
    fun sharePng(context: Context, bmp: Bitmap, style: Style): Boolean = try {
        val dir = File(context.cacheDir, "shares").apply { mkdirs() }
        // Curăță fișierele vechi de share (> 5)
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(5)?.forEach { it.delete() }
        val prefix = if (style == Style.STICKER) "forja_sticker" else "forja_run"
        val outFile = File(dir, "${prefix}_${System.currentTimeMillis()}.png")
        FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Distribuie tura FORJA"))
        true
    } catch (_: Exception) {
        false
    }
}

/** Foaia de Share stil Strava: Card complet (cu poza aleasă de tine) sau Sticker transparent peste orice Story. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RunShareSheet(
    activity: ActivityEntity,
    media: List<ActivityMediaEntity>,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val candidates = remember(media) {
        media.mapNotNull { m ->
            val p = if (m.kind == "video" && m.thumb.isNotBlank()) m.thumb else if (m.kind == "photo") m.file else ""
            if (p.isNotBlank() && File(p).exists()) p else null
        }
    }
    var style by remember { mutableStateOf(RunShareRenderer.Style.POSTER) }
    var bgPath by remember(candidates) { mutableStateOf(candidates.firstOrNull()) }
    var previewBmp by remember { mutableStateOf<Bitmap?>(null) }
    var sharing by remember { mutableStateOf(false) }

    LaunchedEffect(activity.id, style, bgPath) {
        val bmp = withContext(Dispatchers.Default) {
            RunShareRenderer.render(activity, style, if (style == RunShareRenderer.Style.POSTER) bgPath else null)
        }
        previewBmp = bmp
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Surface1,
        shape = SheetShape
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Distribuie tura", style = TitleModule.copy(fontSize = 21.sp), modifier = Modifier.align(Alignment.Start))
            Spacer(Modifier.height(3.dp))
            Text(
                if (style == RunShareRenderer.Style.STICKER) "PNG cu fundal transparent — lipește-l direct peste orice poză în Stories."
                else "Card 9:16 gata de Instagram Stories sau WhatsApp.",
                style = BodySmall.copy(color = TextSecondary),
                modifier = Modifier.align(Alignment.Start)
            )
            Spacer(Modifier.height(12.dp))

            // Selector Card vs Sticker transparent
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShareStyleTab("Card Story", style == RunShareRenderer.Style.POSTER, Modifier.weight(1f)) {
                    style = RunShareRenderer.Style.POSTER
                }
                ShareStyleTab("Sticker transparent", style == RunShareRenderer.Style.STICKER, Modifier.weight(1f)) {
                    style = RunShareRenderer.Style.STICKER
                }
            }

            Spacer(Modifier.height(14.dp))

            // Previzualizare live (cu tablă de șah discretă în spatele stickerului transparent)
            val isSticker = style == RunShareRenderer.Style.STICKER
            Box(
                modifier = Modifier
                    .height(270.dp)
                    .aspectRatio(if (isSticker) 1f else 9f / 16f)
                    .clip(RoundedCornerShape(Radii.card))
                    .border(1.dp, StrokeCardStrong, RoundedCornerShape(Radii.card))
            ) {
                if (isSticker) {
                    CheckerboardBg(Modifier.fillMaxSize())
                }
                previewBmp?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Previzualizare distribuire",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            // Selector fundal pentru Card Story
            if (!isSticker && candidates.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(ChipShape)
                            .background(Surface2)
                            .border(2.dp, if (bgPath == null) Accent2 else StrokeCardStrong, ChipShape)
                            .pressable({ bgPath = null }),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Fără", style = monoLabel(8, 0.08f).copy(color = if (bgPath == null) Accent2 else TextDim))
                    }
                    candidates.forEach { path ->
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(ChipShape)
                                .border(2.dp, if (bgPath == path) Accent2 else StrokeCardStrong, ChipShape)
                                .pressable({ bgPath = path })
                        ) {
                            AsyncImage(
                                model = File(path),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                text = if (sharing) "Se pregătește…" else if (isSticker) "Distribuie stickerul PNG" else "Distribuie cardul",
                enabled = !sharing && previewBmp != null,
                onClick = {
                    val bmp = previewBmp ?: return@PrimaryButton
                    sharing = true
                    scope.launch {
                        withContext(Dispatchers.IO) { RunShareRenderer.sharePng(context, bmp, style) }
                        sharing = false
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ShareStyleTab(label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(ChipShape)
            .background(if (active) Accent else Surface2)
            .border(1.dp, if (active) Accent2 else StrokeCardStrong, ChipShape)
            .pressable(onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = BodyStrong.copy(fontSize = 13.sp, color = if (active) OnAccent else TextSecondary))
    }
}

@Composable
private fun CheckerboardBg(modifier: Modifier = Modifier) {
    ComposeCanvas(modifier) {
        val cell = 16.dp.toPx()
        val cols = (size.width / cell).toInt() + 1
        val rows = (size.height / cell).toInt() + 1
        for (r in 0 until rows) {
            for (col in 0 until cols) {
                val dark = (r + col) % 2 == 0
                drawRect(
                    color = if (dark) Color(0xFF1E1E22) else Color(0xFF2B2B31),
                    topLeft = Offset(col * cell, r * cell),
                    size = Size(cell, cell)
                )
            }
        }
    }
}
