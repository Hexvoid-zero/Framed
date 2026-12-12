package app.framed.camera.finishing

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.framed.camera.model.BorderStyle
import app.framed.camera.model.DateStampStyle
import app.framed.camera.model.EditRecipe
import app.framed.camera.model.PhotoExifMetadata
import app.framed.camera.presets.FilmLookCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random
import kotlin.math.roundToInt

/**
 * Stage 4 high-resolution Canvas print border, EXIF Specs typography,
 * 35mm sprocket Negative border, archival cotton Paper texture, and retro quartz Date Stamp.
 */
object PrintBorderComposer {

    fun formatDateStamp(epochMs: Long, style: DateStampStyle): String {
        val date = Date(epochMs)
        return when (style) {
            DateStampStyle.QUARTZ_CLASSIC -> SimpleDateFormat("''yy MM dd", Locale.US).format(date)
            DateStampStyle.ISO_DOT -> SimpleDateFormat("yyyy.MM.dd", Locale.US).format(date)
            DateStampStyle.MINIMAL_SHORT -> SimpleDateFormat("MMM dd ''yy", Locale.US).format(date).uppercase(Locale.US)
        }
    }

    fun composeFinishedPrint(
        developedPhoto: Bitmap,
        recipe: EditRecipe,
        exif: PhotoExifMetadata,
    ): Bitmap = compose(developedPhoto.width, developedPhoto.height, recipe, exif) { canvas, _, _ ->
        canvas.drawBitmap(developedPhoto, 0f, 0f, null)
    }

    /** Draw directly into the final print so 8K never needs a second full-size copy. */
    fun compose(
        imgW: Int, imgH: Int, recipe: EditRecipe, exif: PhotoExifMetadata,
        targetEdge: Int? = null,
        drawPhoto: (Canvas, Int, Int) -> Unit,
    ): Bitmap {
        val style = recipe.finish.borderStyle
        val preset = FilmLookCatalog.byId(recipe.filmLookId)
        val unit = minOf(imgW, imgH).toFloat()
        val sidePad: Int
        val topPad: Int
        val bottomPad: Int

        when (style) {
            BorderStyle.WHITE -> {
                sidePad = (unit * 0.06f).toInt().coerceAtLeast(16)
                topPad = sidePad
                bottomPad = (unit * 0.11f).toInt().coerceAtLeast(28)
            }
            BorderStyle.PAPER -> {
                sidePad = (unit * 0.075f).toInt().coerceAtLeast(20)
                topPad = sidePad
                bottomPad = (unit * 0.13f).toInt().coerceAtLeast(36)
            }
            BorderStyle.BLACK -> {
                sidePad = (unit * 0.065f).toInt().coerceAtLeast(18)
                topPad = sidePad
                bottomPad = (unit * 0.10f).toInt().coerceAtLeast(28)
            }
            BorderStyle.NEGATIVE -> {
                sidePad = (unit * 0.045f).toInt().coerceAtLeast(14)
                topPad = (unit * 0.145f).toInt().coerceAtLeast(48)
                bottomPad = (unit * 0.145f).toInt().coerceAtLeast(48)
            }
            BorderStyle.SPECS -> {
                sidePad = (unit * 0.065f).toInt().coerceAtLeast(20)
                topPad = sidePad
                bottomPad = (unit * 0.175f).toInt().coerceAtLeast(64)
            }
            BorderStyle.PLAIN -> {
                sidePad = 0; topPad = 0; bottomPad = 0
            }
        }

        val logicalW = imgW + sidePad * 2
        val logicalH = imgH + topPad + bottomPad
        val scale = targetEdge?.let { it.toFloat() / maxOf(logicalW, logicalH) } ?: 1f
        val outW = (logicalW * scale).roundToInt()
        val outH = (logicalH * scale).roundToInt()
        val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.save()
        canvas.scale(scale, scale)

        when (style) {
            BorderStyle.WHITE -> {
                canvas.drawColor(Color.rgb(250, 249, 246))
            }

            BorderStyle.PAPER -> {
                canvas.drawColor(Color.rgb(241, 235, 223))
                drawCottonPaperGrain(canvas, logicalW, logicalH)
                // Soft recessed print shadow
                val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(38, 35, 28, 18)
                }
                canvas.drawRect(
                    sidePad - 3f,
                    topPad - 2f,
                    (sidePad + imgW) + 3f,
                    (topPad + imgH) + 5f,
                    shadowPaint,
                )
            }

            BorderStyle.BLACK -> {
                canvas.drawColor(Color.rgb(14, 14, 16))
                val keyline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(95, 244, 242, 236)
                    this.style = Paint.Style.STROKE
                    strokeWidth = (unit * 0.0022f).coerceAtLeast(1.5f)
                }
                val gap = (unit * 0.008f).coerceAtLeast(4f)
                canvas.drawRect(
                    sidePad - gap,
                    topPad - gap,
                    sidePad + imgW + gap,
                    topPad + imgH + gap,
                    keyline,
                )
            }

