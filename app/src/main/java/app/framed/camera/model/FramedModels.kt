package app.framed.camera.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
enum class AspectRatio(
    val label: String,
    val ratioWidth: Float,
    val ratioHeight: Float,
) {
    RATIO_3_4("3:4", 3f, 4f),
    RATIO_4_5("4:5", 4f, 5f),
    RATIO_1_1("1:1", 1f, 1f),
    RATIO_9_16("9:16", 9f, 16f),
    ORIGINAL("FULL", 0f, 0f);

    fun numericRatioOrNull(): Float? = if (ratioWidth > 0f && ratioHeight > 0f) ratioWidth / ratioHeight else null
}

@Serializable
enum class BorderStyle(val displayName: String, val subtitle: String) {
    PLAIN("No Frame", "Edge to edge"),
    WHITE("White", "Gallery matte"),
    PAPER("Paper", "Cotton archival"),
    BLACK("Black", "Darkroom frame"),
    NEGATIVE("Negative", "35mm sprocket"),
    SPECS("Specs", "EXIF telemetry"),
}

@Serializable
enum class DateStampStyle(val displayName: String) {
    QUARTZ_CLASSIC("'26 12 11"),
    ISO_DOT("2026.12.11"),
    MINIMAL_SHORT("DEC 11 '26"),
}

@Serializable
enum class HslChannel(val label: String, val centerHueDeg: Float, val swatchHex: Long) {
    RED("Red", 0f, 0xFFE05252),
    ORANGE("Orange", 30f, 0xFFE58C45),
    YELLOW("Yellow", 60f, 0xFFE4C94E),
    GREEN("Green", 120f, 0xFF66B96E),
    AQUA("Aqua", 180f, 0xFF4CB7C4),
    BLUE("Blue", 225f, 0xFF5383DC),
    PURPLE("Purple", 275f, 0xFF9365D6),
    MAGENTA("Magenta", 320f, 0xFFD45FA2),
}

@Serializable
data class HslAdjustment(
    val hue: Float = 0f,        // -1f..1f (+/- 30 deg)
    val saturation: Float = 0f, // -1f..1f
    val luminance: Float = 0f,  // -1f..1f
)

@Serializable
data class ColorWheelGrade(
    val hueDeg: Float = 0f,     // 0..360
    val saturation: Float = 0f, // 0..1
    val luminance: Float = 0f,  // -1..1
)

@Serializable
data class CurvePoint(
    val x: Float, // 0..1
    val y: Float, // 0..1
)

@Serializable
data class ToneCurve(
    val points: List<CurvePoint> = listOf(
        CurvePoint(0f, 0f),
        CurvePoint(0.25f, 0.25f),
        CurvePoint(0.5f, 0.5f),
        CurvePoint(0.75f, 0.75f),
        CurvePoint(1f, 1f),
    ),
) {
    fun isIdentity(): Boolean = points.all { kotlin.math.abs(it.x - it.y) < 0.002f }

    /**
     * Evaluates a monotone piecewise cubic Hermite spline (Fritsch-Carlson) into a 256-sample LUT.
     */
    fun toLut256(): FloatArray {
        val sorted = points.sortedBy { it.x }.distinctBy { (it.x * 1000).roundToInt() }
        if (sorted.size < 2) {
            return FloatArray(256) { it / 255f }
        }
        val n = sorted.size
        val xs = FloatArray(n) { sorted[it].x.coerceIn(0f, 1f) }
        val ys = FloatArray(n) { sorted[it].y.coerceIn(0f, 1f) }

        val d = FloatArray(n - 1)
        for (i in 0 until n - 1) {
            val dx = (xs[i + 1] - xs[i]).coerceAtLeast(1e-4f)
            d[i] = (ys[i + 1] - ys[i]) / dx
        }
        val m = FloatArray(n)
        m[0] = d[0]
        m[n - 1] = d[n - 2]
        for (i in 1 until n - 1) {
            m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) * 0.5f
        }
        // Monotonicity clamp
        for (i in 0 until n - 1) {
            if (kotlin.math.abs(d[i]) < 1e-5f) {
                m[i] = 0f
                m[i + 1] = 0f
            } else {
                val a = m[i] / d[i]
                val b = m[i + 1] / d[i]
                val h = kotlin.math.hypot(a, b)
                if (h > 3f) {
                    val t = 3f / h
                    m[i] = t * a * d[i]
                    m[i + 1] = t * b * d[i]
                }
            }
        }

        val lut = FloatArray(256)
        var seg = 0
        for (idx in 0 until 256) {
            val x = idx / 255f
            if (x <= xs[0]) {
                lut[idx] = ys[0]
                continue
            }
            if (x >= xs[n - 1]) {
                lut[idx] = ys[n - 1]
                continue
            }
            while (seg < n - 2 && x > xs[seg + 1]) seg++
            val h = (xs[seg + 1] - xs[seg]).coerceAtLeast(1e-4f)
            val t = ((x - xs[seg]) / h).coerceIn(0f, 1f)
            val t2 = t * t
            val t3 = t2 * t
            val h00 = 2f * t3 - 3f * t2 + 1f
            val h10 = t3 - 2f * t2 + t
            val h01 = -2f * t3 + 3f * t2
            val h11 = t3 - t2
            val y = h00 * ys[seg] + h10 * h * m[seg] + h01 * ys[seg + 1] + h11 * h * m[seg + 1]
            lut[idx] = y.coerceIn(0f, 1f)
        }
        return lut
    }
}

