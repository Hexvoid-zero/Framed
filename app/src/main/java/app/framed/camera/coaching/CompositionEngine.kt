package app.framed.camera.coaching

import android.graphics.Bitmap
import android.util.Base64
import app.framed.camera.camera.PreviewLumaFrame
import app.framed.camera.model.AspectRatio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

@Serializable
data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0.05f)
    val height: Float get() = (bottom - top).coerceAtLeast(0.05f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun clamped(): NormalizedBox {
        val l = left.coerceIn(0.02f, 0.90f)
        val t = top.coerceIn(0.02f, 0.90f)
        val r = right.coerceIn(l + 0.08f, 0.98f)
        val b = bottom.coerceIn(t + 0.08f, 0.98f)
        return NormalizedBox(l, t, r, b)
    }
}

data class CompositionSuggestion(
    val subjectBox: NormalizedBox,
    val idealAnchorBox: NormalizedBox,
    val targetZoom: Float,
    val evOffset: Float,
    val targetRollDeg: Float,
    val cue: String,
    val sourceLabel: String,
)

@Serializable
private data class GeminiCompositionPayload(
    val x_min: Float = 0.25f,
    val y_min: Float = 0.20f,
    val x_max: Float = 0.75f,
    val y_max: Float = 0.80f,
    val target_zoom: Float = 1.0f,
    val ev_offset: Float = 0.0f,
    val target_roll_deg: Float = 0.0f,
    val cue: String = "Center subject cleanly and level horizon",
)

/**
 * Stage 1 Auto Frame (✦) analyzer.
 * Runs 100% locally via fast Sobel + contrast saliency + Rule-of-Thirds scoring by default,
 * with optional user-supplied Gemini Vision API (stateless single-frame, zero retention).
 */
