package app.framed.camera

import app.framed.camera.camera.PreviewLumaFrame
import app.framed.camera.coaching.*
import app.framed.camera.model.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CompositionTests {
    private val w = 120
    private val h = 160
    private val aspect = AspectRatio.RATIO_3_4

    private fun scene(detailX: Int, detailY: Int): FloatArray {
        val light = FloatArray(w * h) { 0.25f }
        for (y in 58..102) for (x in 43..77) {
            light[y * w + x] = if ((x / 4 + y / 4) % 2 == 0) 0.9f else 0.5f
        }
        for (y in detailY - 5..detailY + 5) for (x in detailX - 4..detailX + 4) {
            light[y * w + x] = if ((x + y) % 3 == 0) 0.45f else 0.76f
        }
        return light
    }

    @Test fun hiddenShotFindsSmallIsolatedDetailsInAllQuadrants() {
        for (x in listOf(14, 105)) for (y in listOf(19, 140)) {
            val light = scene(x, y)
            val auto = CompositionSearch.find(light, w, h, aspect, false)!!
            val hidden = CompositionSearch.find(light, w, h, aspect, true)!!
            assertTrue("Auto $auto", 0.5f in auto.left..auto.right && 0.5f in auto.top..auto.bottom)
            assertTrue("Hidden $hidden at $x, $y", x.toFloat() / w in hidden.left..hidden.right &&
                y.toFloat() / h in hidden.top..hidden.bottom)
            assertFalse(0.5f in hidden.left..hidden.right && 0.5f in hidden.top..hidden.bottom)
        }
    }

    @Test fun scanRespectsAspectAndOriginalResolution() {
        for (a in AspectRatio.entries) for (hidden in listOf(false, true)) {
            val crop = CompositionSearch.find(scene(105, 19), w, h, a, hidden, minEdge = 36f)!!
            assertTrue(crop.left >= 0f && crop.top >= 0f && crop.right <= 1f && crop.bottom <= 1f)
            assertEquals(a.numericRatioOrNull() ?: 0.75f, crop.width * w / (crop.height * h), 0.001f)
            assertTrue(minOf(crop.width * w, crop.height * h) >= 35.5f)
        }
        assertNull(CompositionSearch.find(FloatArray(w * h) { 0.5f }, w, h, aspect, true))
        assertNull(CompositionSearch.find(scene(15, 20), w, h, aspect, true, minEdge = 112f))
    }

    @Test fun hiddenRecipeRoundTripsWithoutAFrameAndReadsExistingProjects() {
        val crop = CompositionSearch.find(scene(105, 19), w, h, aspect, true)
        val recipe = EditRecipe(finish = FinishParams(hiddenCrop = crop, borderStyle = BorderStyle.PLAIN))
        assertTrue(recipe.hasEdits())
        val saved = Json.encodeToString(recipe)
        assertEquals(recipe, Json.decodeFromString<EditRecipe>(saved))
        assertNull(Json.decodeFromString<FinishParams>("""{"borderStyle":"SPECS"}""").hiddenCrop)
        assertEquals("No Frame", BorderStyle.PLAIN.displayName)
    }

    private fun frame(x: Int = 60, flat: Boolean = false, radius: Int = 15): PreviewLumaFrame {
        val bytes = ByteArray(w * h) { i ->
            val dx = i % w - x
            val dy = i / w - 80
            if (flat || dx * dx + dy * dy > radius * radius) 40 else if (dx > dy) 210.toByte() else 110
        }
        return PreviewLumaFrame(w, h, bytes, 0, false)
    }

    private fun tracker(seed: PreviewLumaFrame, cx: Float, zoom: Float): LiveSubjectTracker {
        val box = NormalizedBox(cx - 0.2f, 0.3f, cx + 0.2f, 0.7f)
        return LiveSubjectTracker().apply {
            lockTarget("detail", "tip", box, box, zoom, -0.3f, 0f, 99, true, "clean",
                LiveConnectionStatus.ON_DEVICE, false, seed)
        }
    }

    @Test fun trackingRequiresPositionZoomRollAndVisualMatchEvenAfterFit() {
        val seed = frame()
        val tracker = tracker(seed, 0.5f, 1f)
        assertTrue(tracker.update(seed, 1f, 1f).isAligned)
        assertFalse(tracker.update(seed, 1f, 3f).isAligned)
        val moved = tracker.update(frame(70), 1f, 0f)
        assertEquals(GuidanceArrow.RIGHT, moved.arrow)
        tracker.markAutoFitted()
        assertFalse(tracker.update(frame(70), 1f, 0f).isAligned)
        assertTrue(tracker.update(seed, 1f, 0f).isAligned)
        val lost = tracker.update(frame(flat = true), 1f, 0f)
        assertFalse(lost.hasMatch)
        assertFalse(lost.isAligned)
        assertFalse(lost.isBestShot)
        assertTrue(tracker.update(seed, 1f, 0f).isAligned)
        val zooming = tracker(seed, 0.5f, 2f)
        zooming.markAutoFitted()
        assertEquals(GuidanceArrow.ZOOM_IN, zooming.update(seed, 1f, 0f).arrow)
    }

    @Test fun zoomTracksTheOriginalTargetAndStopsAtCleanLimit() {
        val seed = frame()
        val tracker = tracker(seed, 0.5f, 2f)
        assertFalse(tracker.update(seed, 1f, 0f).isAligned)
        val fitted = tracker.update(frame(radius = 30), 2f, 0f)
        assertTrue(fitted.isAligned)
        assertEquals(0.8f, fitted.trackedBox!!.width, 0.001f)
        val distant = tracker(seed, 0.5f, 5f).update(frame(radius = 45), 3f, 0f)
        assertEquals(3f, distant.targetZoom, 0.001f)
        assertEquals("Step closer", distant.cue)
        assertFalse(distant.isAligned)
    }

    @Test fun cameraScanUsesOneLocalFallbackAndComputesZoomFromCrop() = runBlocking {
        val coach = Gemini4LiveCoach { "" }
        val result = coach.evaluateSingleBestFrame(frame(), 1f, AspectRatio.RATIO_1_1)
        assertEquals(LiveConnectionStatus.ON_DEVICE, result.status)
        assertEquals(1f, result.subjectBox.width * 0.75f / result.subjectBox.height, 0.001f)
        val payload = """{"x_min":0.1,"x_max":0.6,"y_min":0.1,"y_max":0.6,"target_zoom":9,"ev_offset":-3}"""
        val parsed = coach.parseDirectiveJson(payload, 0.75f, 1.2f, aspect, false)!!
        assertEquals(2.4f, parsed.targetZoom, 0.001f)
        assertEquals(-1.5f, parsed.evOffset, 0.001f)
        assertNull(coach.parseDirectiveJson("{}", 0.75f, 1f, aspect, false))
    }
}
