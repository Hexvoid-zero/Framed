package app.framed.camera

import app.framed.camera.camera.PreviewLumaFrame
import app.framed.camera.coaching.CompositionAnalyzer
import app.framed.camera.coaching.CompositionSearch
import app.framed.camera.coaching.Gemini4LiveCoach
import app.framed.camera.model.AspectRatio
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FramingTests {
    private val aspect = AspectRatio.RATIO_3_4

    @Test fun cameraAndResidualZoomPreserveTheSelectedFieldOfView() {
        for (ratio in AspectRatio.entries) {
            for (x in listOf(0.1f, 0.35f, 0.5f, 0.8f)) {
                val box = CompositionSearch.fit(x, 0.5f, 0.4f, 0.75f, ratio)
                val safe = CompositionSearch.safeZoom(box, 1f, 2.5f)
                assertTrue(safe in 1f..2.5f)
                if (x == 0.5f) assertEquals(2.5f, safe, 0.001f)
                for (gain in listOf(safe, minOf(1.2f, safe))) {
                    val result = CompositionSearch.afterZoom(box, gain, 0.75f, ratio)
                    assertTrue(result.left >= 0f && result.top >= 0f && result.right <= 1f && result.bottom <= 1f)
                    assertEquals(box.width, result.width / gain, 0.001f)
                    assertEquals(box.centerX, (result.centerX - 0.5f) / gain + 0.5f, 0.001f)
                }
            }
        }
    }

    @Test fun previewColorFollowsRotationAndFrontMirror() {
        val frame = PreviewLumaFrame(8, 8, ByteArray(64) { 100 }, 90, false,
            uv = byteArrayOf(-128, 0, -128, -128, -128, -128, -128, -128))
        for (front in listOf(true, false)) {
            val chroma = FloatArray(4)
            CompositionAnalyzer.orientLumaToPortrait(frame.copy(isFrontCamera = front), 2, 2, chroma)
            assertTrue(chroma[if (front) 0 else 1] > 0.5f)
            assertEquals(1, chroma.count { it > 0.01f })
        }
    }

    @Test fun autoAndProFindAColorSubjectEvenAtConstantLuminance() = runBlocking {
        val uv = ByteArray(30 * 40 * 2) { -128 }
        for (y in 6..10) for (x in 17..22) uv[(y * 30 + x) * 2 + 1] = -48
        val frame = PreviewLumaFrame(120, 160, ByteArray(120 * 160) { 124 }, 0, false, uv = uv)
        val coach = Gemini4LiveCoach { "" }
        val auto = coach.localFrame(frame, 1f, aspect)
        val pro = coach.evaluateProfessionalShot(frame, 1f, aspect)
        for (choice in listOf(auto, pro)) {
            val box = choice.subjectBox
            assertTrue(choice.targetZoom > 1.3f)
            assertTrue(0.66f in box.left..box.right && 0.2f in box.top..box.bottom)
            assertTrue(box.bottom < 0.65f)
        }
    }

    @Test fun hiddenOptionsAreDistinctAndRecoverable() {
        val light = FloatArray(120 * 160) { 0.45f }
        for (x in listOf(18, 60, 100)) for (y in listOf(20, 130)) {
            for (i in -6..6) for (j in -6..6) light[(y+i)*120+x+j] = 0.88f
        }
        val options = CompositionSearch.rank(light, 120, 160, aspect, true)
        assertEquals(3, options.size)
        for ((i, a) in options.withIndex()) for (b in options.drop(i+1)) {
            assertFalse(b.centerX in a.left..a.right && b.centerY in a.top..a.bottom)
        }
    }
}
