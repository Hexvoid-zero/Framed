package app.framed.camera.presets

import android.graphics.Bitmap
import app.framed.camera.model.ColorParams
import app.framed.camera.model.ColorWheelGrade
import app.framed.camera.model.CurvePoint
import app.framed.camera.model.EditRecipe
import app.framed.camera.model.EffectsParams
import app.framed.camera.model.FinishParams
import app.framed.camera.model.HslAdjustment
import app.framed.camera.model.HslChannel
import app.framed.camera.model.LightParams
import app.framed.camera.model.ToneCurve
import kotlin.math.pow

/**
 * Handcrafted, 100% free film emulation stocks matching the editorial looks
 * shown in the reference video (SIENNA, ARCHIVE, CLEAN, HARBOR, DUSK, PRESS)
 * plus signature analog classics.
 */
data class FilmLookPreset(
    val id: String,
    val code: String,
    val name: String,
    val tagline: String,
    val isoBadge: String,
    val swatchColors: List<Long>,
    val isMonochrome: Boolean = false,
    val defaultLight: LightParams = LightParams(),
    val defaultColor: ColorParams = ColorParams(),
    val defaultEffects: EffectsParams = EffectsParams(),
    val lutTransform: (r: Float, g: Float, b: Float) -> Triple<Float, Float, Float>,
) {
    val category: String get() = when {
        isMonochrome -> "Mono"
        id in setOf("linen", "petal", "pearl", "clay", "sienna") -> "Portrait"
        id in setOf("cedar", "fern", "reef", "alpine", "verdant_160", "frost") -> "Nature"
        id in setOf("ochre", "honey", "ember", "solis_400") -> "Sunset"
        id in setOf("lilac", "metro", "signal", "indigo", "velvet", "lunar", "dusk") -> "Night"
        else -> "Classic"
    }

    fun toRecipe(existingFinish: FinishParams): EditRecipe = EditRecipe(
        filmLookId = id,
        lookIntensity = 1.0f,
        light = defaultLight,
        color = defaultColor,
        effects = defaultEffects,
        finish = existingFinish,
    )
}

object FilmLookCatalog {
    const val LUT_SIZE = 33

