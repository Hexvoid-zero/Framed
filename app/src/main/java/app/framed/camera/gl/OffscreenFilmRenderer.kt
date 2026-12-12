package app.framed.camera.gl

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import app.framed.camera.data.PhotoProject
import app.framed.camera.data.PhotoSource
import app.framed.camera.finishing.PrintBorderComposer
import app.framed.camera.model.FinishParams
import java.io.File
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import app.framed.camera.model.EditRecipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Exports are rendered in overlapping regions with one reusable EGL surface. */
object OffscreenFilmRenderer {

    const val EXPORT_4K_LONG_EDGE = 3840
    const val EXPORT_8K_LONG_EDGE = 7680

    /**
     * Computes output dimensions for a target long edge (e.g., 3840px for true 4K UHD)
     * while preserving exact aspect ratio and staying within GPU texture limits.
     */
    fun computeOutputDimensions(
        srcWidth: Int,
        srcHeight: Int,
        targetLongEdge: Int,
        upscaleToTarget: Boolean,
        maxGpuLimit: Int = 4096,
    ): Pair<Int, Int> {
        val safeTarget = targetLongEdge.coerceIn(64, maxGpuLimit)
        val curLong = maxOf(srcWidth, srcHeight).coerceAtLeast(1)
        val scale = if (upscaleToTarget) {
            safeTarget.toFloat() / curLong.toFloat()
        } else {
            (safeTarget.toFloat() / curLong.toFloat()).coerceAtMost(1f)
        }
        val outW = (srcWidth * scale).roundToInt().coerceIn(2, maxGpuLimit)
        val outH = (srcHeight * scale).roundToInt().coerceIn(2, maxGpuLimit)
        return Pair(outW, outH)
    }

    internal data class Crop(val x: Float, val y: Float, val w: Float, val h: Float)

    internal fun cropBounds(w: Int, h: Int, finish: FinishParams): Crop {
        val box = finish.hiddenCrop ?: finish.proCrop
        val width = (box?.width ?: 1f) * w
        val height = (box?.height ?: 1f) * h
        val ratio = finish.aspectRatio.numericRatioOrNull() ?: (width / height)
        val cw = minOf(width, height * ratio)
        val ch = minOf(height, width / ratio)
        return Crop((box?.left ?: 0f) * w + (width - cw) / 2, (box?.top ?: 0f) * h + (height - ch) / 2, cw, ch)
    }

    // Quarter-size blur buffers use ~62 photo pixels of support. Motion needs up to 1.8% of the width.
    private const val TILE = 1280
    internal fun padding(width: Int, motion: Float): Int =
        maxOf(72, kotlin.math.ceil(width * 0.018 * motion / 4).toInt() * 4 + 4)

    internal fun tileMap(p: FloatArray, left: Int, top: Int, width: Int, height: Int) = floatArrayOf(
        (p[2] - p[0]) / width, (p[3] - p[1]) / height, 0f,
        (p[4] - p[0]) / width, (p[5] - p[1]) / height, 0f,
        (p[0] - left) / width, (p[1] - top) / height, 1f,
    )

