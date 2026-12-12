package app.framed.camera

import app.framed.camera.coaching.CompositionAnalyzer
import app.framed.camera.coaching.PoseCategory
import app.framed.camera.coaching.PoseGuideCatalog
import app.framed.camera.model.BorderStyle
import app.framed.camera.model.CurvePoint
import app.framed.camera.model.EditRecipe
import app.framed.camera.model.PhotoExifMetadata
import app.framed.camera.model.ToneCurve
import app.framed.camera.presets.FilmLookCatalog
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FramedCoreTests {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun editRecipeRoundTripsThroughJson() {
        val harbor = FilmLookCatalog.byId("harbor")
            .toRecipe(EditRecipe().finish.copy(borderStyle = BorderStyle.SPECS, dateStampEnabled = true))
        val encoded = json.encodeToString(harbor)
        val decoded = json.decodeFromString<EditRecipe>(encoded)
        assertEquals(harbor, decoded)
        assertTrue(decoded.hasEdits())
        assertFalse(EditRecipe().hasEdits())
    }

    @Test
    fun toneCurveLutIsMonotoneAndBounded() {
        val identity = ToneCurve().toLut256()
        assertEquals(256, identity.size)
        assertEquals(0f, identity.first(), 0.005f)
        assertEquals(1f, identity.last(), 0.005f)

        val sCurve = ToneCurve(
            listOf(
                CurvePoint(0f, 0.04f),
                CurvePoint(0.25f, 0.18f),
                CurvePoint(0.5f, 0.52f),
                CurvePoint(0.75f, 0.85f),
                CurvePoint(1f, 0.96f),
            ),
        ).toLut256()
        for (i in 1 until 256) {
            assertTrue("Curve must stay non-decreasing at $i", sCurve[i] >= sCurve[i - 1] - 1e-4f)
            assertTrue(sCurve[i] in 0f..1f)
        }
    }

    @Test
    fun filmLookLutsHaveExact33CubedDimensions() {
        val expectedBytes = 33 * 33 * 33 * 4
        for (preset in FilmLookCatalog.presets) {
            val lut = FilmLookCatalog.getPackedLutRgba(preset.id)
            assertEquals("LUT size mismatch for ${preset.id}", expectedBytes, lut.size)
        }
    }

    @Test
    fun onDeviceCompositionAnalyzerDetectsSubjectAndExposure() {
        val w = 64
        val h = 84
        // Bright high-contrast subject placed on right side against dark background
        val grid = FloatArray(w * h) { 0.15f }
        for (y in 20..52) {
            for (x in 38..56) {
                grid[y * w + x] = 0.88f
            }
        }
        val suggestion = CompositionAnalyzer.analyzeNormalizedLumaGrid(
            grid = grid,
            w = w,
            h = h,
            currentZoom = 1.0f,
            currentRollDeg = 0.5f,
        )
        assertTrue("Subject centroid should be on right half", suggestion.subjectBox.centerX > 0.55f)
        assertTrue("Dark scene should suggest positive EV lift", suggestion.evOffset > 0f)
        assertTrue(suggestion.cue.isNotBlank())
    }

    @Test
    fun exifSpecsFormattingMatchesAnalogFormat() {
        val exif = PhotoExifMetadata(
            focalLengthMm = 4.6f,
            focalLength35mm = 24,
            aperture = 1.8f,
            exposureTimeNs = 4_000_000L, // 1/250s
            iso = 100,
        )
        assertEquals("24mm  ·  f/1.8  ·  1/250s  ·  ISO 100", exif.formattedSpecsLine())
    }

    @Test
    fun poseCatalogCoversAllCategories() {
        for (cat in PoseCategory.entries) {
            val list = PoseGuideCatalog.byCategory(cat)
            assertTrue("Category $cat must have poses", list.size >= 4)
            list.forEach { pose ->
                assertTrue(pose.heads.isNotEmpty())
                assertTrue(pose.strokes.isNotEmpty())
            }
        }
    }

    @Test
    fun offscreenRendererOutputsTrue4KLongEdge() {
        val (w34, h34) = app.framed.camera.gl.OffscreenFilmRenderer.computeOutputDimensions(
            srcWidth = 1500,
            srcHeight = 2000,
            targetLongEdge = app.framed.camera.gl.OffscreenFilmRenderer.EXPORT_4K_LONG_EDGE,
            upscaleToTarget = true,
            maxGpuLimit = 4096,
        )
        assertEquals(2880, w34)
        assertEquals(3840, h34)

        val (w169, h169) = app.framed.camera.gl.OffscreenFilmRenderer.computeOutputDimensions(
            srcWidth = 2160,
            srcHeight = 3840,
            targetLongEdge = app.framed.camera.gl.OffscreenFilmRenderer.EXPORT_4K_LONG_EDGE,
            upscaleToTarget = true,
            maxGpuLimit = 4096,
        )
        assertEquals(2160, w169)
        assertEquals(3840, h169)
    }

    @Test
    fun aiProGradeParserBuildsThreeClampedProfessionalRecipes() {
        val sampleJson = """
            {
              "master": {
                "title": "Golden Editorial",
                "rationale": "Lifted shadows and balanced skies with warm Sienna tone.",
                "film_look_id": "sienna",
                "look_intensity": 0.9,
                "exposure": 0.25,
                "contrast": 0.2,
                "highlights": -0.4,
                "shadows": 0.3,
                "grain_amount": 0.22,
                "halation": 0.18,
                "vignette": 0.18,
                "border_style": "specs"
              },
              "editorial": {
                "title": "Harbor Cinema",
                "rationale": "Moody slate shadows with gentle highlight glow.",
                "film_look_id": "harbor",
                "exposure": -0.1,
                "halation": 0.28,
                "border_style": "specs"
              },
              "gallery": {
                "title": "Fine Press",
                "rationale": "Classic silver gelatin monochrome gallery print.",
                "film_look_id": "press",
                "contrast": 0.32,
                "border_style": "white"
              }
            }
        """.trimIndent()
        val proposals = app.framed.camera.editing.AiProGradeEngine.parseProposalsJson(
            rawText = sampleJson,
            currentFinish = EditRecipe().finish,
        )
        assertTrue(proposals != null && proposals.size == 3)
        val master = proposals!!.first()
        assertEquals("sienna", master.recipe.filmLookId)
        assertEquals(BorderStyle.SPECS, master.recipe.finish.borderStyle)
        assertTrue(master.recipe.effects.halation in 0f..0.45f)
        assertEquals("press", proposals[2].recipe.filmLookId)
        assertEquals(BorderStyle.WHITE, proposals[2].recipe.finish.borderStyle)
    }

    @Test
    fun bestCameraSelectorRanks108MpOver50MpAnd12Mp() {
        val score12 = app.framed.camera.camera.BestCameraSelector.computeSensorScore(
            megapixels = 12f,
            aperture = 1.6f,
            hasOis = true,
            supportsMaxResMode = false,
        )
        val score50 = app.framed.camera.camera.BestCameraSelector.computeSensorScore(
            megapixels = 50f,
            aperture = 1.8f,
            hasOis = true,
            supportsMaxResMode = true,
        )
        val score108 = app.framed.camera.camera.BestCameraSelector.computeSensorScore(
            megapixels = 108f,
            aperture = 1.9f,
            hasOis = true,
            supportsMaxResMode = true,
        )
        assertTrue("108MP sensor must beat 50MP sensor", score108 > score50)
        assertTrue("50MP sensor must beat 12MP sensor", score50 > score12)
        assertEquals(3840, app.framed.camera.camera.PanoramaStitcher4K.TARGET_PANO_4K_WIDTH)
    }
}