    val presets: List<FilmLookPreset> = listOf(
        FilmLookPreset(
            id = "sienna",
            code = "SIENNA",
            name = "Sienna",
            tagline = "Warm golden terracotta negative",
            isoBadge = "400",
            swatchColors = listOf(0xFF9C5736, 0xFFD99559, 0xFFF3D5A8),
            defaultLight = LightParams(
                exposure = 0.08f,
                contrast = 0.12f,
                highlights = -0.20f,
                shadows = 0.14f,
                fade = 0.06f,
                temperature = 0.22f,
                tint = 0.05f,
            ),
            defaultColor = ColorParams(
                shadowsWheel = ColorWheelGrade(hueDeg = 205f, saturation = 0.10f),
                highlightsWheel = ColorWheelGrade(hueDeg = 38f, saturation = 0.18f),
                vibrance = 0.14f,
                hsl = HslChannel.entries.associateWith { ch ->
                    when (ch) {
                        HslChannel.GREEN -> HslAdjustment(hue = -0.18f, saturation = -0.18f, luminance = -0.05f)
                        HslChannel.ORANGE -> HslAdjustment(hue = 0.06f, saturation = 0.12f, luminance = 0.06f)
                        else -> HslAdjustment()
                    }
                },
            ),
            defaultEffects = EffectsParams(
                grainAmount = 0.22f,
                grainSize = 0.42f,
                halation = 0.16f,
                glow = 0.10f,
                vignette = 0.14f,
            ),
            lutTransform = { r, g, b ->
                val r1 = softShoulder(r * 1.07f + 0.015f * (1f - r))
                val g1 = softShoulder(g * 1.01f + 0.008f * (1f - g))
                val b1 = softShoulder(b * 0.90f + 0.020f * (1f - b) * (1f - b))
                Triple(r1.coerceIn(0f, 1f), g1.coerceIn(0f, 1f), b1.coerceIn(0f, 1f))
            },
        ),
        FilmLookPreset(
            id = "archive",
            code = "ARCHIVE",
            name = "Archive",
            tagline = "Muted vintage print stock",
            isoBadge = "160",
            swatchColors = listOf(0xFF5D5445, 0xFFA69478, 0xFFE3D8C5),
            defaultLight = LightParams(
                contrast = -0.04f,
                highlights = -0.24f,
                shadows = 0.18f,
                fade = 0.18f,
                temperature = 0.18f,
                tint = 0.04f,
            ),
            defaultColor = ColorParams(
                shadowsWheel = ColorWheelGrade(hueDeg = 92f, saturation = 0.12f),
                highlightsWheel = ColorWheelGrade(hueDeg = 44f, saturation = 0.16f),
                saturation = -0.20f,
            ),
            defaultEffects = EffectsParams(
                grainAmount = 0.30f,
                grainSize = 0.50f,
                glow = 0.16f,
                dust = 0.10f,
                vignette = 0.22f,
            ),
            lutTransform = { r, g, b ->
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                val dr = lum * 0.26f + r * 0.74f
                val dg = lum * 0.26f + g * 0.74f
                val db = lum * 0.30f + b * 0.70f
                Triple(
                    softShoulder(dr * 1.04f + 0.025f),
                    softShoulder(dg * 1.00f + 0.022f),
                    softShoulder(db * 0.88f + 0.032f),
                )
            },
        ),
        FilmLookPreset(
            id = "clean",
            code = "CLEAN",
            name = "Clean",
            tagline = "Balanced natural editorial",
            isoBadge = "RAW",
            swatchColors = listOf(0xFF3E424A, 0xFF7B808C, 0xFFD2D5DC),
            defaultLight = LightParams(
                contrast = 0.06f,
                highlights = -0.10f,
                shadows = 0.08f,
            ),
            defaultEffects = EffectsParams(
                grainAmount = 0.08f,
                grainSize = 0.32f,
            ),
            lutTransform = { r, g, b ->
                Triple(sCurve(r, 1.05f), sCurve(g, 1.05f), sCurve(b, 1.05f))
            },
        ),
        FilmLookPreset(
            id = "harbor",
            code = "HARBOR",
            name = "Harbor",
            tagline = "Moody coastal slate & crimson",
            isoBadge = "400",
            swatchColors = listOf(0xFF2B3A42, 0xFF5D7075, 0xFFBAC2BE),
            defaultLight = LightParams(
                exposure = -0.06f,
                contrast = 0.18f,
                highlights = -0.22f,
                shadows = 0.10f,
                blacks = -0.10f,
                fade = 0.08f,
                temperature = -0.10f,
                tint = -0.02f,
            ),
            defaultColor = ColorParams(
                shadowsWheel = ColorWheelGrade(hueDeg = 202f, saturation = 0.18f),
                highlightsWheel = ColorWheelGrade(hueDeg = 46f, saturation = 0.08f),
                saturation = -0.10f,
                hsl = HslChannel.entries.associateWith { ch ->
                    when (ch) {
                        HslChannel.GREEN -> HslAdjustment(hue = 0.10f, saturation = -0.26f, luminance = -0.08f)
                        HslChannel.RED -> HslAdjustment(hue = -0.04f, saturation = 0.14f, luminance = -0.04f)
                        HslChannel.BLUE -> HslAdjustment(hue = -0.08f, saturation = -0.16f)
                        else -> HslAdjustment()
                    }
                },
            ),
            defaultEffects = EffectsParams(
                grainAmount = 0.24f,
                grainSize = 0.44f,
                halation = 0.14f,
                vignette = 0.22f,
            ),
            lutTransform = { r, g, b ->
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sh = (1f - lum).pow(2.0f)
                val r1 = sCurve(r, 1.14f) * 0.96f - 0.015f * sh
                val g1 = sCurve(g, 1.12f) * 0.99f + 0.01f * sh
                val b1 = sCurve(b, 1.10f) * 1.03f + 0.035f * sh
                Triple(r1.coerceIn(0f, 1f), g1.coerceIn(0f, 1f), b1.coerceIn(0f, 1f))
            },
        ),
        FilmLookPreset(
            id = "dusk",
            code = "DUSK",
            name = "Dusk",
            tagline = "Tungsten twilight cinema",
            isoBadge = "800T",
            swatchColors = listOf(0xFF1F3854, 0xFF476985, 0xFFE38354),
            defaultLight = LightParams(
                contrast = 0.20f,
                highlights = -0.18f,
                shadows = 0.08f,
                blacks = -0.10f,
                fade = 0.08f,
                temperature = -0.20f,
                tint = 0.06f,
            ),
            defaultColor = ColorParams(
                shadowsWheel = ColorWheelGrade(hueDeg = 212f, saturation = 0.24f),
                highlightsWheel = ColorWheelGrade(hueDeg = 28f, saturation = 0.20f),
                saturation = 0.06f,
            ),
            defaultEffects = EffectsParams(
                grainAmount = 0.34f,
                grainSize = 0.50f,
                halation = 0.52f,
                glow = 0.20f,
                vignette = 0.26f,
            ),
            lutTransform = { r, g, b ->
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shadowW = (1f - lum).pow(2.2f)
                val highW = lum.pow(1.8f)
                val r1 = sCurve(r, 1.16f) - 0.025f * shadowW + 0.055f * highW
                val g1 = sCurve(g, 1.12f) + 0.012f * shadowW + 0.01f * highW
                val b1 = sCurve(b, 1.10f) + 0.065f * shadowW - 0.035f * highW
                Triple(r1.coerceIn(0f, 1f), g1.coerceIn(0f, 1f), b1.coerceIn(0f, 1f))
            },
        ),
        FilmLookPreset(
            id = "press",
            code = "PRESS",
            name = "Press",
            tagline = "Crisp photojournalist B&W",
            isoBadge = "400",
            swatchColors = listOf(0xFF141416, 0xFF66666B, 0xFFE4E4E0),
            isMonochrome = true,
            defaultLight = LightParams(
                contrast = 0.28f,
                highlights = -0.12f,
                shadows = 0.08f,
                whites = 0.14f,
                blacks = -0.14f,
                fade = 0.05f,
            ),
            defaultColor = ColorParams(
                masterCurve = ToneCurve(
                    listOf(
                        CurvePoint(0f, 0.02f),
                        CurvePoint(0.25f, 0.20f),
                        CurvePoint(0.55f, 0.58f),
                        CurvePoint(0.82f, 0.87f),
                        CurvePoint(1f, 0.98f),
                    ),
                ),
            ),
            defaultEffects = EffectsParams(
                grainAmount = 0.34f,
                grainSize = 0.46f,
                vignette = 0.24f,
            ),
            lutTransform = { r, g, b ->
                val pan = (r * 0.34f + g * 0.54f + b * 0.12f).coerceIn(0f, 1f)
                val c = sCurve(pan, 1.28f)
                Triple((c * 1.008f).coerceIn(0f, 1f), c, (c * 0.988f).coerceIn(0f, 1f))
            },
        ),
        FilmLookPreset(
            id = "solis_400",
            code = "SOLIS",
            name = "Solis",
            tagline = "Sunlit daylight negative",
            isoBadge = "400",
            swatchColors = listOf(0xFF8A5E3B, 0xFFD99F59, 0xFFF3D7A5),
            defaultLight = LightParams(
                exposure = 0.14f,
                contrast = 0.08f,
                highlights = -0.22f,
                shadows = 0.14f,
                fade = 0.07f,
                temperature = 0.16f,
            ),
            defaultEffects = EffectsParams(
                grainAmount = 0.22f,
                grainSize = 0.42f,
                halation = 0.14f,
                glow = 0.10f,
                vignette = 0.14f,
            ),
            lutTransform = { r, g, b ->
                val r1 = softShoulder(r * 1.05f + 0.012f * (1f - r))
                val g1 = softShoulder(g * 1.01f + 0.008f * (1f - g))
                val b1 = softShoulder(b * 0.93f + 0.022f * (1f - b) * (1f - b))
                Triple(r1.coerceIn(0f, 1f), g1.coerceIn(0f, 1f), b1.coerceIn(0f, 1f))
            },
        ),
        FilmLookPreset(
            id = "verdant_160",
            code = "VERDANT",
            name = "Verdant",
            tagline = "Soft pastel portrait film",
            isoBadge = "160",
            swatchColors = listOf(0xFF7FA38D, 0xFFD9C3AF, 0xFFF2E9DF),
            defaultLight = LightParams(
                exposure = 0.18f,
                contrast = -0.08f,
                highlights = -0.24f,
                shadows = 0.22f,
                fade = 0.14f,
                temperature = 0.08f,
                tint = -0.05f,
            ),
            defaultEffects = EffectsParams(
                grainAmount = 0.18f,
                grainSize = 0.35f,
                glow = 0.18f,
            ),
            lutTransform = { r, g, b ->
                val lift = 0.035f
                Triple(
                    softShoulder(lift + r * 0.94f).coerceIn(0f, 1f),
                    softShoulder(lift + 0.008f + g * 0.95f).coerceIn(0f, 1f),
                    softShoulder(lift + 0.004f + b * 0.92f).coerceIn(0f, 1f),
                )
            },
        ),
        FilmLookPreset(
            id = "chrome_200",
            code = "CHROME",
            name = "Chrome",
            tagline = "Vivid slide transparency",
            isoBadge = "200",
            swatchColors = listOf(0xFF235699, 0xFFCC4B3C, 0xFFE6B64E),
            defaultLight = LightParams(
                contrast = 0.22f,
                highlights = -0.10f,
                shadows = -0.08f,
                whites = 0.10f,
                blacks = -0.10f,
            ),
            defaultColor = ColorParams(saturation = 0.16f, vibrance = 0.20f),
            defaultEffects = EffectsParams(grainAmount = 0.16f, vignette = 0.18f),
            lutTransform = { r, g, b ->
                val r1 = sCurve(r, 1.22f)
                val g1 = sCurve(g, 1.18f)
                val b1 = sCurve(b, 1.20f)
                val avg = (r1 + g1 + b1) / 3f
                Triple(
                    (avg + (r1 - avg) * 1.14f).coerceIn(0f, 1f),
                    (avg + (g1 - avg) * 1.10f).coerceIn(0f, 1f),
                    (avg + (b1 - avg) * 1.16f).coerceIn(0f, 1f),
                )
            },
        ),
        FilmLookPreset(
            id = "silver_1600",
            code = "SILVER",
            name = "Silver",
            tagline = "Pushed 1600 monochrome",
            isoBadge = "1600",
            swatchColors = listOf(0xFF101012, 0xFF4F5156, 0xFFDADCE0),
            isMonochrome = true,
            defaultLight = LightParams(
                exposure = 0.08f,
                contrast = 0.40f,
                blacks = -0.20f,
                fade = 0.10f,
            ),
            defaultEffects = EffectsParams(grainAmount = 0.56f, grainSize = 0.64f, glow = 0.14f, vignette = 0.30f),
            lutTransform = { r, g, b ->
                val pan = (r * 0.26f + g * 0.58f + b * 0.16f).coerceIn(0f, 1f)
                val c = sCurve(pan, 1.42f)
                Triple(c, c, (c * 1.015f).coerceIn(0f, 1f))
            },
        ),
        *StudioLooks.collection.toTypedArray(),
        FilmLookPreset(
            id = "raw",
            code = "ORIGINAL",
            name = "Original",
            tagline = "Untouched sensor master",
            isoBadge = "RAW",
            swatchColors = listOf(0xFF3A3C42, 0xFF70747E, 0xFFC0C4CC),
            lutTransform = { r, g, b -> Triple(r, g, b) },
        ),
    )