    suspend fun renderPrint(project: PhotoProject, recipe: EditRecipe): Bitmap = withContext(Dispatchers.Default) {
        val source = PhotoSource(File(project.originalPath), project.exif.mirrorHorizontal)
        val crop = cropBounds(source.width, source.height, recipe.finish)
        val edge = recipe.finish.outputSize.longEdge
        val (w, h) = computeOutputDimensions(crop.w.roundToInt(), crop.h.roundToInt(), edge, true, edge)
        @Suppress("DEPRECATION")
        val decoder = BitmapRegionDecoder.newInstance(source.file.path, false) ?: error("Cannot open photo")
        try {
            PrintBorderComposer.compose(w, h, recipe, project.exif, edge) { canvas, width, height ->
                val pad = padding(width, recipe.effects.motion)
                val limit = TILE + pad * 2
                val transform = Matrix(source.upright).apply {
                    postTranslate(-crop.x, -crop.y)
                    postScale(width / crop.w, height / crop.h)
                }
                val enlarge = width > crop.w * 1.01f || height > crop.h * 1.01f
                val inverse = Matrix()
                check(transform.invert(inverse))
                val options = BitmapFactory.Options().apply {
                    inSampleSize = 1
                    while (crop.w / width >= 2 * inSampleSize && crop.h / height >= 2 * inSampleSize) inSampleSize *= 2
                }
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                val pixels = ByteBuffer.allocateDirect(limit * limit * 4).order(ByteOrder.nativeOrder())
                withEngine(limit, limit) { engine ->
                    for (y in 0 until height step TILE) for (x in 0 until width step TILE) {
                        val tw = minOf(TILE, width - x)
                        val th = minOf(TILE, height - y)
                        val left = maxOf(0, x - pad)
                        val top = maxOf(0, y - pad)
                        val rw = minOf(width, x + tw + pad) - left
                        val rh = minOf(height, y + th + pad) - top
                        val raw = RectF(left.toFloat(), top.toFloat(), (left + rw).toFloat(), (top + rh).toFloat())
                        inverse.mapRect(raw)
                        val region = Rect()
                        // Include neighboring source texels even for strong zoom and rotated JPEGs.
                        raw.inset(-10f * options.inSampleSize, -10f * options.inSampleSize)
                        raw.roundOut(region)
                        // Align decimation to the same source grid on both sides of each seam.
                        val step = options.inSampleSize
                        region.left = (region.left / step * step).coerceAtLeast(0)
                        region.top = (region.top / step * step).coerceAtLeast(0)
                        region.right = ((region.right + step - 1) / step * step).coerceAtMost(decoder.width)
                        region.bottom = ((region.bottom + step - 1) / step * step).coerceAtMost(decoder.height)
                        val sampled = decoder.decodeRegion(region, options) ?: error("Photo region unreadable")
                        val tile = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
                        try {
                            val sourceMap = if (enlarge) {
                                // Sample original texels directly. Map three tile corners through EXIF and crop.
                                val x0 = left.toFloat()
                                val y0 = top.toFloat()
                                val points = floatArrayOf(x0, y0, x0 + rw, y0, x0, y0 + rh)
                                inverse.mapPoints(points)
                                engine.uploadSourceBitmap(sampled)
                                tileMap(points, region.left, region.top, sampled.width, sampled.height)
                            } else {
                                Canvas(tile).apply {
                                    translate(-left.toFloat(), -top.toFloat())
                                    concat(transform)
                                    drawBitmap(sampled, null, region, paint)
                                }
                                engine.uploadSourceBitmap(tile)
                                null
                            }
                            sampled.recycle()
                            engine.render(recipe, rw, rh, flipOutputY = true, fullWidth = width,
                                fullHeight = height, tileLeft = left, tileTop = top, sourceMap = sourceMap)
                            pixels.clear()
                            GLES30.glReadPixels(0, 0, rw, rh, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
                            check(GLES30.glGetError() == GLES30.GL_NO_ERROR) { "GPU could not render photo" }
                            pixels.rewind()
                            tile.copyPixelsFromBuffer(pixels)
                            val center = Rect(x - left, y - top, x - left + tw, y - top + th)
                            canvas.drawBitmap(tile, center, Rect(x, y, x + tw, y + th), null)
                        } finally {
                            if (!sampled.isRecycled) sampled.recycle()
                            tile.recycle()
                        }
                    }
                }
            }
        } finally {
            decoder.recycle()
        }
    }

    suspend fun renderToBitmap(source: Bitmap, recipe: EditRecipe, maxDimension: Int): Bitmap =
        withContext(Dispatchers.Default) {
            val cropped = cropForFinish(source, recipe.finish)
            val (w, h) = computeOutputDimensions(cropped.width, cropped.height, maxDimension, false)
            val input = Bitmap.createScaledBitmap(cropped, w, h, true)
            if (cropped !== source && cropped !== input) cropped.recycle()
            try {
                withEngine(w, h) { engine ->
                    engine.uploadSourceBitmap(input)
                    engine.render(recipe, w, h, flipOutputY = true)
                    val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                    GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
                    pixels.rewind()
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(pixels) }
                }
            } finally {
                if (input !== source) input.recycle()
            }
        }

    private fun <T> withEngine(outW: Int, outH: Int, block: (FilmLabGlEngine) -> T): T {
        val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL setup failed" }

        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        val engine = FilmLabGlEngine()

        try {
            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x00000040, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0)
            val config = configs[0] ?: error("No compatible GPU configuration")

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)

            val surfAttribs = intArrayOf(
                EGL14.EGL_WIDTH, outW,
                EGL14.EGL_HEIGHT, outH,
                EGL14.EGL_NONE,
            )
            surface = EGL14.eglCreatePbufferSurface(display, config, surfAttribs, 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "GPU surface unavailable" }
            engine.init()
            return block(engine)
        } finally {
            runCatching { engine.release() }
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }
    }

    fun cropForFinish(source: Bitmap, finish: FinishParams): Bitmap {
        val crop = cropBounds(source.width, source.height, finish)
        val x = crop.x.roundToInt().coerceIn(0, source.width - 1)
        val y = crop.y.roundToInt().coerceIn(0, source.height - 1)
        val width = crop.w.roundToInt().coerceIn(1, source.width - x)
        val height = crop.h.roundToInt().coerceIn(1, source.height - y)
        if (width == source.width && height == source.height) return source
        return Bitmap.createBitmap(source, x, y, width, height)
    }

    fun cropToAspectRatio(source: Bitmap, targetRatio: Float?): Bitmap {
        if (targetRatio == null || targetRatio <= 0f) return source
        val srcW = source.width
        val srcH = source.height
        val srcRatio = srcW.toFloat() / srcH.toFloat()
        if (kotlin.math.abs(srcRatio - targetRatio) < 0.01f) return source

        val cropW: Int
        val cropH: Int
        if (srcRatio > targetRatio) {
            cropH = srcH
            cropW = (srcH * targetRatio).toInt().coerceIn(1, srcW)
        } else {
            cropW = srcW
            cropH = (srcW / targetRatio).toInt().coerceIn(1, srcH)
        }
        val x = ((srcW - cropW) / 2).coerceAtLeast(0)
        val y = ((srcH - cropH) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(source, x, y, cropW, cropH)
    }
}
