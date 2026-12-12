package app.framed.camera.editing

import android.graphics.Bitmap
import android.util.Base64
import app.framed.camera.model.BorderStyle
import app.framed.camera.model.ColorParams
import app.framed.camera.model.ColorWheelGrade
import app.framed.camera.model.EditRecipe
import app.framed.camera.model.EffectsParams
import app.framed.camera.model.FinishParams
import app.framed.camera.model.HslAdjustment
import app.framed.camera.model.HslChannel
import app.framed.camera.model.LightParams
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
import kotlin.math.abs
import kotlin.math.roundToInt

data class ProGradeProposal(
    val id: String,
    val title: String,
    val badge: String,
    val rationale: String,
    val summaryTags: String,
    val recipe: EditRecipe,
    val isFromGemini: Boolean,
)

@Serializable
private data class AiProGradePayload(
    val title: String = "AI Master",
    val rationale: String = "Balanced dynamic range, refined color harmony, and natural film depth.",
    val film_look_id: String = "harbor",
    val look_intensity: Float = 0.85f,
    val exposure: Float = 0.0f,
    val contrast: Float = 0.14f,
    val highlights: Float = -0.22f,
    val shadows: Float = 0.16f,
    val whites: Float = 0.08f,
    val blacks: Float = -0.08f,
    val fade: Float = 0.05f,
    val temperature: Float = 0.04f,
    val tint: Float = 0.0f,
    val saturation: Float = -0.04f,
    val vibrance: Float = 0.14f,
    val shadow_hue_deg: Float = 205f,
    val shadow_sat: Float = 0.12f,
    val highlight_hue_deg: Float = 42f,
    val highlight_sat: Float = 0.12f,
    val green_sat: Float = -0.14f,
    val blue_sat: Float = -0.08f,
    val orange_lum: Float = 0.06f,
    val grain_amount: Float = 0.18f,
    val grain_size: Float = 0.40f,
    val halation: Float = 0.14f,
    val glow: Float = 0.10f,
    val vignette: Float = 0.16f,
    val sharpen: Float = 0f,
    val denoise: Float = 0f,
    val color_noise: Float = 0f,
    val texture: Float = 0f,
    val clarity: Float = 0f,
    val dehaze: Float = 0f,
    val midtones: Float = 0f,
    val rolloff: Float = 0f,
    val bypass: Float = 0f,
    val sepia: Float = 0f,
    val prism: Float = 0f,
    val spotlight: Float = 0f,
    val mist: Float = 0f,
    val edge_light: Float = 0f,
    val border_style: String = "",
)

@Serializable
private data class AiProGradeResponse(
    val master: AiProGradePayload = AiProGradePayload(),
    val editorial: AiProGradePayload? = null,
    val gallery: AiProGradePayload? = null,
)

/**
 * Gemini 4 AI Colorist & Retoucher for the Editor's "Pro" section.
 * Inspects the actual photo pixels and generates 3 complete, non-destructive professional
 * recipes (AI Master, Editorial, Gallery) combining Film Look, Light, Color/HSL/Wheels,
 * Effects (Grain/Halation/Glow/Vignette), and Print Border.
 * Includes a smart image-adaptive histogram fallback when offline.
 */
object AiProGradeEngine {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val client = OkHttpClient.Builder()
        .callTimeout(6, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun generateProGrades(
        sourceBitmap: Bitmap,
        currentFinish: FinishParams,
        apiKey: String,
        localProposals: List<ProGradeProposal>,
    ): List<ProGradeProposal> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isBlank()) return@withContext localProposals