            BorderStyle.NEGATIVE -> {
                canvas.drawColor(Color.rgb(16, 14, 13))
                // Subtle warm rebate emulsion glow
                val rebate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(40, 120, 72, 32)
                    this.style = Paint.Style.STROKE
                    strokeWidth = (unit * 0.004f).coerceAtLeast(2f)
                }
                canvas.drawRect(
                    sidePad.toFloat(),
                    topPad.toFloat(),
                    (sidePad + imgW).toFloat(),
                    (topPad + imgH).toFloat(),
                    rebate,
                )
                draw35mmSprocketsAndMarkings(
                    canvas = canvas,
                    outW = logicalW.toFloat(),
                    outH = logicalH.toFloat(),
                    topPad = topPad.toFloat(),
                    bottomPad = bottomPad.toFloat(),
                    filmCode = preset.code,
                )
            }

            BorderStyle.SPECS -> {
                canvas.drawColor(Color.WHITE)
                drawExifSpecsFooter(
                    canvas = canvas,
                    sidePad = sidePad.toFloat(),
                    footerTop = (topPad + imgH).toFloat(),
                    photoWidth = imgW.toFloat(),
                    bottomPad = bottomPad.toFloat(),
                    exif = exif,
                    filmName = preset.name.uppercase(Locale.US),
                )
            }

            BorderStyle.PLAIN -> Unit
        }

        canvas.restore()
        canvas.translate((sidePad * scale).roundToInt().toFloat(), (topPad * scale).roundToInt().toFloat())
        val width = (imgW * scale).roundToInt().coerceAtLeast(1)
        val height = (imgH * scale).roundToInt().coerceAtLeast(1)
        try {
            drawPhoto(canvas, width, height)
            if (recipe.finish.dateStampEnabled) {
                drawRetroDateStamp(canvas, width.toFloat(), height.toFloat(), exif.dateTakenEpochMs, recipe.finish.dateStampStyle)
            }
        } catch (e: Throwable) {
            output.recycle()
            throw e
        }
        return output
    }

    private fun drawRetroDateStamp(
        canvas: Canvas,
        width: Float,
        height: Float,
        epochMs: Long,
        style: DateStampStyle,
    ) {
        val text = formatDateStamp(epochMs, style)
        val unit = minOf(width, height)
        val textSize = (unit * 0.040f).coerceAtLeast(18f)
        val marginX = unit * 0.055f
        val marginY = unit * 0.055f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            this.textSize = textSize
            letterSpacing = 0.14f
            textAlign = Paint.Align.RIGHT
            color = Color.rgb(255, 114, 46)
            setShadowLayer(textSize * 0.38f, 0f, 0f, Color.argb(215, 255, 62, 14))
        }
        canvas.drawText(text, width - marginX, height - marginY, paint)
    }

    private fun drawCottonPaperGrain(canvas: Canvas, w: Int, h: Int) {
        val rng = Random(4219)
        val speckPaint = Paint()
        val count = ((w.toLong() * h.toLong()) / 2600L).coerceIn(400L, 4500L).toInt()
        for (i in 0 until count) {
            val x = rng.nextFloat() * w
            val y = rng.nextFloat() * h
            val dark = rng.nextBoolean()
            speckPaint.color = if (dark) Color.argb(14, 110, 96, 76) else Color.argb(22, 255, 252, 245)
            val r = rng.nextFloat() * 1.8f + 0.5f
            canvas.drawCircle(x, y, r, speckPaint)
        }
    }

    private fun draw35mmSprocketsAndMarkings(
        canvas: Canvas,
        outW: Float,
        outH: Float,
        topPad: Float,
        bottomPad: Float,
        filmCode: String,
    ) {
        val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(34, 32, 30)
            style = Paint.Style.FILL
        }
        val holeBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(65, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }

        val holeW = outW * 0.052f
        val holeH = topPad * 0.36f
        val cornerR = holeH * 0.22f
        val count = 8
        val step = outW / count

        val topY = topPad * 0.24f
        val botY = outH - bottomPad + bottomPad * 0.40f

        for (i in 0 until count) {
            val cx = step * (i + 0.5f)
            val rTop = RectF(cx - holeW * 0.5f, topY, cx + holeW * 0.5f, topY + holeH)
            canvas.drawRoundRect(rTop, cornerR, cornerR, holePaint)
            canvas.drawRoundRect(rTop, cornerR, cornerR, holeBorder)

            val rBot = RectF(cx - holeW * 0.5f, botY, cx + holeW * 0.5f, botY + holeH)
            canvas.drawRoundRect(rBot, cornerR, cornerR, holePaint)
            canvas.drawRoundRect(rBot, cornerR, cornerR, holeBorder)
        }

        val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = (topPad * 0.175f).coerceAtLeast(12f)
            color = Color.rgb(228, 160, 74)
            letterSpacing = 0.12f
        }
        canvas.drawText("FRAMED  $filmCode  SAFETY FILM", outW * 0.05f, topPad * 0.84f, edgePaint)
        edgePaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("36A  ▸", outW * 0.95f, outH - bottomPad + bottomPad * 0.26f, edgePaint)
    }

    private fun drawExifSpecsFooter(
        canvas: Canvas,
        sidePad: Float,
        footerTop: Float,
        photoWidth: Float,
        bottomPad: Float,
        exif: PhotoExifMetadata,
        filmName: String,
    ) {
        val centerX = sidePad + photoWidth * 0.5f
        val line1Y = footerTop + bottomPad * 0.46f
        val titleSize = (bottomPad * 0.19f).coerceAtLeast(15f)
        val subSize = (bottomPad * 0.135f).coerceAtLeast(11f)

        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textSize = titleSize
            color = Color.rgb(122, 122, 128)
        }
        val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = titleSize
            color = Color.rgb(20, 20, 22)
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textSize = subSize
            color = Color.rgb(138, 138, 144)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.04f
        }

        // Centered "Shot on [Device Model]  [Film]" matching the exact video Specs footer
        val prefix = "Shot on "
        val model = exif.cameraModel.ifBlank { "Android" }
        val suffix = "  $filmName"
        val wPrefix = mutedPaint.measureText(prefix)
        val wModel = boldPaint.measureText(model)
        val wSuffix = mutedPaint.measureText(suffix)
        var x = centerX - (wPrefix + wModel + wSuffix) * 0.5f

        canvas.drawText(prefix, x, line1Y, mutedPaint)
        x += wPrefix
        canvas.drawText(model, x, line1Y, boldPaint)
        x += wModel
        canvas.drawText(suffix, x, line1Y, mutedPaint)

        // Centered EXIF specs metadata line underneath
        val specsCompact = "${exif.formattedFocal()}   ${exif.formattedAperture()}   ${exif.formattedShutter()}   ${exif.formattedIso()}"
        canvas.drawText(specsCompact, centerX, line1Y + subSize * 1.65f, metaPaint)
    }

    /**
     * Saves the finished bitmap to MediaStore (`Pictures/Framed/`). 100% free, full-res, no watermark.
     */
    suspend fun saveToGallery(context: Context, bitmap: Bitmap): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val filename = "FRAMED_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Framed")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to create MediaStore entry")

            resolver.openOutputStream(uri)?.use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 98, out)) { "JPEG encoding failed" }
            } ?: error("Failed to open output stream")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        }
    }

    /**
     * Writes finished image into FileProvider cache and creates an Android Share / Instagram Intent.
     */
    suspend fun createShareIntent(
        context: Context,
        bitmap: Bitmap,
        preferInstagram: Boolean = false,
    ): Result<Intent> = withContext(Dispatchers.IO) {
        runCatching {
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val outFile = File(exportDir, "FRAMED_SHARE_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 98, out)) { "JPEG encoding failed" }
            }
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile,
            )
            val baseIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (preferInstagram) {
                baseIntent.setPackage("com.instagram.android")
                val canHandle = context.packageManager.resolveActivity(baseIntent, 0) != null
                if (canHandle) {
                    return@runCatching baseIntent
                } else {
                    baseIntent.setPackage(null)
                }
            }
            Intent.createChooser(baseIntent, "Share Framed Print")
        }
    }
}
