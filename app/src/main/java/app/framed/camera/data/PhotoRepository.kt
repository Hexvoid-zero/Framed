package app.framed.camera.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import app.framed.camera.model.AspectRatio
import app.framed.camera.model.BorderStyle
import app.framed.camera.model.EditRecipe
import app.framed.camera.model.FinishParams
import app.framed.camera.model.PhotoExifMetadata
import app.framed.camera.model.PhotoSize
import app.framed.camera.editing.AiProGradeEngine
import app.framed.camera.presets.FilmLookCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID

data class PhotoProject(
    val id: String,
    val createdAtEpochMs: Long,
    val originalPath: String,
    val rawDngPath: String?,
    val thumbnailPath: String,
    val exif: PhotoExifMetadata,
    val recipe: EditRecipe,
    val isEdited: Boolean,
    val isImported: Boolean,
)

class PhotoRepository(
    private val context: Context,
    private val dao: PhotoProjectDao,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val originalsDir: File by lazy {
        File(context.filesDir, "originals").apply { mkdirs() }
    }

    private val thumbsDir: File by lazy {
        File(context.filesDir, "thumbs").apply { mkdirs() }
    }

    fun observeProjects(): Flow<List<PhotoProject>> =
        dao.observeAll().map { list -> list.mapNotNull { runCatching { it.toDomain() }.getOrNull() } }

    suspend fun getProject(id: String): PhotoProject? = withContext(Dispatchers.IO) {
        dao.getById(id)?.toDomain()
    }

    /**
     * Persists a newly captured photo (immutable original JPEG + optional DNG) into Room.
     */
    suspend fun saveCapturedPhoto(
        jpegBytes: ByteArray,
        dngFile: File?,
        exif: PhotoExifMetadata,
        aspectRatio: AspectRatio,
        isFrontCamera: Boolean = false,
        initialLookId: String = "clean",
        frameEnabled: Boolean = AppPreferences(context).frameEnabled,
        hiddenShot: Boolean = false,
        outputSize: PhotoSize,
        captureZoom: Float = 1f,
        autoCropNormBox: app.framed.camera.coaching.NormalizedBox? = null,
    ): PhotoProject = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val originalFile = File(originalsDir, "$id.jpg")

        originalFile.writeBytes(jpegBytes)
        val source = PhotoSource(originalFile, isFrontCamera)
        val oriented = source.preview(if (hiddenShot) 2048 else 1080)
        val options = if (hiddenShot) {
            app.framed.camera.coaching.CompositionSearch.hiddenShots(
                oriented, aspectRatio, maxOf(source.width, source.height), captureZoom, outputSize,
            )
        } else emptyList()
        val hiddenCrop = options.firstOrNull()
        val stock = FilmLookCatalog.byId(initialLookId).toRecipe(
            FinishParams(
                borderStyle = if (frameEnabled) BorderStyle.SPECS else BorderStyle.PLAIN,
                aspectRatio = aspectRatio,
                hiddenCrop = hiddenCrop,
                hiddenOptions = options,
                proCrop = autoCropNormBox,
                outputSize = outputSize,
            ),
        )
        val selected = if (hiddenCrop != null) {
            val region = app.framed.camera.gl.OffscreenFilmRenderer.cropForFinish(oriented, stock.finish)
            try {
                AiProGradeEngine.buildHistogramAdaptiveFallback(region, stock.finish).first().recipe.copy(finish = stock.finish)
            } finally {
                if (region !== oriented) region.recycle()
            }
        } else stock
        // Preserve fine edges on zoomed shots. Keep adjustments editable and suppress added grain.
        val box = hiddenCrop ?: autoCropNormBox
        val scale = captureZoom / (box?.let { maxOf(it.width, it.height) } ?: 1f)
        val initialRecipe = if (scale > 1.15f) {
            val noisy = (exif.iso ?: 100) >= 640
            selected.copy(
                light = selected.light.copy(sharpen = if (noisy) 0.14f else 0.26f,
                    texture = if (noisy) 0f else 0.08f, colorNoise = if (noisy) 0.4f else 0.12f,
                    denoise = if (noisy) 0.24f else 0.04f),
                effects = selected.effects.copy(grainAmount = minOf(selected.effects.grainAmount, 0.06f)),
            )
        } else selected
        val thumbFile = File(thumbsDir, "$id.jpg")
        val thumbSource = if (hiddenCrop == null && autoCropNormBox == null) oriented else {
            app.framed.camera.gl.OffscreenFilmRenderer.cropForFinish(oriented, initialRecipe.finish)
        }
        saveThumbnail(thumbSource, thumbFile)
        if (thumbSource !== oriented) thumbSource.recycle()

        val finalExif = exif.copy(
            width = source.width,
            height = source.height,
            mirrorHorizontal = isFrontCamera,
            isRawAvailable = dngFile != null && dngFile.exists(),
        )
        oriented.recycle()

        val entity = PhotoProjectEntity(
            id = id,
            createdAtEpochMs = finalExif.dateTakenEpochMs,
            originalPath = originalFile.absolutePath,
            rawDngPath = dngFile?.absolutePath,
            thumbnailPath = thumbFile.absolutePath,
            exifJson = json.encodeToString(finalExif),
            recipeJson = json.encodeToString(initialRecipe),
            isEdited = true,
            isImported = false,
        )
        dao.insert(entity)
        entity.toDomain()
    }

    /**
     * Copies an imported gallery image into immutable originals/ storage and parses its EXIF tags.
     */
    suspend fun importFromUri(uri: Uri): PhotoProject? = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val originalFile = File(originalsDir, "$id.jpg")
        context.contentResolver.openInputStream(uri)?.use { input ->
            originalFile.outputStream().use { out -> input.copyTo(out) }
        } ?: return@withContext null
        val parsedExif = parseExifFromFile(originalFile)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(originalFile.path, bounds)
        if (bounds.outMimeType !in setOf("image/jpeg", "image/png", "image/webp")) {
            // Keep the existing JPEG normalization for non-JPEG picker formats.
            val converted = decodeAndOrientBitmap(originalFile.readBytes(), mirrorHorizontal = false)
            originalFile.outputStream().use { converted.compress(Bitmap.CompressFormat.JPEG, 96, it) }
            converted.recycle()
        }
        val source = PhotoSource(originalFile, false)
        val oriented = source.preview(1080)
        val thumbFile = File(thumbsDir, "$id.jpg")
        saveThumbnail(oriented, thumbFile)
        val finalExif = parsedExif.copy(width = source.width, height = source.height)
        oriented.recycle()

        val initialRecipe = EditRecipe(
            finish = FinishParams(aspectRatio = AspectRatio.ORIGINAL, outputSize = if (AppPreferences(context).eightK) PhotoSize.EIGHT_K else PhotoSize.FOUR_K),
        )
        val entity = PhotoProjectEntity(
            id = id,
            createdAtEpochMs = System.currentTimeMillis(),
            originalPath = originalFile.absolutePath,
            rawDngPath = null,
            thumbnailPath = thumbFile.absolutePath,
            exifJson = json.encodeToString(finalExif),
            recipeJson = json.encodeToString(initialRecipe),
            isEdited = false,
            isImported = true,
        )
        dao.insert(entity)
        entity.toDomain()
    }

    suspend fun updateRecipe(projectId: String, recipe: EditRecipe, renderedThumb: Bitmap? = null) =
        withContext(Dispatchers.IO) {
            val existing = dao.getById(projectId) ?: return@withContext
            if (renderedThumb != null) {
                saveThumbnail(renderedThumb, File(existing.thumbnailPath))
            }
            val updated = existing.copy(
                recipeJson = json.encodeToString(recipe),
                isEdited = recipe.hasEdits(),
            )
            dao.update(updated)
        }

    suspend fun deleteProject(projectId: String) = withContext(Dispatchers.IO) {
        val existing = dao.getById(projectId) ?: return@withContext
        File(existing.originalPath).delete()
        existing.rawDngPath?.let { File(it).delete() }
        File(existing.thumbnailPath).delete()
        dao.deleteById(projectId)
    }

    fun allocateRawDngFile(): File {
        return File(originalsDir, "${UUID.randomUUID()}.dng")
    }

    private fun PhotoProjectEntity.toDomain(): PhotoProject = PhotoProject(
        id = id,
        createdAtEpochMs = createdAtEpochMs,
        originalPath = originalPath,
        rawDngPath = rawDngPath,
        thumbnailPath = thumbnailPath,
        exif = runCatching { json.decodeFromString<PhotoExifMetadata>(exifJson) }
            .getOrDefault(PhotoExifMetadata(dateTakenEpochMs = createdAtEpochMs)),
        recipe = runCatching { json.decodeFromString<EditRecipe>(recipeJson) }
            .getOrDefault(EditRecipe()),
        isEdited = isEdited,
        isImported = isImported,
    )

    private fun saveThumbnail(source: Bitmap, dest: File) {
        val maxDim = 540
        val scale = (maxDim.toFloat() / maxOf(source.width, source.height)).coerceAtMost(1f)
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, w, h, true)
        FileOutputStream(dest).use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 86, out)
        }
        if (scaled != source) scaled.recycle()
    }

    private fun decodeAndOrientBitmap(bytes: ByteArray, mirrorHorizontal: Boolean): Bitmap {
        val orientation = runCatching {
            ExifInterface(bytes.inputStream()).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        // Cap extreme >24MP imports smoothly while keeping crisp full-res 12MP masters
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val maxEdge = 4096
        var sampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > maxEdge) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            ?: error("Unable to decode image bytes")

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
        }
        if (mirrorHorizontal) {
            matrix.postScale(-1f, 1f)
        }
        if (matrix.isIdentity) return raw
        val transformed = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (transformed != raw) raw.recycle()
        return transformed
    }

    private fun parseExifDate(value: String): Long? = runCatching {
        SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(value)?.time
    }.getOrNull()

    private fun parseExifFromFile(file: File): PhotoExifMetadata {
        return runCatching {
            val exif = ExifInterface(file.absolutePath)
            val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
                .takeIf { it > 0 }?.toFloat()
            val focal35 = exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, -1)
                .takeIf { it > 0 }
            val aperture = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0)
                .takeIf { it > 0 }?.toFloat()
            val exposureSec = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, -1.0)
                .takeIf { it > 0 }
            val iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, -1)
                .takeIf { it > 0 }
            val model = exif.getAttribute(ExifInterface.TAG_MODEL).orEmpty()
                .ifBlank { Build.MODEL }
            val dtStr = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            val epochMs = dtStr?.let(::parseExifDate) ?: file.lastModified().takeIf { it > 0L }
                ?: System.currentTimeMillis()
            PhotoExifMetadata(
                focalLengthMm = focal,
                focalLength35mm = focal35,
                aperture = aperture,
                exposureTimeNs = exposureSec?.let { (it * 1_000_000_000.0).toLong() },
                iso = iso,
                cameraModel = model,
                dateTakenEpochMs = epochMs,
            )
        }.getOrDefault(PhotoExifMetadata(cameraModel = Build.MODEL))
    }
}
