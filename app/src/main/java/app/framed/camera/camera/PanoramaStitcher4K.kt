package app.framed.camera.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/** Stitch at most once at native scale. The full print renderer handles any enlargement. */
object PanoramaStitcher4K {

    const val TARGET_PANO_4K_WIDTH = 3840

    suspend fun stitchJpegs(
        framesJpeg: List<ByteArray>,
        targetEdge: Int,
        isFrontCamera: Boolean = false,
    ): ByteArray = withContext(Dispatchers.Default) {
        require(framesJpeg.isNotEmpty())
        val maxHeight = if (targetEdge > TARGET_PANO_4K_WIDTH) 2600 else 2048
        val frames = framesJpeg.mapNotNull { decodeUprightForPano(it, isFrontCamera, maxHeight) }
        require(frames.isNotEmpty())
        try {
            val stitched = stitch(frames, targetEdge)
            val baos = ByteArrayOutputStream()
            check(stitched.compress(Bitmap.CompressFormat.JPEG, 98, baos))
            if (stitched !== frames.first()) stitched.recycle()
            baos.toByteArray()
        } finally {
            frames.forEach { it.recycle() }
        }
    }

    private fun stitch(frames: List<Bitmap>, targetEdge: Int): Bitmap {
        if (frames.size == 1) return frames.first()
        val fw = frames.first().width
        val fh = frames.first().height
        val normalized = frames.filter { it.width == fw && it.height == fh }
        // Estimate pairwise horizontal advance (dx > 0 means panning right) and vertical drift (dy)
        val cumX = IntArray(normalized.size)
        val cumY = IntArray(normalized.size)

        val lumaCache = normalized.map { extractSmallLuma(it, 120, 120) }
        for (i in 1 until normalized.size) {
            val (sdx, sdy) = findHorizontalOverlap(lumaCache[i - 1], lumaCache[i], 120, 120)
            val dx = ((sdx.toFloat() / 120f) * fw).roundToInt().coerceIn((fw * 0.18f).toInt(), (fw * 0.78f).toInt())
            val dy = ((sdy.toFloat() / 120f) * fh).roundToInt().coerceIn(-(fh * 0.12f).toInt(), (fh * 0.12f).toInt())
            cumX[i] = cumX[i - 1] + dx
            cumY[i] = cumY[i - 1] + dy
        }

        val minY = cumY.minOrNull() ?: 0
        val maxY = cumY.maxOrNull() ?: 0
        val canvasW = (cumX.last() + fw).coerceAtLeast(fw)
        val commonH = fh - (maxY - minY)
        require(commonH > fh / 4) { "Keep the camera level" }
        val scale = minOf(1f, targetEdge.toFloat() / maxOf(canvasW, commonH))
        val output = Bitmap.createBitmap((canvasW * scale).roundToInt(), (commonH * scale).roundToInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        var gain = 1f
        for (i in normalized.indices) {
            val x = cumX[i] * scale
            val y = (cumY[i] - maxY) * scale
            val bounds = RectF(x, y, x + fw * scale, y + fh * scale)
            if (i > 0) {
                val previous = lumaCache[i - 1]
                val current = lumaCache[i]
                val start = ((cumX[i] - cumX[i-1]) * 120f / fw).roundToInt()
                var a = 0f
                var b = 0f
                for (row in 12 until 108) for (col in start until 120) {
                    a += previous[row * 120 + col]
                    b += current[row * 120 + col - start]
                }
                if (b > 1f) gain = (gain * a / b).coerceIn(0.85f, 1.16f)
                paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setScale(gain, gain, gain, 1f) })
            }
            // Cross-fade only the middle of the overlap, keeping detail elsewhere from a single frame.
            if (i == 0) {
                canvas.drawBitmap(normalized[i], null, bounds, paint)
            } else {
                val overlap = (cumX[i-1] + fw - cumX[i]) * scale
                canvas.saveLayer(bounds, null)
                canvas.drawBitmap(normalized[i], null, bounds, paint)
                val mask = Paint().apply {
                    shader = LinearGradient(x + overlap * 0.34f, 0f, x + overlap * 0.66f, 0f,
                        0x00ffffff, 0xffffffff.toInt(), Shader.TileMode.CLAMP)
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                }
                canvas.drawRect(bounds, mask)
                canvas.restore()
            }
        }
        return output
    }

    /**
     * Finds horizontal advance dx (where frame B starts relative to frame A) and vertical drift dy
     * by minimizing SAD over the overlapping strip on 120x120 luma grids.
     */
    private fun findHorizontalOverlap(a: FloatArray, b: FloatArray, w: Int, h: Int): Pair<Int, Int> {
        val minDx = (w * 0.22f).toInt()
        val maxDx = (w * 0.72f).toInt()
        val maxDy = (h * 0.08f).toInt()

        var bestDx = (w * 0.42f).toInt()
        var bestDy = 0
        var bestErr = Float.MAX_VALUE

        for (dx in minDx..maxDx step 2) {
            val overlapW = w - dx
            if (overlapW < 18) continue
            for (dy in -maxDy..maxDy step 2) {
                var sumErr = 0f
                var count = 0
                val yStart = maxOf(0, -dy) + 8
                val yEnd = minOf(h, h - dy) - 8
                for (y in yStart until yEnd step 3) {
                    val rowA = y * w
                    val rowB = (y + dy) * w
                    for (x in 0 until overlapW step 3) {
                        sumErr += abs(a[rowA + dx + x] - b[rowB + x])
                        count++
                    }
                }
                if (count > 0) {
                    val meanErr = sumErr / count
                    if (meanErr < bestErr) {
                        bestErr = meanErr
                        bestDx = dx
                        bestDy = dy
                    }
                }
            }
        }
        return Pair(bestDx, bestDy)
    }

    private fun extractSmallLuma(bmp: Bitmap, dw: Int, dh: Int): FloatArray {
        val s = Bitmap.createScaledBitmap(bmp, dw, dh, true)
        val px = IntArray(dw * dh)
        s.getPixels(px, 0, dw, 0, 0, dw, dh)
        if (s !== bmp) s.recycle()
        return FloatArray(dw * dh) { i ->
            val p = px[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        }
    }

    private fun decodeUprightForPano(bytes: ByteArray, mirror: Boolean, maxHeight: Int): Bitmap? {
        val orientation = runCatching {
            ExifInterface(bytes.inputStream()).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxHeight) sample *= 2
        val raw = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return null

        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
        }
        if (mirror) m.postScale(-1f, 1f)
        if (m.isIdentity) return raw
        val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        if (out !== raw) raw.recycle()
        return out
    }
}
