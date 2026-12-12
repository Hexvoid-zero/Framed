package app.framed.camera

import app.framed.camera.camera.NightModeStacker
import app.framed.camera.coaching.CompositionSearch
import app.framed.camera.coaching.Gemini4LiveCoach
import app.framed.camera.coaching.NormalizedBox
import app.framed.camera.editing.AiProGradeEngine
import app.framed.camera.gl.OffscreenFilmRenderer
import app.framed.camera.model.*
import app.framed.camera.presets.FilmLookCatalog
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class StudioTests {
    @Test fun everyLookHasAUniqueTransformAndIsAvailableToBothAIs() {
        val catalog = FilmLookCatalog.presets
        assertTrue(catalog.size >= 35)
        assertEquals(catalog.size, catalog.map { it.id }.distinct().size)
        assertEquals(catalog.size, catalog.map { FilmLookCatalog.getPackedLutRgba(it.id).contentHashCode() }.distinct().size)
        val coach = Gemini4LiveCoach { "" }
        for (look in catalog.filter { it.id != "raw" }) {
            val id = look.id
            assertTrue(FilmLookCatalog.aiMenu.contains(id))
            val payload = """{"master":{"film_look_id":"$id"}}"""
            assertEquals(id, AiProGradeEngine.parseProposalsJson(payload, FinishParams())!!.first().recipe.filmLookId)
            val live = """{"x_min":0.1,"x_max":0.6,"y_min":0.2,"y_max":0.7,"suggested_look":"$id"}"""
            assertEquals(id, coach.parseDirectiveJson(live, .75f, 1f, AspectRatio.RATIO_3_4, true)!!.suggestedLookId)
        }
    }

    @Test fun detailAndEffectsSurviveSavingWithSafeAiLimits() {
        val finish = FinishParams(outputSize = PhotoSize.EIGHT_K, hiddenCrop = NormalizedBox(.1f,.2f,.6f,.7f))
        val recipe = AiProGradeEngine.parseProposalsJson("""{"master":{
            "film_look_id":"alpine","sharpen":9,"color_noise":0.3,"denoise":0.4,"texture":-9,
            "clarity":0.2,"dehaze":0.1,"midtones":-0.1,"rolloff":0.34,"bypass":0.3,
            "sepia":0.2,"mist":0.14,"edge_light":0.09,"prism":2,"spotlight":0.11
        }}""", finish)!!.single().recipe
        assertEquals(.55f, recipe.light.sharpen)
        assertEquals(-.25f, recipe.light.texture)
        assertEquals(.3f, recipe.light.colorNoise)
        assertEquals(.08f, recipe.effects.prism)
        assertEquals(.09f, recipe.effects.edgeLight)
        assertEquals(finish, recipe.finish)
        assertEquals(recipe, Json.decodeFromString<EditRecipe>(Json.encodeToString(recipe)))
        assertEquals(LightParams(), Json.decodeFromString<LightParams>("{}"))
        assertEquals(EffectsParams(), Json.decodeFromString<EffectsParams>("{}"))
    }

    @Test fun offlineGradesAdaptAndPreserveCropAndSize() {
        val finish = FinishParams(proCrop = NormalizedBox(.1f,.1f,.7f,.7f), outputSize = PhotoSize.EIGHT_K)
        val dark = AiProGradeEngine.gradesForPixels(IntArray(1024) { 0x141522 }, finish)
        val bright = AiProGradeEngine.gradesForPixels(IntArray(1024) { 0xefe8ce }, finish)
        assertEquals(3, dark.map { it.recipe.filmLookId }.distinct().size)
        assertTrue(dark.first().recipe.light.denoise > bright.first().recipe.light.denoise)
        assertTrue(dark.first().recipe.light.exposure > bright.first().recipe.light.exposure)
        assertTrue((dark + bright).all { it.recipe.finish.outputSize == finish.outputSize && it.recipe.finish.proCrop == finish.proCrop })
    }

    @Test fun allOutputShapesUseSelectedLongEdge() {
        val box = NormalizedBox(.12f,.25f,.53f,.66f)
        for (size in PhotoSize.entries) for (a in AspectRatio.entries) {
            for ((w,h) in listOf(3000 to 4000, 9000 to 12000, 5950 to 1570)) {
                for (finish in listOf(FinishParams(), FinishParams(proCrop = box), FinishParams(hiddenCrop = box))) {
                    val crop = OffscreenFilmRenderer.cropBounds(w, h, finish.copy(aspectRatio = a, outputSize = size))
                    val dims = OffscreenFilmRenderer.computeOutputDimensions(crop.w.toInt(), crop.h.toInt(), size.longEdge, true, size.longEdge)
                    assertEquals(size.longEdge, maxOf(dims.first, dims.second))
                }
            }
        }
    }

    @Test fun inverseTileMappingHandlesRotatedAndMirroredOriginals() {
        val corners = floatArrayOf(120f, 210f, 120f, 10f, 20f, 210f)
        val map = OffscreenFilmRenderer.tileMap(corners, 20, 10, 100, 200)
        assertArrayEquals(floatArrayOf(0f,-1f,0f,-1f,0f,0f,1f,1f,1f), map, .0001f)
    }

    @Test fun moreDigitalZoomRequiresMoreOfTheRemainingImage() {
        val four = CompositionSearch.minimumFraction(4000, 1f, PhotoSize.FOUR_K)
        val eight = CompositionSearch.minimumFraction(4000, 1f, PhotoSize.EIGHT_K)
        assertTrue(eight > four)
        assertEquals(eight * 2f, CompositionSearch.minimumFraction(4000, 2f, PhotoSize.EIGHT_K), .001f)
        assertEquals(1f, CompositionSearch.minimumFraction(4000, 6f, PhotoSize.EIGHT_K))
    }

    @Test fun nightStackRejectsGhostsButAveragesNoise() {
        val base = 0xff404040.toInt()
        assertEquals(base, NightModeStacker.blend(base, 0xffffffff.toInt(), 1))
        assertTrue((NightModeStacker.blend(base, 0xff494949.toInt(), 1) and 255) in 65..68)
    }
}
