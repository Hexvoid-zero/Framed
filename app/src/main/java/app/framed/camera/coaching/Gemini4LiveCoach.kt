package app.framed.camera.coaching

import android.graphics.Bitmap
import android.util.Base64
import app.framed.camera.camera.PreviewLumaFrame
import app.framed.camera.model.AspectRatio
import app.framed.camera.presets.FilmLookCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

@Serializable
data class LiveShotDirective(
    val subject_label: String = "focal point",
    val x_min: Float,
    val y_min: Float,
    val x_max: Float,
    val y_max: Float,
    val target_zoom: Float = 2.0f,
    val ev_offset: Float = 0.0f,
    val target_roll_deg: Float = 0.0f,
    val tip: String = "Center your subject cleanly in the frame.",
    val shot_score: Int = 78,          // 0..100 live aesthetic score
    val is_best_shot: Boolean = false, // true when frame is optimal to capture immediately
    val suggested_look: String = "clean",
)

enum class LiveConnectionStatus { IDLE, VISION, ON_DEVICE }

data class GeminiLiveCoachingOutput(
    val subjectLabel: String,
    val subjectBox: NormalizedBox,
    val idealAnchorBox: NormalizedBox,
    val targetZoom: Float,
    val evOffset: Float,
    val targetRollDeg: Float,
    val tip: String,
    val shotScore: Int,
    val isBestShot: Boolean,
    val suggestedLookId: String,
    val status: LiveConnectionStatus,
)