@Serializable
data class LightParams(
    val exposure: Float = 0f,    // -2.0..2.0 EV
    val contrast: Float = 0f,    // -1.0..1.0
    val highlights: Float = 0f,  // -1.0..1.0
    val shadows: Float = 0f,     // -1.0..1.0
    val whites: Float = 0f,      // -1.0..1.0
    val blacks: Float = 0f,      // -1.0..1.0
    val fade: Float = 0f,        // 0.0..1.0
    val temperature: Float = 0f, // -1.0..1.0 (cool to warm)
    val midtones: Float = 0f,
    val dehaze: Float = 0f,
    val clarity: Float = 0f,
    val texture: Float = 0f,
    val sharpen: Float = 0f,
    val denoise: Float = 0f,
    val colorNoise: Float = 0f,
    val rolloff: Float = 0f,
    val tint: Float = 0f,        // -1.0..1.0 (green to magenta)
)

@Serializable
data class ColorParams(
    val hsl: Map<HslChannel, HslAdjustment> = HslChannel.entries.associateWith { HslAdjustment() },
    val shadowsWheel: ColorWheelGrade = ColorWheelGrade(),
    val midtonesWheel: ColorWheelGrade = ColorWheelGrade(),
    val highlightsWheel: ColorWheelGrade = ColorWheelGrade(),
    val wheelBalance: Float = 0f, // -1..1
    val masterCurve: ToneCurve = ToneCurve(),
    val redCurve: ToneCurve = ToneCurve(),
    val greenCurve: ToneCurve = ToneCurve(),
    val blueCurve: ToneCurve = ToneCurve(),
    val redPrimaryHue: Float = 0f,   // -1..1
    val redPrimarySat: Float = 0f,   // -1..1
    val greenPrimaryHue: Float = 0f, // -1..1
    val greenPrimarySat: Float = 0f, // -1..1
    val bluePrimaryHue: Float = 0f,  // -1..1
    val bluePrimarySat: Float = 0f,  // -1..1
    val saturation: Float = 0f,      // -1..1 global saturation
    val vibrance: Float = 0f,        // -1..1
) {
    fun hslFor(channel: HslChannel): HslAdjustment = hsl[channel] ?: HslAdjustment()
}