        val geminiProposals = runCatching {
            val b64 = encodeBitmapForVision(sourceBitmap, maxEdge = 640)
            val bodyJson = """
                {
                  "contents": [{
                    "parts": [
                      {"text": ${json.encodeToString(kotlinx.serialization.serializer<String>(), COLORIST_PROMPT)}},
                      {"inline_data": {"mime_type": "image/jpeg", "data": "$b64"}}
                    ]
                  }],
                  "generationConfig": {
                    "response_mime_type": "application/json",
                    "temperature": 0.3
                  }
                }
            """.trimIndent()

            val url =
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent"
            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", trimmedKey)
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val raw = resp.body?.string() ?: return@runCatching null
                val root = json.parseToJsonElement(raw).jsonObject
                val text = root["candidates"]?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("text")?.jsonPrimitive?.content ?: return@runCatching null
                parseProposalsJson(text, currentFinish)
            }
        }.getOrNull()

        return@withContext if (!geminiProposals.isNullOrEmpty()) geminiProposals else localProposals
    }

    internal fun parseProposalsJson(
        rawText: String,
        currentFinish: FinishParams,
    ): List<ProGradeProposal>? {
        val start = rawText.indexOf('{')
        val end = rawText.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val slice = rawText.substring(start, end + 1)
        val parsed = runCatching { json.decodeFromString<AiProGradeResponse>(slice) }.getOrNull() ?: return null

        val list = mutableListOf<ProGradeProposal>()
        list.add(
            payloadToProposal(
                id = "ai_master",
                badge = "BEST",
                fallbackTitle = "AI Master",
                payload = parsed.master,
                currentFinish = currentFinish,
                isFromGemini = true,
            ),
        )
        parsed.editorial?.let { ed ->
            list.add(
                payloadToProposal(
                    id = "ai_editorial",
                    badge = "CINEMA",
                    fallbackTitle = "Editorial",
                    payload = ed,
                    currentFinish = currentFinish,
                    isFromGemini = true,
                ),
            )
        }
        parsed.gallery?.let { gal ->
            list.add(
                payloadToProposal(
                    id = "ai_gallery",
                    badge = "PRINT",
                    fallbackTitle = "Gallery",
                    payload = gal,
                    currentFinish = currentFinish,
                    isFromGemini = true,
                ),
            )
        }
        return list
    }

    private fun payloadToProposal(
        id: String,
        badge: String,
        fallbackTitle: String,
        payload: AiProGradePayload,
        currentFinish: FinishParams,
        isFromGemini: Boolean,
    ): ProGradeProposal {
        val lookId = FilmLookCatalog.resolveId(payload.film_look_id, "harbor")
        val preset = FilmLookCatalog.byId(lookId)
        val border = normalizeBorder(payload.border_style, currentFinish.borderStyle)

        val light = LightParams(
            exposure = payload.exposure.coerceIn(-0.9f, 0.9f),
            contrast = payload.contrast.coerceIn(-0.35f, 0.45f),
            highlights = payload.highlights.coerceIn(-0.75f, 0.45f),
            shadows = payload.shadows.coerceIn(-0.45f, 0.65f),
            whites = payload.whites.coerceIn(-0.35f, 0.35f),
            blacks = payload.blacks.coerceIn(-0.40f, 0.30f),
            fade = payload.fade.coerceIn(0f, 0.24f),
            temperature = payload.temperature.coerceIn(-0.45f, 0.45f),
            sharpen = payload.sharpen.coerceIn(0f, 0.55f),
            denoise = payload.denoise.coerceIn(0f, 0.6f),
            colorNoise = payload.color_noise.coerceIn(0f, 0.75f),
            texture = payload.texture.coerceIn(-0.25f, 0.4f),
            clarity = payload.clarity.coerceIn(-0.25f, 0.4f),
            dehaze = payload.dehaze.coerceIn(-0.18f, 0.35f),
            midtones = payload.midtones.coerceIn(-0.35f, 0.35f),
            rolloff = payload.rolloff.coerceIn(0f, 0.8f),
            tint = payload.tint.coerceIn(-0.25f, 0.25f),
        )

        val color = ColorParams(
            hsl = HslChannel.entries.associateWith { ch ->
                when (ch) {
                    HslChannel.GREEN -> HslAdjustment(saturation = payload.green_sat.coerceIn(-0.55f, 0.35f))
                    HslChannel.BLUE -> HslAdjustment(saturation = payload.blue_sat.coerceIn(-0.50f, 0.35f))
                    HslChannel.ORANGE -> HslAdjustment(luminance = payload.orange_lum.coerceIn(-0.25f, 0.30f))
                    else -> HslAdjustment()
                }
            },
            shadowsWheel = ColorWheelGrade(
                hueDeg = ((payload.shadow_hue_deg % 360f) + 360f) % 360f,
                saturation = payload.shadow_sat.coerceIn(0f, 0.30f),
            ),
            highlightsWheel = ColorWheelGrade(
                hueDeg = ((payload.highlight_hue_deg % 360f) + 360f) % 360f,
                saturation = payload.highlight_sat.coerceIn(0f, 0.28f),
            ),
            saturation = payload.saturation.coerceIn(-0.35f, 0.30f),
            vibrance = payload.vibrance.coerceIn(-0.20f, 0.38f),
        )

        val effects = EffectsParams(
            grainAmount = payload.grain_amount.coerceIn(0f, 0.45f),
            grainSize = payload.grain_size.coerceIn(0.25f, 0.65f),
            halation = payload.halation.coerceIn(0f, 0.45f),
            glow = payload.glow.coerceIn(0f, 0.32f),
            bypass = payload.bypass.coerceIn(0f, 0.32f),
            sepia = payload.sepia.coerceIn(0f, 0.35f),
            prism = payload.prism.coerceIn(0f, 0.08f),
            spotlight = payload.spotlight.coerceIn(0f, 0.35f),
            mist = payload.mist.coerceIn(0f, 0.18f),
            edgeLight = payload.edge_light.coerceIn(0f, 0.2f),
            vignette = payload.vignette.coerceIn(0f, 0.36f),
        )

        val recipe = EditRecipe(
            filmLookId = lookId,
            lookIntensity = payload.look_intensity.coerceIn(0.45f, 1.0f),
            light = light,
            color = color,
            effects = effects,
            finish = currentFinish.copy(borderStyle = border),
        )

        val tags = buildList {
            add(preset.code)
            if (abs(light.exposure) >= 0.08f) add("%+.1f EV".format(light.exposure))
            if (light.sharpen >= 0.15f) add("Detail")
            if (light.denoise >= 0.2f) add("Denoise")
            if (effects.halation >= 0.12f) add("Halation")
            if (effects.grainAmount >= 0.14f) add("Grain")
            add(border.displayName)
        }.take(4).joinToString(" · ")

        return ProGradeProposal(
            id = id,
            title = payload.title.trim().take(18).ifBlank { fallbackTitle },
            badge = badge,
            rationale = payload.rationale.trim().take(90)
                .ifBlank { "AI-tuned look, light balance, color grading, and analog depth." },
            summaryTags = tags,
            recipe = recipe,
            isFromGemini = isFromGemini,
        )
    }

    /**
     * Intelligent image-adaptive offline Pro retoucher that inspects actual RGB histogram,
     * clipping ratios, color temperature cast, and saturation to compute tailored grades.
     */
    fun buildHistogramAdaptiveFallback(
        bitmap: Bitmap,
        currentFinish: FinishParams,
    ): List<ProGradeProposal> {
        val sampleW = 64
        val sampleH = 64
        val scaled = Bitmap.createScaledBitmap(bitmap, sampleW, sampleH, true)
        val pixels = IntArray(sampleW * sampleH)
        scaled.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)
        if (scaled !== bitmap) scaled.recycle()

        return gradesForPixels(pixels, currentFinish)
    }

    internal fun gradesForPixels(pixels: IntArray, currentFinish: FinishParams): List<ProGradeProposal> {
        require(pixels.isNotEmpty())
        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        var sumLum = 0f
        var sumLumSq = 0f
        var blown = 0
        var crushed = 0
        var sumSat = 0f

        for (p in pixels) {
            val r = ((p shr 16) and 0xFF) / 255f
            val g = ((p shr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
            sumR += r; sumG += g; sumB += b
            sumLum += lum
            sumLumSq += lum * lum
            if (lum > 0.88f) blown++
            if (lum < 0.12f) crushed++
            val mx = maxOf(r, g, b)
            val mn = minOf(r, g, b)
            sumSat += (mx - mn)
        }

        val n = pixels.size.toFloat()
        val meanLum = sumLum / n
        val stdLum = kotlin.math.sqrt((sumLumSq / n - meanLum * meanLum).coerceAtLeast(0f))
        val meanR = sumR / n
        val meanB = sumB / n
        val meanSat = sumSat / n
        val blownRatio = blown / n
        val crushedRatio = crushed / n

        // Compute adaptive corrections
        val expCorr = ((0.47f - meanLum) * 1.15f).coerceIn(-0.45f, 0.55f)
        val highCorr = (-0.18f - blownRatio * 1.1f).coerceIn(-0.60f, -0.10f)
        val shadCorr = (0.12f + crushedRatio * 0.9f).coerceIn(0.06f, 0.45f)
        val contrastCorr = if (stdLum < 0.20f) 0.24f else 0.12f
        // Gently neutralize strong color casts while keeping warm/cool mood
        val tempCorr = ((meanB - meanR) * 0.45f + 0.04f).coerceIn(-0.22f, 0.22f)
        val vibCorr = if (meanSat < 0.18f) 0.22f else 0.10f

        val isLowLight = meanLum < 0.34f
        val hazy = stdLum < 0.16f && meanLum > 0.4f
        val choices = FilmLookCatalog.rankForScene(pixels, meanLum, stdLum, meanSat)
        val masterLook = choices.first
        val editorialLook = choices.second

        val master = payloadToProposal(
            id = "ai_master",
            badge = "BEST",
            fallbackTitle = "AI Master",
            payload = AiProGradePayload(
                title = "AI Master",
                rationale = "Adaptive exposure (${"%+.1f".format(expCorr)} EV), highlight recovery, balanced tone curve & ${masterLook.uppercase()} film.",
                film_look_id = masterLook,
                look_intensity = 0.80f,
                sharpen = if (isLowLight) 0.13f else 0.28f,
                denoise = if (isLowLight) 0.36f else 0.08f,
                color_noise = if (isLowLight) 0.55f else 0.12f,
                dehaze = if (hazy) 0.16f else 0f,
                clarity = if (hazy) 0.18f else 0.08f,
                texture = if (isLowLight) 0f else 0.09f,
                midtones = expCorr * 0.28f,
                rolloff = (blownRatio * 2f + 0.15f).coerceAtMost(0.65f),
                exposure = expCorr,
                contrast = contrastCorr,
                highlights = highCorr,
                shadows = shadCorr,
                whites = 0.08f,
                blacks = -0.08f,
                fade = 0.05f,
                temperature = tempCorr,
                vibrance = vibCorr,
                grain_amount = 0f,
                halation = if (isLowLight) 0.08f else 0f,
                glow = 0f,
                vignette = 0.16f,
                border_style = "specs",
            ),
            currentFinish = currentFinish,
            isFromGemini = false,
        )

        val editorial = payloadToProposal(
            id = "ai_editorial",
            badge = "CINEMA",
            fallbackTitle = "Editorial",
            payload = AiProGradePayload(
                title = "Editorial",
                rationale = "Moody magazine contrast with cool slate shadows, warm highlights & subtle halation.",
                film_look_id = editorialLook,
                bypass = if (meanSat > 0.23f) 0.16f else 0.04f,
                spotlight = 0.12f,
                mist = if (blownRatio < 0.02f && !isLowLight) 0.06f else 0f,
                clarity = 0.12f,
                color_noise = if (isLowLight) 0.4f else 0f,
                look_intensity = 0.94f,
                exposure = (expCorr - 0.08f).coerceIn(-0.55f, 0.45f),
                contrast = (contrastCorr + 0.10f).coerceAtMost(0.36f),
                highlights = (highCorr - 0.08f).coerceAtLeast(-0.65f),
                shadows = (shadCorr * 0.7f),
                blacks = -0.14f,
                fade = 0.08f,
                temperature = -0.08f,
                saturation = -0.10f,
                vibrance = 0.12f,
                shadow_hue_deg = 205f,
                shadow_sat = 0.18f,
                highlight_hue_deg = 38f,
                highlight_sat = 0.14f,
                grain_amount = 0.24f,
                halation = 0.24f,
                glow = 0.14f,
                vignette = 0.24f,
                border_style = "specs",
            ),
            currentFinish = currentFinish,
            isFromGemini = false,
        )

        val gallery = payloadToProposal(
            id = "ai_gallery",
            badge = "PRINT",
            fallbackTitle = "Monochrome Pro",
            payload = AiProGradePayload(
                title = "Gallery Press",
                rationale = "A fine-art print with defined texture and softer bright tones.",
                film_look_id = choices.third,
                texture = 0.17f,
                sharpen = 0.18f,
                rolloff = 0.30f,
                edge_light = if (crushedRatio > 0.1f) 0.14f else 0f,
                sepia = if (meanR > meanB + 0.08f) 0.14f else 0f,
                look_intensity = 1.0f,
                exposure = expCorr,
                contrast = 0.28f,
                highlights = highCorr,
                shadows = shadCorr,
                whites = 0.14f,
                blacks = -0.16f,
                fade = 0.04f,
                grain_amount = 0.28f,
                halation = 0.08f,
                glow = 0.08f,
                vignette = 0.22f,
                border_style = "white",
            ),
            currentFinish = currentFinish,
            isFromGemini = false,
        )

        return listOf(master, editorial, gallery)
    }

    private fun normalizeBorder(raw: String, fallback: BorderStyle): BorderStyle = when (raw.lowercase().trim()) {
        "plain" -> BorderStyle.PLAIN
        "white" -> BorderStyle.WHITE
        "paper" -> BorderStyle.PAPER
        "black" -> BorderStyle.BLACK
        "negative" -> BorderStyle.NEGATIVE
        "specs" -> BorderStyle.SPECS
        else -> fallback
    }

    private fun encodeBitmapForVision(src: Bitmap, maxEdge: Int): String {
        val scale = (maxEdge.toFloat() / maxOf(src.width, src.height).coerceAtLeast(1)).coerceAtMost(1f)
        val w = (src.width * scale).roundToInt().coerceAtLeast(1)
        val h = (src.height * scale).roundToInt().coerceAtLeast(1)
        val resized = if (scale < 0.99f) Bitmap.createScaledBitmap(src, w, h, true) else src
        val baos = ByteArrayOutputStream()
        resized.compress(Bitmap.CompressFormat.JPEG, 82, baos)
        if (resized !== src) resized.recycle()
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    private val COLORIST_PROMPT = """
        You are an elite Leica & Vogue master photo colorist running on Gemini 4.
        Inspect this photograph's lighting, exposure, sky/skin tones, contrast, and mood, and create 3 complete,
        non-destructive professional edit recipes so the photo looks as publication-grade and professional as possible:
        1) "master": Your #1 most natural, stunning, balanced professional master grade tailored specifically to this image.
        2) "editorial": A cinematic, moody magazine-grade color look with refined split-toning and halation.
        3) "gallery": A timeless fine-art print grade (can be crisp archival color OR rich monochrome "press" if it elevates the photo).

        Return ONLY valid JSON (no markdown) with keys "master", "editorial", "gallery", each containing:
        {
          "title": "Short 2-word name (e.g. Golden Hour, Moody Slate, Fine Press)",
          "rationale": "One crisp sentence (max 12 words) explaining why this grade makes the photo look professional.",
          "film_look_id": choose an ID from the menu below,
          "look_intensity": 0.65..1.0,
          "exposure": -0.6..0.6,
          "contrast": -0.15..0.35,
          "highlights": -0.65..0.25,
          "shadows": -0.25..0.55,
          "whites": -0.2..0.25,
          "blacks": -0.3..0.15,
          "fade": 0.0..0.16,
          "temperature": -0.35..0.35,
          "tint": -0.15..0.15,
          "saturation": -0.25..0.20,
          "vibrance": 0.0..0.30,
          "shadow_hue_deg": 0..360,
          "shadow_sat": 0.0..0.24,
          "highlight_hue_deg": 0..360,
          "highlight_sat": 0.0..0.22,
          "green_sat": -0.40..0.20,
          "blue_sat": -0.35..0.20,
          "orange_lum": -0.15..0.20,
          "grain_amount": 0.0..0.34,
          "grain_size": 0.30..0.55,
          "halation": 0.0..0.35,
          "glow": 0.0..0.24,
          "vignette": 0.06..0.28,
          "border_style": one of ["specs","white","paper","black","negative","plain"]
        }
        Choose different films from this menu of IDs and descriptions. Return just the ID in film_look_id.
        ${FilmLookCatalog.aiMenu}
        Optional numeric fields inside each grade (omit unused fields):
        sharpen 0..0.55, denoise 0..0.6, color_noise 0..0.75, texture and clarity -0.25..0.4,
        dehaze -0.18..0.35, midtones -0.35..0.35, rolloff 0..0.8 for strong highlights.
        For creative grades only: bypass 0..0.32 (bleach bypass), sepia 0..0.35, prism 0..0.08,
        spotlight 0..0.35, mist 0..0.18, edge_light 0..0.20. Preserve edges and natural skin.
        Avoid adding grain to noisy images, sharpening flat areas or using haze in the master.
    """.trimIndent()
}
