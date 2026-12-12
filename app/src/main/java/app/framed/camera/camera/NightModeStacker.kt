package app.framed.camera.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface

/**
 * Multi-frame computational Night Mode stacker.
 * Takes 4–6 rapid low-light frames, aligns micro-hand-shake shifts via luma block matching,
 * performs outlier-rejected temporal averaging (cutting random ISO noise by ~sqrt(N)),
 * and leaves tonal adjustments to the non-destructive editor.
 */
object NightModeStacker {

    suspend fun stackNightBurstToJpeg(framesJpeg: List<ByteArray>): ByteArray = withContext(Dispatchers.Default) {
        if (framesJpeg.isEmpty()) error("No frames captured for Night Mode")
        if (framesJpeg.size == 1) return@withContext framesJpeg.first()

        // Decode only the reference and one incoming frame. The old 4K cap halved a 4000px input.
        val base = decodeFrame(framesJpeg.first(), true) ?: return@withContext framesJpeg.first()
        val w = base.width
        val h = base.height
        val patch = minOf(w, h, 256)
        val ref = centerLuma(base, patch)
        val rows = 48
        val dst = IntArray(w * rows)
        val src = IntArray(w * rows)
        var used = 1
        for (index in 1 until framesJpeg.size) {
            val bmp = decodeFrame(framesJpeg[index], false) ?: continue
            try {
                if (bmp.width != w || bmp.height != h) continue
                val cur = centerLuma(bmp, patch)
                val (dx, dy) = estimateShift(ref, cur, patch, patch, minOf(16, patch / 6))
                for (y in 0 until h step rows) {
                    val first = maxOf(y, -dy)
                    val last = minOf(y + rows, h, h - dy)
                    if (first >= last) continue
                    base.getPixels(dst, 0, w, 0, first, w, last - first)
                    bmp.getPixels(src, 0, w, 0, first + dy, w, last - first)
                    for (row in 0 until last - first) for (x in maxOf(0, -dx) until minOf(w, w - dx)) {
                        val j = row * w + x
                        dst[j] = blend(dst[j], src[j + dx], used)
                    }
                    base.setPixels(dst, 0, w, 0, first, w, last - first)
                }
                used++
            } finally {
                bmp.recycle()
            }
        }
        val exif = ExifInterface(framesJpeg.first().inputStream())
        val matrix = Matrix().apply {
            if (exif.isFlipped) postScale(-1f, 1f)
            postRotate(exif.rotationDegrees.toFloat())
        }
        val upright = if (matrix.isIdentity) base else Bitmap.createBitmap(base, 0, 0, w, h, matrix, false)
        if (upright !== base) base.recycle()
        try {
            compressJpeg(upright)
        } finally {
            upright.recycle()
        }
    }

    internal fun blend(base: Int, next: Int, used: Int): Int {
        val r = base shr 16 and 255
        val g = base shr 8 and 255
        val b = base and 255
        val dr = (next shr 16 and 255) - r
        val dg = (next shr 8 and 255) - g
        val db = (next and 255) - b
        val diff = abs(dr) + abs(dg) + abs(db)
        if (diff >= 108) return base
        val gain = (108 - diff).coerceAtMost(60) / (60f * (used + 1.35f))
        return (255 shl 24) or (((r + dr * gain + 0.5f).toInt()) shl 16) or
            (((g + dg * gain + 0.5f).toInt()) shl 8) or (b + db * gain + 0.5f).toInt()
    }

    private fun centerLuma(bitmap: Bitmap, size: Int): FloatArray {
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, (bitmap.width-size)/2, (bitmap.height-size)/2, size, size)
        return FloatArray(pixels.size) { i ->
            val p = pixels[i]
            (0.299f * (p shr 16 and 255) + 0.587f * (p shr 8 and 255) + 0.114f * (p and 255)) / 255f
        }
    }

    private fun estimateShift(a: FloatArray, b: FloatArray, w: Int, h: Int, maxShift: Int): Pair<Int, Int> {
        var bestDx = 0
        var bestDy = 0
        var bestErr = Float.MAX_VALUE
        val margin = maxShift + 4
        for (dy in -maxShift..maxShift) {
            for (dx in -maxShift..maxShift) {
                var err = (abs(dx) + abs(dy)) * 0.015f
                for (y in margin until (h - margin) step 2) {
                    val rowA = y * w
                    val rowB = (y + dy) * w
                    for (x in margin until (w - margin) step 2) {
                        err += abs(a[rowA + x] - b[rowB + x + dx])
                    }
                }
                if (err < bestErr) {
                    bestErr = err
                    bestDx = dx
                    bestDy = dy
                }
            }
        }
        return Pair(bestDx, bestDy)
    }

    private fun decodeFrame(bytes: ByteArray, mutable: Boolean): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth.toLong() * bounds.outHeight / sample / sample > 20_000_000L) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inMutable = mutable
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun compressJpeg(bitmap: Bitmap): ByteArray {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 98, baos)
        return baos.toByteArray()
    }
}