    val aiMenu by lazy {
        presets.filter { it.id != "raw" }.joinToString(" | ") { it.id + " (" + it.tagline + ")" }
    }

    fun resolveId(value: String, fallback: String = "clean"): String {
        val key = value.trim().lowercase()
        return presets.firstOrNull { it.id == key || it.id.substringBefore('_') == key }?.id ?: fallback
    }

    /** Compare each film on a sparse sample. Prefer natural color for Master and tonal range for print. */
    internal fun rankForScene(pixels: IntArray, light: Float, contrast: Float, saturation: Float): Triple<String, String, String> {
        var master = "clean"
        var editorial = "harbor"
        var gallery = "press"
        var naturalCost = Float.MAX_VALUE
        var printCost = Float.MAX_VALUE
        val cinema = mutableMapOf<String, Float>()
        for (stock in presets) {
            if (stock.id == "raw") continue
            var n = 0
            var sum = 0f
            var square = 0f
            var color = 0f
            var clipped = 0f
            var shift = 0f
            for (i in pixels.indices step maxOf(1, pixels.size / 127)) {
                val p = pixels[i]
                val r = (p shr 16 and 255) / 255f
                val g = (p shr 8 and 255) / 255f
                val b = (p and 255) / 255f
                val (x, y, z) = stock.lutTransform(r, g, b)
                val lum = x * 0.213f + y * 0.715f + z * 0.072f
                sum += lum
                square += lum * lum
                color += maxOf(x, y, z) - minOf(x, y, z)
                shift += kotlin.math.abs(x - z - r + b)
                if (lum < 0.025f || lum > 0.975f) clipped++
                n++
            }
            val mean = sum / n
            val spread = kotlin.math.sqrt((square / n - mean * mean).coerceAtLeast(0f))
            val brightness = kotlin.math.abs(mean - (0.65f * light + 0.35f * 0.49f))
            val range = kotlin.math.abs(spread - contrast.coerceIn(0.21f, 0.28f))
            val penalty = clipped / n * 0.6f + brightness
            if (stock.isMonochrome) {
                val cost = penalty + kotlin.math.abs(spread - 0.28f)
                if (cost < printCost) { printCost = cost; gallery = stock.id }
            } else {
                val colorCost = kotlin.math.abs(color / n - saturation.coerceIn(0.15f, 0.33f))
                val cost = penalty + range + colorCost * 0.6f + shift / n * 0.26f
                if (cost < naturalCost) { naturalCost = cost; master = stock.id }
                cinema[stock.id] = penalty + kotlin.math.abs(spread - 0.30f) +
                    kotlin.math.abs(shift / n - 0.12f) * 0.8f
            }
        }
        cinema.remove(master)
        cinema.minByOrNull { it.value }?.let { editorial = it.key }
        return Triple(master, editorial, gallery)
    }