object CompositionAnalyzer {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Converts raw Camera2 sensor luma buffer into an upright portrait grid (w x h).
     */
    fun orientLumaToPortrait(
        frame: PreviewLumaFrame,
        targetW: Int = 64,
        targetH: Int = 84,
        chroma: FloatArray? = null,
        rgb: IntArray? = null,
    ): FloatArray {
        val out = FloatArray(targetW * targetH)
        val sw = frame.width
        val sh = frame.height
        val luma = frame.luma

        for (py in 0 until targetH) {
            val ny = py.toFloat() / (targetH - 1).coerceAtLeast(1)
            for (px in 0 until targetW) {
                val nx = px.toFloat() / (targetW - 1).coerceAtLeast(1)
                val mx = if (frame.isFrontCamera) 1f - nx else nx
                val sx: Float
                val sy: Float
                when (frame.sensorOrientation) {
                    90 -> { sx = ny; sy = 1f - mx }
                    270 -> { sx = 1f - ny; sy = mx }
                    180 -> { sx = 1f - mx; sy = 1f - ny }
                    else -> { sx = mx; sy = ny }
                }
                val ix = (sx * (sw - 1)).toInt().coerceIn(0, sw - 1)
                val iy = (sy * (sh - 1)).toInt().coerceIn(0, sh - 1)
                val i = py * targetW + px
                val l = luma[iy * sw + ix].toInt() and 255
                out[i] = l / 255f
                if (chroma != null || rgb != null) {
                    val uv = frame.uv
                    val k = (iy / 4 * ((sw + 3) / 4) + ix / 4) * 2
                    val u = if (uv == null) 0 else (uv[k].toInt() and 255) - 128
                    val v = if (uv == null) 0 else (uv[k + 1].toInt() and 255) - 128
                    val r = (l + 1.402f * v).toInt().coerceIn(0, 255)
                    val g = (l - 0.344f * u - 0.714f * v).toInt().coerceIn(0, 255)
                    val b = (l + 1.772f * u).toInt().coerceIn(0, 255)
                    if (chroma != null) chroma[i] = (maxOf(r, g, b) - minOf(r, g, b)) / 255f
                    if (rgb != null) rgb[i] = (255 shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
        return out
    }

    /**
     * Pure on-device saliency & aesthetic composition scorer. Instant, offline, 100% free.
     */
    fun analyzeOnDevice(
        frame: PreviewLumaFrame,
        currentZoom: Float,
        currentRollDeg: Float,
    ): CompositionSuggestion {
        val w = 64
        val h = 84
        val grid = orientLumaToPortrait(frame, w, h)
        return analyzeNormalizedLumaGrid(grid, w, h, currentZoom, currentRollDeg)
    }

    fun analyzeNormalizedLumaGrid(
        grid: FloatArray,
        w: Int,
        h: Int,
        currentZoom: Float,
        currentRollDeg: Float,
    ): CompositionSuggestion {
        // 1. Exposure histogram analysis
        var sum = 0f
        var blown = 0
        var crushed = 0
        for (v in grid) {
            sum += v
            if (v > 0.92f) blown++
            if (v < 0.08f) crushed++
        }
        val meanLuma = sum / grid.size
        val blownRatio = blown.toFloat() / grid.size
        val crushedRatio = crushed.toFloat() / grid.size

        val evOffset = when {
            blownRatio > 0.16f || meanLuma > 0.72f -> -0.7f
            blownRatio > 0.08f || meanLuma > 0.62f -> -0.3f
            crushedRatio > 0.25f || meanLuma < 0.26f -> 0.7f
            crushedRatio > 0.15f || meanLuma < 0.36f -> 0.3f
            else -> 0.0f
        }

        // 2. Gradient + local contrast saliency map (Sobel magnitude * center-soft prior)
        val saliency = FloatArray(w * h)
        var maxSal = 1e-4f
        for (y in 1 until h - 1) {
            val ny = y.toFloat() / h
            for (x in 1 until w - 1) {
                val nx = x.toFloat() / w
                val gx = -grid[(y - 1) * w + (x - 1)] + grid[(y - 1) * w + (x + 1)] -
                    2f * grid[y * w + (x - 1)] + 2f * grid[y * w + (x + 1)] -
                    grid[(y + 1) * w + (x - 1)] + grid[(y + 1) * w + (x + 1)]
                val gy = -grid[(y - 1) * w + (x - 1)] - 2f * grid[(y - 1) * w + x] - grid[(y - 1) * w + (x + 1)] +
                    grid[(y + 1) * w + (x - 1)] + 2f * grid[(y + 1) * w + x] + grid[(y + 1) * w + (x + 1)]
                val edge = sqrt(gx * gx + gy * gy)
                val contrast = abs(grid[y * w + x] - meanLuma)
                val distCenter = hypot((nx - 0.5f).toDouble(), (ny - 0.5f).toDouble()).toFloat()
                val prior = (1.15f - distCenter * 0.55f).coerceIn(0.45f, 1.15f)
                val score = (edge * 0.65f + contrast * 0.35f) * prior
                saliency[y * w + x] = score
                if (score > maxSal) maxSal = score
            }
        }

        // 3. Weighted centroid and spread of top-salient pixels
        val thresh = maxSal * 0.42f
        var wx = 0f
        var wy = 0f
        var wSum = 0f
        for (y in 2 until h - 2) {
            for (x in 2 until w - 2) {
                val s = saliency[y * w + x]
                if (s >= thresh) {
                    val weight = s * s
                    wx += (x.toFloat() / w) * weight
                    wy += (y.toFloat() / h) * weight
                    wSum += weight
                }
            }
        }

        val cx = if (wSum > 0f) (wx / wSum).coerceIn(0.18f, 0.82f) else 0.5f
        val cy = if (wSum > 0f) (wy / wSum).coerceIn(0.18f, 0.82f) else 0.45f

        var varX = 0f
        var varY = 0f
        if (wSum > 0f) {
            for (y in 2 until h - 2) {
                for (x in 2 until w - 2) {
                    val s = saliency[y * w + x]
                    if (s >= thresh) {
                        val weight = s * s
                        val dx = x.toFloat() / w - cx
                        val dy = y.toFloat() / h - cy
                        varX += dx * dx * weight
                        varY += dy * dy * weight
                    }
                }
            }
        }
        val halfW = (if (wSum > 0f) sqrt(varX / wSum) * 1.45f else 0.22f).coerceIn(0.13f, 0.34f)
        val halfH = (if (wSum > 0f) sqrt(varY / wSum) * 1.45f else 0.24f).coerceIn(0.14f, 0.36f)
        val subjectBox = NormalizedBox(cx - halfW, cy - halfH, cx + halfW, cy + halfH).clamped()

        // 4. Choose nearest aesthetic anchor (Rule of Thirds intersections + balanced center-upper)
        val anchors = listOf(
            Pair(0.333f, 0.36f),
            Pair(0.667f, 0.36f),
            Pair(0.500f, 0.42f),
            Pair(0.333f, 0.62f),
            Pair(0.667f, 0.62f),
        )
        val bestAnchor = anchors.minByOrNull { (ax, ay) ->
            hypot((ax - subjectBox.centerX).toDouble(), (ay - subjectBox.centerY).toDouble())
        } ?: Pair(0.5f, 0.42f)

        // Recommend ideal zoom so subject fills ~44% of vertical frame cleanly
        val desiredHeight = 0.46f
        val zoomAdjust = (desiredHeight / subjectBox.height).coerceIn(0.85f, 1.9f)
        val targetZoom = (currentZoom * zoomAdjust).coerceIn(1.0f, 3.0f)

        val idealHalfW = (subjectBox.width * 0.5f * (targetZoom / currentZoom.coerceAtLeast(1f))).coerceIn(0.16f, 0.34f)
        val idealHalfH = (subjectBox.height * 0.5f * (targetZoom / currentZoom.coerceAtLeast(1f))).coerceIn(0.18f, 0.36f)
        val idealAnchorBox = NormalizedBox(
            bestAnchor.first - idealHalfW,
            bestAnchor.second - idealHalfH,
            bestAnchor.first + idealHalfW,
            bestAnchor.second + idealHalfH,
        ).clamped()

        val cue = buildCoachingCue(
            dx = bestAnchor.first - subjectBox.centerX,
            dy = bestAnchor.second - subjectBox.centerY,
            zoomDelta = targetZoom - currentZoom,
            rollDeg = currentRollDeg,
            evOffset = evOffset,
        )

        return CompositionSuggestion(
            subjectBox = subjectBox,
            idealAnchorBox = idealAnchorBox,
            targetZoom = targetZoom,
            evOffset = evOffset,
            targetRollDeg = 0f,
            cue = cue,
            sourceLabel = "On-Device AI",
        )
    }

    /**
     * Optional zero-retention Gemini Vision analysis when the user supplies their own API key.
     * Falls back seamlessly to on-device saliency if network or parsing fails.
     */
    suspend fun analyzeWithOptionalCloud(
        frame: PreviewLumaFrame,
        aspectRatio: AspectRatio,
        currentZoom: Float,
        currentRollDeg: Float,
        geminiApiKey: String,
    ): CompositionSuggestion = withContext(Dispatchers.IO) {
        val local = analyzeOnDevice(frame, currentZoom, currentRollDeg)
        if (geminiApiKey.isBlank()) return@withContext local

        return@withContext runCatching {
            val jpegBase64 = encodeLumaPreviewToJpegBase64(frame)
            val endpoint = URL(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$geminiApiKey",
            )
            val promptText = """
                Analyze this camera viewfinder frame (aspect ${aspectRatio.label}, current zoom ${"%.1f".format(currentZoom)}x, horizon roll ${"%.1f".format(currentRollDeg)} deg).
                Return ONLY valid JSON with keys:
                x_min (0..1), y_min (0..1), x_max (0..1), y_max (0..1) for the primary subject,
                target_zoom (1.0..3.0), ev_offset (-1.3..1.3), target_roll_deg (usually 0.0),
                and cue (max 7 words concise photography instruction, e.g. "Step closer and pan slightly left").
            """.trimIndent().replace("\n", " ")

            val body = """
                {
                  "contents": [{
                    "parts": [
                      {"text": ${json.encodeToString(kotlinx.serialization.serializer<String>(), promptText)}},
                      {"inline_data": {"mime_type": "image/jpeg", "data": "$jpegBase64"}}
                    ]
                  }],
                  "generationConfig": {
                    "response_mime_type": "application/json",
                    "temperature": 0.2
                  }
                }
            """.trimIndent()

            val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 8000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return@withContext local

            val rawResponse = conn.inputStream.bufferedReader().use { it.readText() }
            val root = json.parseToJsonElement(rawResponse).jsonObject
            val text = root["candidates"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("text")?.jsonPrimitive?.content ?: return@withContext local

            val parsed = json.decodeFromString<GeminiCompositionPayload>(text)
            val subject = NormalizedBox(parsed.x_min, parsed.y_min, parsed.x_max, parsed.y_max).clamped()
            val anchorX = if (subject.centerX < 0.44f) 0.333f else if (subject.centerX > 0.56f) 0.667f else 0.5f
            val anchorY = if (subject.centerY < 0.48f) 0.38f else 0.56f
            val ideal = NormalizedBox(
                anchorX - subject.width * 0.5f,
                anchorY - subject.height * 0.5f,
                anchorX + subject.width * 0.5f,
                anchorY + subject.height * 0.5f,
            ).clamped()

            CompositionSuggestion(
                subjectBox = subject,
                idealAnchorBox = ideal,
                targetZoom = parsed.target_zoom.coerceIn(1.0f, 3.0f),
                evOffset = parsed.ev_offset.coerceIn(-1.5f, 1.5f),
                targetRollDeg = parsed.target_roll_deg.coerceIn(-15f, 15f),
                cue = parsed.cue.ifBlank { local.cue },
                sourceLabel = "Gemini Vision",
            )
        }.getOrElse { local }
    }

    private fun buildCoachingCue(
        dx: Float,
        dy: Float,
        zoomDelta: Float,
        rollDeg: Float,
        evOffset: Float,
    ): String {
        val parts = mutableListOf<String>()
        if (abs(rollDeg) > 3.5f) {
            parts.add(if (rollDeg > 0f) "Tilt left to level" else "Tilt right to level")
        }
        if (abs(dx) > 0.06f) {
            parts.add(if (dx > 0f) "Pan slightly left" else "Pan slightly right")
        } else if (abs(dy) > 0.06f) {
            parts.add(if (dy > 0f) "Tilt slightly up" else "Tilt slightly down")
        }
        if (zoomDelta > 0.25f) {
            parts.add("Zoom in ${"%.1f".format(1f + zoomDelta)}x")
        }
        if (parts.isEmpty() && abs(evOffset) >= 0.3f) {
            parts.add(if (evOffset < 0f) "Taming highlights (${evOffset} EV)" else "Lifting exposure (+${evOffset} EV)")
        }
        return if (parts.isEmpty()) "Composition locked — hold steady" else parts.take(2).joinToString(" · ")
    }

    private fun encodeLumaPreviewToJpegBase64(frame: PreviewLumaFrame): String {
        val w = 240
        val h = 320
        val grid = orientLumaToPortrait(frame, w, h)
        val pixels = IntArray(w * h)
        for (i in grid.indices) {
            val v = (grid[i] * 255f).toInt().coerceIn(0, 255)
            pixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
        bmp.recycle()
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }
}