@Serializable
data class EffectsParams(
    val grainAmount: Float = 0f,    // 0..1
    val grainSize: Float = 0.45f,   // 0..1
    val halation: Float = 0f,       // 0..1 (red-orange specular bleed)
    val glow: Float = 0f,           // 0..1 (neutral diffusion bloom)
    val lightLeaks: Float = 0f,     // 0..1
    val lightLeakSeed: Float = 0.3f,// 0..1
    val scratches: Float = 0f,      // 0..1
    val dust: Float = 0f,           // 0..1
    val motion: Float = 0f,         // 0..1
    val bypass: Float = 0f,
    val sepia: Float = 0f,
    val prism: Float = 0f,
    val spotlight: Float = 0f,
    val mist: Float = 0f,
    val edgeLight: Float = 0f,
    val vignette: Float = 0f,       // 0..1
)

@Serializable
enum class PhotoSize(val label: String, val longEdge: Int) {
    FOUR_K("4K", 3840),
    EIGHT_K("8K", 7680),
}

@Serializable
data class FinishParams(
    val outputSize: PhotoSize = PhotoSize.FOUR_K,
    val hiddenOptions: List<app.framed.camera.coaching.NormalizedBox> = emptyList(),
    val proCrop: app.framed.camera.coaching.NormalizedBox? = null,
    val borderStyle: BorderStyle = BorderStyle.PLAIN,
    val dateStampEnabled: Boolean = false,
    val dateStampStyle: DateStampStyle = DateStampStyle.QUARTZ_CLASSIC,
    val aspectRatio: AspectRatio = AspectRatio.RATIO_3_4,
    val hiddenCrop: app.framed.camera.coaching.NormalizedBox? = null,
)

@Serializable
data class EditRecipe(
    val filmLookId: String = "raw",
    val lookIntensity: Float = 1.0f,
    val light: LightParams = LightParams(),
    val color: ColorParams = ColorParams(),
    val effects: EffectsParams = EffectsParams(),
    val finish: FinishParams = FinishParams(),
) {
    fun hasEdits(): Boolean {
        val default = EditRecipe(finish = finish.copy(aspectRatio = finish.aspectRatio))
        return filmLookId != "raw" ||
            light != default.light ||
            color != default.color ||
            effects != default.effects ||
            finish.borderStyle != BorderStyle.PLAIN ||
            finish.proCrop != null ||
            finish.hiddenCrop != null ||
            finish.dateStampEnabled
    }
}

@Serializable
data class PhotoExifMetadata(
    val focalLengthMm: Float? = null,
    val focalLength35mm: Int? = null,
    val aperture: Float? = null,
    val exposureTimeNs: Long? = null,
    val iso: Int? = null,
    val cameraModel: String = "",
    val lensLabel: String = "",
    val dateTakenEpochMs: Long = System.currentTimeMillis(),
    val isRawAvailable: Boolean = false,
    val mirrorHorizontal: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
) {
    fun formattedFocal(): String {
        val eq = focalLength35mm ?: focalLengthMm?.let { (it * 5.2f).roundToInt().coerceIn(13, 200) }
        return if (eq != null) "${eq}mm" else "28mm"
    }

    fun formattedAperture(): String {
        val f = aperture ?: return "f/1.8"
        return "f/%.1f".format(f)
    }

    fun formattedShutter(): String {
        val ns = exposureTimeNs ?: return "1/125s"
        val sec = ns / 1_000_000_000.0
        return if (sec >= 0.5) {
            "%.1fs".format(sec)
        } else {
            val denom = (1.0 / sec.coerceAtLeast(1e-6)).roundToInt().coerceAtLeast(1)
            "1/${denom}s"
        }
    }

    fun formattedIso(): String = "ISO ${iso ?: 100}"

    fun formattedSpecsLine(): String =
        "${formattedFocal()}  ·  ${formattedAperture()}  ·  ${formattedShutter()}  ·  ${formattedIso()}"
}

enum class GridOverlayMode(val label: String) {
    NONE("Off"),
    RULE_OF_THIRDS("3×3"),
    GOLDEN_RATIO("Phi"),
    CROSSHAIR("Cross"),
}

enum class FlashMode(val label: String) {
    OFF("Off"),
    AUTO("Auto"),
    ON("On"),
    TORCH("Torch"),
}
