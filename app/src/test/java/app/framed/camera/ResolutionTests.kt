package app.framed.camera

import app.framed.camera.camera.BestCameraSelector
import app.framed.camera.camera.RankedCameraSensor
import app.framed.camera.coaching.NormalizedBox
import app.framed.camera.gl.OffscreenFilmRenderer
import app.framed.camera.model.AspectRatio
import app.framed.camera.model.FinishParams
import app.framed.camera.model.PhotoSize
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ResolutionTests {
    private val binned = RankedCameraSensor("0", null, 4000, 3000, false, 1.7f, false)
    private val full = binned.copy(width = 12000, height = 9000)

    @Test fun physical108MpBeatsLogical12MpAndKeepsParentForOpening() {
        val high = full.copy(physicalCameraId = "3", supportsMaxResMode = true)
        val ultraWide = RankedCameraSensor("2", null, 3264, 2448, false, 2.2f, true)
        val ranked = BestCameraSelector.rank(listOf(ultraWide, binned, high, binned))
        assertEquals(listOf(high, binned, ultraWide), ranked)
        assertEquals("0", ranked.first().cameraId)
        assertEquals("3", ranked.first().physicalCameraId)
        assertEquals(108f, ranked.first().megapixels, 0.001f)
        assertEquals(12f, ranked[1].megapixels, 0.001f)
    }

    @Test fun standardFullResolutionWinsWithoutRequiringMaximumPixelMode() {
        val ranked = BestCameraSelector.rank(listOf(
            binned, full.copy(physicalCameraId = "3"), full.copy(supportsMaxResMode = true), full,
        ))
        assertEquals(full, ranked.first())
        assertFalse(ranked.first().supportsMaxResMode)
    }

    @Test fun resolutionSelectionPersistsAndLegacyProjectsDefaultTo4K() {
        assertEquals(PhotoSize.FOUR_K, Json.decodeFromString<FinishParams>("{}").outputSize)
        val params = FinishParams(outputSize = PhotoSize.EIGHT_K, proCrop = NormalizedBox(0.1f, 0.2f, 0.7f, 0.8f))
        assertEquals(params, Json.decodeFromString<FinishParams>(Json.encodeToString(params)))
        val crop = OffscreenFilmRenderer.cropBounds(9000, 12000, params)
        assertEquals(900f, crop.x, 0.01f)
        assertEquals(2400f, crop.y, 0.01f)
        assertEquals(5400f, crop.w, 0.01f)
        assertEquals(7200f, crop.h, 0.01f)
    }

    @Test fun tiledOutputSupports8KWithout4096Clamp() {
        for (size in PhotoSize.entries) {
            val edge = size.longEdge
            val dims = OffscreenFilmRenderer.computeOutputDimensions(9000, 12000, edge, true, edge)
            assertEquals(if (size == PhotoSize.EIGHT_K) 5760 to 7680 else 2880 to 3840, dims)
            assertEquals(edge to edge, OffscreenFilmRenderer.computeOutputDimensions(3000, 3000, edge, true, edge))
            assertTrue(OffscreenFilmRenderer.padding(edge, 1f) >= edge * 0.018f)
            assertTrue(OffscreenFilmRenderer.padding(edge, 0f) >= 64)
        }
    }

    @Test fun aspectCropUsesEntireOriginalAndHonorsHiddenShotOffset() {
        val region = NormalizedBox(0.6f, 0.1f, 0.9f, 0.4f)
        val crop = OffscreenFilmRenderer.cropBounds(9000, 12000,
            FinishParams(aspectRatio = AspectRatio.RATIO_1_1, hiddenCrop = region))
        assertEquals(5400f, crop.x, 0.01f)
        assertEquals(1650f, crop.y, 0.01f)
        assertEquals(2700f, crop.h, 0.01f)
        assertEquals(crop.h, crop.w, 0.01f)
    }
}
