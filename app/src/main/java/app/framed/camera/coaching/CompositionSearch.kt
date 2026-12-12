package app.framed.camera.coaching

import android.graphics.Bitmap
import app.framed.camera.model.AspectRatio
import app.framed.camera.model.PhotoSize
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Search the whole upright image. Coordinates always refer to the uncropped source. */
object CompositionSearch {
    // Estimate retained scene detail before combining an in-camera zoom with a second crop.
    fun minimumFraction(captureEdge: Int, zoom: Float, output: PhotoSize): Float {
        if (captureEdge <= 0) return 0f
        val minPixels = if (output == PhotoSize.EIGHT_K) 1536f else 1152f
        return (minPixels * maxOf(1f, zoom) / captureEdge).coerceIn(0f, 1f)
    }

    fun hiddenShots(source: Bitmap, aspect: AspectRatio, originalLongEdge: Int, zoom: Float, output: PhotoSize): List<NormalizedBox> {
        val scale = min(1f, 384f / maxOf(source.width, source.height))
        val w = (source.width * scale).roundToInt().coerceAtLeast(1)
        val h = (source.height * scale).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(source, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== source) small.recycle()
        val light = FloatArray(pixels.size)
        val chroma = FloatArray(pixels.size)
        for (i in pixels.indices) {
            val r = (pixels[i] shr 16) and 255
            val g = (pixels[i] shr 8) and 255
            val b = pixels[i] and 255
            light[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            chroma[i] = (maxOf(r, g, b) - minOf(r, g, b)) / 255f
        }
        // Avoid proposing tiny details that have too few original pixels to print.
        val fraction = minimumFraction(originalLongEdge, zoom, output)
        val bounds = fit(0.5f, 0.5f, 1f, w.toFloat() / h, aspect)
        val minEdge = maxOf(560f * maxOf(w, h) / originalLongEdge,
            fraction * min(w * bounds.width, h * bounds.height))
        return rank(light, w, h, aspect, hidden = true, chroma = chroma, minEdge = minEdge)
    }

    /** Fit the requested physical aspect ratio into the source at the given center. */
    fun fit(cx: Float, cy: Float, fraction: Float, sourceRatio: Float, aspect: AspectRatio): NormalizedBox {
        val ratio = (aspect.numericRatioOrNull() ?: sourceRatio) / sourceRatio
        val width = fraction * min(1f, ratio)
        val height = fraction * min(1f, 1f / ratio)
        val x = (cx - width / 2).coerceIn(0f, 1f - width)
        val y = (cy - height / 2).coerceIn(0f, 1f - height)
        return NormalizedBox(x, y, x + width, y + height)
    }

    /** Summed area tables let us evaluate thousands of overlapping crops in constant time each. */
    private class Integral(w: Int, h: Int, pixel: (Int, Int) -> Float) {
        private val stride = w + 1
        private val values = DoubleArray(stride * (h + 1))
        init {
            for (y in 0 until h) {
                var row = 0.0
                for (x in 0 until w) {
                    row += pixel(x, y)
                    val i = y * stride + x + 1
                    values[i + stride] = values[i] + row
                }
            }
        }

        fun sum(x: Int, y: Int, w: Int, h: Int): Float {
            val i = y * stride + x
            val j = i + h * stride
            return (values[j + w] - values[j] - values[i + w] + values[i]).toFloat()
        }
    }

    /** A camera zoom is centered. Only use the portion that leaves all four edges visible. */
    fun safeZoom(box: NormalizedBox, current: Float, target: Float): Float {
        val extent = maxOf(abs(box.centerX - 0.5f) + box.width / 2, abs(box.centerY - 0.5f) + box.height / 2)
        return minOf(target, current * 0.5f / extent, 3f).coerceAtLeast(current)
    }

    fun afterZoom(box: NormalizedBox, gain: Float, ratio: Float, aspect: AspectRatio): NormalizedBox =
        fit(0.5f + (box.centerX - 0.5f) * gain, 0.5f + (box.centerY - 0.5f) * gain,
            (maxOf(box.width, box.height) * gain).coerceAtMost(1f), ratio, aspect)

    internal fun find(
        light: FloatArray, w: Int, h: Int, aspect: AspectRatio, hidden: Boolean,
        chroma: FloatArray? = null, minEdge: Float = 0f, professional: Boolean = false,
    ) = rank(light, w, h, aspect, hidden, chroma, minEdge, professional).firstOrNull()

    private data class Candidate(val score: Float, val box: NormalizedBox)

    internal fun rank(
        light: FloatArray, w: Int, h: Int, aspect: AspectRatio, hidden: Boolean,
        chroma: FloatArray? = null, minEdge: Float = 0f, professional: Boolean = false,
    ): List<NormalizedBox> {
        if (min(w, h) < 12) return emptyList()
        val mean = Integral(w, h) { x, y -> light[y * w + x] }
        val radius = maxOf(1, min(w, h) / 110)
        fun average(x: Int, y: Int, r: Int): Float {
            val l = maxOf(0, x - r)
            val t = maxOf(0, y - r)
            val a = min(w, x + r + 1) - l
            val b = min(h, y + r + 1) - t
            return mean.sum(l, t, a, b) / (a * b)
        }
        // Coherent shapes survive smoothing. Fine twigs, grass and noise mostly disappear.
        val detail = FloatArray(light.size)
        val salience = FloatArray(light.size)
        // Reject broad color casts before giving a concentrated accent more weight.
        val colorWeight = if (hidden) 10f else 20f
        val neutral = (chroma?.average()?.toFloat() ?: 0f) + 0.12f
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val small = average(x, y, radius)
            val medium = average(x, y, radius * 4)
            val broad = average(x, y, radius * 12)
            val fine = abs(light[i] - small)
            detail[i] = fine
            val shape = (abs(small - medium) + abs(medium - broad) * 0.65f - fine * 0.65f - 0.025f)
                .coerceIn(0f, 0.45f)
            val color = ((chroma?.get(i) ?: 0f) - neutral).coerceIn(0f, 0.5f)
            salience[i] = shape * shape + color * color * colorWeight
        }
        val energy = Integral(w, h) { x, y -> salience[y * w + x] }
        val total = energy.sum(0, 0, w, h)
        if (total < w * h * 0.00004f) return emptyList()
        val momentX = Integral(w, h) { x, y -> salience[y * w + x] * x }
        val momentY = Integral(w, h) { x, y -> salience[y * w + x] * y }
        val texture = Integral(w, h) { x, y -> detail[y * w + x] }
        val clipped = Integral(w, h) { x, y -> if (light[y * w + x] in 0.045f..0.955f) 0f else 1f }
        val sourceRatio = w.toFloat() / h
        fun search(scales: FloatArray, avoid: NormalizedBox?): List<NormalizedBox> {
            val choices = mutableListOf<Candidate>()
            var best = Float.NEGATIVE_INFINITY
            for (scale in scales) {
                val size = fit(0.5f, 0.5f, scale, sourceRatio, aspect)
                val cw = (size.width * w).roundToInt()
                val ch = (size.height * h).roundToInt()
                if (min(cw, ch) < maxOf(8f, minEdge)) continue
                val px = maxOf(1, cw / 8)
                val py = maxOf(1, ch / 8)
                val nx = (w - cw) / maxOf(1, cw / 12) + 1
                val ny = (h - ch) / maxOf(1, ch / 12) + 1
                val area = (cw * ch).toFloat()
                for (iy in 0..ny) for (ix in 0..nx) {
                    val x = ix * (w - cw) / nx
                    val y = iy * (h - ch) / ny
                    val mass = energy.sum(x, y, cw, ch)
                    if (mass < area * 0.00015f) continue
                    val inner = energy.sum(x + px, y + py, cw - 2 * px, ch - 2 * py)
                    val isolation = inner / mass
                    val fx = (momentX.sum(x, y, cw, ch) / mass - x) / cw
                    val fy = (momentY.sum(x, y, cw, ch) / mass - y) / ch
                    fun anchor(v: Float) = minOf(abs(v - 1f / 3), abs(v - 0.5f), abs(v - 2f / 3))
                    val balance = 1f - (anchor(fx) + anchor(fy)).coerceAtMost(0.5f) * 2f
                    val density = sqrt(inner / (inner + area * 0.005f))
                    val clipping = clipped.sum(x, y, cw, ch) / area
                    val clutter = (texture.sum(x, y, cw, ch) / area - 0.025f).coerceIn(0f, 0.12f)
                    val cx = (x + cw * 0.5f) / w
                    val cy = (y + ch * 0.5f) / h
                    val coverage = sqrt(mass / total)
                    val score = isolation * 1.65f + density * 2.45f + balance * 0.46f -
                        clipping * 1.2f - clutter * 7f + if (avoid == null) {
                        coverage * (if (professional) 0.52f else 0.85f) -
                            (abs(cx - 0.5f) + abs(cy - 0.5f)) * 0.14f
                    } else {
                        val dx = (cx - avoid.centerX) / avoid.width
                        val dy = (cy - avoid.centerY) / avoid.height
                        val novelty = sqrt(dx * dx + dy * dy).coerceAtMost(1f)
                        novelty * 0.24f - coverage * 0.2f - abs(scale - 0.33f) * 0.45f
                    }
                    if (score <= best && avoid == null) continue
                    if (score < best - 0.65f) continue
                    best = maxOf(best, score)
                    choices.add(Candidate(score, fit(cx, cy, scale, sourceRatio, aspect)))
                }
            }
            if (avoid == null) return listOfNotNull(choices.lastOrNull()?.box)
            // Keep different subjects, suppressing near-duplicates across scales.
            val selected = mutableListOf<NormalizedBox>()
            for ((score, box) in choices.sortedByDescending { it.score }) {
                if (score < best - 0.65f || selected.size == 3) break
                if (selected.none {
                    abs(it.centerX - box.centerX) < (it.width + box.width) * 0.32f &&
                        abs(it.centerY - box.centerY) < (it.height + box.height) * 0.32f
                }) selected.add(box)
            }
            return selected
        }
        val scales = if (professional) floatArrayOf(0.30f, 0.36f, 0.43f, 0.52f, 0.64f, 0.78f, 0.9f, 1f)
            else floatArrayOf(0.36f, 0.43f, 0.52f, 0.64f, 0.78f, 0.9f, 1f)
        val main = search(scales, null)
        if (!hidden || main.isEmpty()) return main
        return search(floatArrayOf(0.22f, 0.27f, 0.33f, 0.4f, 0.48f, 0.58f, 0.7f), main.first())
    }
}
