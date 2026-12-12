package app.framed.camera.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.graphics.Matrix
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.roundToInt

/** Keep the original JPEG intact. Both sampled previews and region exports use this transform. */
class PhotoSource(val file: File, mirror: Boolean) {
    val width: Int
    val height: Int
    val upright = Matrix()

    init {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Cannot read original photo" }
        val exif = ExifInterface(file)
        if (exif.isFlipped) upright.postScale(-1f, 1f)
        upright.postRotate(exif.rotationDegrees.toFloat())
        if (mirror) upright.postScale(-1f, 1f)
        val rect = RectF(0f, 0f, bounds.outWidth.toFloat(), bounds.outHeight.toFloat())
        upright.mapRect(rect)
        upright.postTranslate(-rect.left, -rect.top)
        width = rect.width().roundToInt()
        height = rect.height().roundToInt()
    }

    /** Decode only the selected crop for the editor so a small crop never magnifies a thumbnail. */
    @Suppress("DEPRECATION")
    fun regionPreview(bounds: RectF, maxEdge: Int): Bitmap {
        val raw = RectF(bounds)
        val inverse = Matrix()
        check(upright.invert(inverse))
        inverse.mapRect(raw)
        val region = Rect()
        raw.roundOut(region)
        val decoder = BitmapRegionDecoder.newInstance(file.path, false)
        try {
            check(region.intersect(0, 0, decoder.width, decoder.height))
            val options = BitmapFactory.Options().apply {
                inSampleSize = 1
                while (maxOf(region.width(), region.height()) / inSampleSize > maxEdge) inSampleSize *= 2
            }
            val decoded = decoder.decodeRegion(region, options) ?: error("Cannot read crop")
            if (upright.isIdentity) return decoded
            val result = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, upright, true)
            if (result !== decoded) decoded.recycle()
            return result
        } finally {
            decoder.recycle()
        }
    }

    fun preview(maxEdge: Int): Bitmap {
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(width, height) / inSampleSize > maxEdge) {
                inSampleSize *= 2
            }
        }
        val image = BitmapFactory.decodeFile(file.path, options) ?: error("Cannot decode photo")
        if (upright.isIdentity) return image
        val result = Bitmap.createBitmap(image, 0, 0, image.width, image.height, upright, true)
        if (image !== result) image.recycle()
        return result
    }
}