    private val lutCache = mutableMapOf<String, ByteArray>()

    fun byId(id: String): FilmLookPreset = presets.firstOrNull { it.id == id }
        ?: presets.firstOrNull { it.id == "clean" }
        ?: presets.first()

    /**
     * Fast miniature preview generator so the Looks strip shows authentic graded thumbnails
     * of the user's actual photo (just like the reference video).
     */
    fun generateLookThumbnail(baseThumb: Bitmap, preset: FilmLookPreset): Bitmap {
        val w = baseThumb.width
        val h = baseThumb.height
        val pixels = IntArray(w * h)
        baseThumb.getPixels(pixels, 0, w, 0, 0, w, h)

        val l = preset.defaultLight
        val tempShift = l.temperature * 0.14f
        val expGain = 2f.pow(l.exposure * 0.65f)
        val fadeLift = l.fade * 0.14f
        val satBoost = 1f + preset.defaultColor.saturation * 0.7f

        for (i in pixels.indices) {
            val p = pixels[i]
            var r = ((p shr 16) and 0xFF) / 255f
            var g = ((p shr 8) and 0xFF) / 255f
            var b = (p and 0xFF) / 255f

            r = (r * expGain * (1f + tempShift)).coerceIn(0f, 1f)
            g = (g * expGain).coerceIn(0f, 1f)
            b = (b * expGain * (1f - tempShift)).coerceIn(0f, 1f)

            val (lr, lg, lb) = preset.lutTransform(r, g, b)
            val lum = 0.2126f * lr + 0.7152f * lg + 0.0722f * lb
            var fr = (lum + (lr - lum) * satBoost)
            var fg = (lum + (lg - lum) * satBoost)
            var fb = (lum + (lb - lum) * satBoost)

            if (fadeLift > 0.001f) {
                fr = fadeLift + fr * (1f - fadeLift * 0.6f)
                fg = fadeLift + fg * (1f - fadeLift * 0.6f)
                fb = fadeLift + fb * (1f - fadeLift * 0.6f)
            }

            val ir = (fr.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val ig = (fg.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val ib = (fb.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            pixels[i] = (0xFF shl 24) or (ir shl 16) or (ig shl 8) or ib
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    @Synchronized
    fun getPackedLutRgba(presetId: String): ByteArray {
        return lutCache.getOrPut(presetId) {
            val preset = byId(presetId)
            val size = LUT_SIZE
            val width = size * size
            val height = size
            val data = ByteArray(width * height * 4)
            val invMax = 1f / (size - 1)
            for (gIdx in 0 until size) {
                val g = gIdx * invMax
                for (bIdx in 0 until size) {
                    val b = bIdx * invMax
                    for (rIdx in 0 until size) {
                        val r = rIdx * invMax
                        val (or, og, ob) = preset.lutTransform(r, g, b)
                        val x = bIdx * size + rIdx
                        val offset = (gIdx * width + x) * 4
                        data[offset] = (or.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
                        data[offset + 1] = (og.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
                        data[offset + 2] = (ob.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
                        data[offset + 3] = 255.toByte()
                    }
                }
            }
            data
        }
    }

    private fun sCurve(x: Float, strength: Float): Float {
        val c = x.coerceIn(0f, 1f)
        val shifted = (c - 0.5f) * strength
        val curved = 0.5f + shifted / (1f + kotlin.math.abs(shifted) * 0.45f)
        val smooth = c * c * (3f - 2f * c)
        val mixAmt = ((strength - 1f) * 0.55f).coerceIn(0f, 0.65f)
        return (curved * (1f - mixAmt) + smooth * mixAmt).coerceIn(0f, 1f)
    }

    private fun softShoulder(x: Float): Float {
        val v = x.coerceAtLeast(0f)
        return if (v < 0.75f) v else 0.75f + 0.25f * (1f - kotlin.math.exp(-(v - 0.75f) * 3.8f))
    }
}