class Gemini4LiveCoach(private val apiKeyProvider: () -> String) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .callTimeout(1900, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun evaluateSingleBestFrame(
        frame: PreviewLumaFrame,
        zoom: Float,
        aspect: AspectRatio,
    ): GeminiLiveCoachingOutput = remoteFrame(frame, zoom, aspect) ?: localFrame(frame, zoom, aspect)

    suspend fun remoteFrame(frame: PreviewLumaFrame, zoom: Float, aspect: AspectRatio) =
        withContext(Dispatchers.IO) {
            val key = apiKeyProvider().trim()
            if (key.isBlank()) null else requestShot(key, frame, zoom, aspect, false)
        }

    suspend fun localFrame(frame: PreviewLumaFrame, zoom: Float, aspect: AspectRatio, professional: Boolean = false) =
        withContext(Dispatchers.Default) {
        val w = 180
        val h = (w / frame.uprightRatio).toInt().coerceAtLeast(12)
        val chroma = FloatArray(w * h)
        val rgb = IntArray(w * h)
        val grid = CompositionAnalyzer.orientLumaToPortrait(frame, w, h, chroma = chroma, rgb = rgb)
        val box = CompositionSearch.find(grid, w, h, aspect, hidden = false, chroma = chroma, professional = professional)
            ?: CompositionSearch.fit(0.5f, 0.5f, 1f, frame.uprightRatio, aspect)
        var sum = 0f
        var sumSq = 0f
        var saturation = 0f
        val samples = ArrayList<Int>()
        var highlights = 0
        var count = 0
        for (y in (box.top * h).toInt() until (box.bottom * h).toInt()) {
            for (x in (box.left * w).toInt() until (box.right * w).toInt()) {
                val v = grid[y * w + x]
                sum += v
                sumSq += v * v
                saturation += chroma[y * w + x]
                if (count % 31 == 0) samples.add(rgb[y * w + x])
                if (v > 0.92f) highlights++
                count++
            }
        }
        val ev = when {
            highlights > count * 0.12f || sum > count * 0.7f -> -0.7f
            highlights > count * 0.05f -> -0.3f
            sum < count * 0.26f -> 0.7f
            sum < count * 0.36f -> 0.3f
            else -> 0f
        }
        val mean = sum / count
        val deviation = kotlin.math.sqrt((sumSq / count - mean * mean).coerceAtLeast(0f))
        val film = FilmLookCatalog.rankForScene(samples.toIntArray(), mean, deviation, saturation / count).first
        GeminiLiveCoachingOutput(
            "Best frame", box, box, zoom / maxOf(box.width, box.height),
            ev, 0f, "Keep the subject inside the frame", 76, false, film, LiveConnectionStatus.ON_DEVICE,
        )
    }

    suspend fun evaluateProfessionalShot(
        frame: PreviewLumaFrame,
        zoom: Float,
        aspect: AspectRatio,
    ): GeminiLiveCoachingOutput = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isNotBlank()) {
            val pro = requestShot(apiKey, frame, zoom, aspect, true)
            if (pro != null) {
                // A near-full suggestion can miss a stronger detail in a crowded scene.
                if (pro.targetZoom < zoom * 1.15f) {
                    val alternative = localFrame(frame, zoom, aspect, professional = true)
                    if (alternative.targetZoom >= zoom * 1.8f) return@withContext alternative
                }
                return@withContext pro
            }
        }
        localFrame(frame, zoom, aspect, professional = true)
    }

    private fun requestShot(
        apiKey: String,
        frame: PreviewLumaFrame,
        zoom: Float,
        aspect: AspectRatio,
        professional: Boolean = false,
    ): GeminiLiveCoachingOutput? {
        return runCatching {
            val b64 = encodePreviewFrameBase64(frame, (frame.uprightRatio * 640).toInt(), 640)
            val instruction = if (professional) PRO_SHOT_INSTRUCTION else SYSTEM_INSTRUCTION
            val prompt = instruction +
                " Compare wide, medium and tight crops. Prefer one recognizable, intact subject with breathing room." +
                " Avoid empty foreground, cut-off vehicles, poles crossing subjects, or tangled foliage against blank sky." +
                " Current zoom=${"%.2f".format(zoom)}x, aspect=${aspect.label}. Film menu: ${FilmLookCatalog.aiMenu}"
            val bodyJson = """
                {
                  "contents": [{
                    "parts": [
                      {"text": ${json.encodeToString(kotlinx.serialization.serializer<String>(), prompt)}},
                      {"inline_data": {"mime_type": "image/jpeg", "data": "$b64"}}
                    ]
                  }],
                  "generationConfig": {
                    "response_mime_type": "application/json",
                    "responseSchema": {
                      "type": "OBJECT",
                      "properties": {
                        "subject_label": {"type":"STRING"},
                        "x_min": {"type":"NUMBER"}, "y_min": {"type":"NUMBER"},
                        "x_max": {"type":"NUMBER"}, "y_max": {"type":"NUMBER"},
                        "target_zoom": {"type":"NUMBER"}, "target_roll_deg": {"type":"NUMBER"},
                        "ev_offset": {"type":"NUMBER"}, "tip": {"type":"STRING"},
                        "suggested_look": {"type":"STRING"}
                      },
                      "required": ["subject_label","x_min","y_min","x_max","y_max","ev_offset","target_roll_deg","tip"]
                    }
                  }
                }
            """.trimIndent()

            val url =
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent"
            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val raw = resp.body?.string() ?: return null
                val root = json.parseToJsonElement(raw).jsonObject
                val text = root["candidates"]?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("text")?.jsonPrimitive?.content ?: return null
                parseDirectiveJson(text, frame.uprightRatio, zoom, aspect, professional)
            }
        }.getOrNull()
    }

    internal fun parseDirectiveJson(
        rawText: String,
        sourceRatio: Float, zoom: Float, aspect: AspectRatio, professional: Boolean,
    ): GeminiLiveCoachingOutput? {
        val start = rawText.indexOf('{')
        val end = rawText.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val slice = rawText.substring(start, end + 1)
        val d = runCatching { json.decodeFromString<LiveShotDirective>(slice) }.getOrNull() ?: return null

        if (d.x_min !in 0f..1f || d.y_min !in 0f..1f || d.x_max !in 0f..1f || d.y_max !in 0f..1f ||
            d.x_max - d.x_min < 0.08f || d.y_max - d.y_min < 0.08f) return null
        val raw = NormalizedBox(d.x_min, d.y_min, d.x_max, d.y_max)
        val bounds = CompositionSearch.fit(0.5f, 0.5f, 1f, sourceRatio, aspect)
        val fraction = maxOf(raw.width / bounds.width, raw.height / bounds.height).coerceIn(if (professional) 0.30f else 0.36f, 1f)
        val subject = CompositionSearch.fit(raw.centerX, raw.centerY, fraction, sourceRatio, aspect)
        // Aesthetic ideal anchor: align subject cleanly onto nearest balanced third or center
        val anchorX = when {
            subject.centerX < 0.42f -> 0.36f
            subject.centerX > 0.58f -> 0.64f
            else -> 0.50f
        }
        val anchorY = when {
            subject.centerY < 0.44f -> 0.42f
            subject.centerY > 0.58f -> 0.54f
            else -> 0.48f
        }
        val ideal = NormalizedBox(
            anchorX - subject.width * 0.5f,
            anchorY - subject.height * 0.5f,
            anchorX + subject.width * 0.5f,
            anchorY + subject.height * 0.5f,
        ).clamped()

        return GeminiLiveCoachingOutput(
            subjectLabel = d.subject_label.trim().take(26).ifBlank { "main subject" },
            subjectBox = subject,
            idealAnchorBox = ideal,
            targetZoom = zoom / fraction,
            evOffset = d.ev_offset.coerceIn(-1.5f, 1.5f),
            targetRollDeg = d.target_roll_deg.coerceIn(-12f, 12f),
            tip = d.tip.trim().take(68).ifBlank { "Hold steady and align inside the frame." },
            shotScore = d.shot_score.coerceIn(0, 100),
            isBestShot = d.is_best_shot || d.shot_score >= 88,
            suggestedLookId = FilmLookCatalog.resolveId(d.suggested_look),
            status = LiveConnectionStatus.VISION,
        )
    }

    private fun encodePreviewFrameBase64(frame: PreviewLumaFrame, w: Int, h: Int): String {
        val pixels = IntArray(w * h)
        CompositionAnalyzer.orientLumaToPortrait(frame, w, h, rgb = pixels)
        val bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 78, baos)
        bmp.recycle()
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        private val PRO_SHOT_INSTRUCTION = """
            You are an editorial photographer.
            Inspect the entire viewfinder image and select the SINGLE most professional, gallery-worthy,
            magazine-cover photograph hidden inside this frame.
            Prioritize dramatic leading lines, clean subject isolation, negative space, golden-ratio balance,
            removing distracting edges, and ideal tonal exposure.
            Respond ONLY with raw JSON (no markdown fences) matching:
            {"subject_label":"2-3 word editorial subject title","x_min":0.22,"y_min":0.18,"x_max":0.76,"y_max":0.82,"target_zoom":2.2,"ev_offset":-0.3,"target_roll_deg":0.0,"tip":"Short 5-8 word editorial critique of why this frame wins.","shot_score":96,"is_best_shot":true,"suggested_look":"harbor"}
            Rules:
            - x_min,y_min,x_max,y_max MUST tightly frame the single most professional sub-composition in the image (requested aspect, long side at least 30%).
            - target_zoom should zoom in cleanly (1.0..4.5) to isolate the hero composition without clipping key structure.
            - ev_offset (-1.0..1.0) should protect bright skies/highlights for rich cinematic contrast.
            - Choose the editorial stock ID from the film menu.
        """.trimIndent()

        private val SYSTEM_INSTRUCTION = """
            You are Framed's real-time editorial photography director.
            Find the strongest photograph inside this scene. Evaluate light, reflections, people,
            symmetry, leading lines and contrast. Return the complete ideal crop at the requested
            aspect ratio in normalized top-left coordinates. Preserve headroom and lead space,
            favor thirds or balanced symmetry, and exclude edge clutter and blown highlights.
            Recommend exposure compensation in EV and a horizon roll target in degrees (normally zero).
            Respond ONLY with raw JSON (no markdown fences) matching:
            {"subject_label":"2-3 word lowercase subject name like 'gnarled front tree' or 'stone bridge'","x_min":0.25,"y_min":0.22,"x_max":0.72,"y_max":0.78,"target_zoom":2.0,"ev_offset":0.0,"target_roll_deg":0.0,"tip":"Short 5-8 word artistic photography tip like 'Isolate the tree against the house.'","shot_score":84,"is_best_shot":false,"suggested_look":"harbor"}
            Rules:
            - x_min,y_min,x_max,y_max are normalized 0..1 coordinates of the ideal target crop box.
            - target_zoom should be one of 0.5, 1.0, 2.0, 4.5, or intermediate value so the subject fills the frame dramatically.
            - Set is_best_shot=true and shot_score>=90 ONLY when the current frame already fills the ideal composition cleanly, is balanced, and level.
            - Choose the best stock ID from the film menu.
        """.trimIndent()
    }
}
