package app.framed.camera.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Build
import android.util.Size
import kotlin.math.roundToInt

data class RankedCameraSensor(
    val cameraId: String,
    val physicalCameraId: String? = null,
    val width: Int,
    val height: Int,
    val supportsMaxResMode: Boolean,
    val aperture: Float,
    val hasOis: Boolean,
) {
    val maxOutputSize: Size get() = Size(width, height)
    val megapixels: Float get() = width.toLong() * height / 1_000_000f
    val score: Double get() = BestCameraSelector.computeSensorScore(megapixels, aperture, hasOis, supportsMaxResMode)

    fun label(): String {
        val mpInt = megapixels.roundToInt().coerceAtLeast(1)
        return "${mpInt}MP · f/${"%.1f".format(aperture)}"
    }
}

/** Rank the JPEGs the app can request, rather than sensor pixel-array dimensions. */
object BestCameraSelector {
    fun rankedRearCameras(manager: CameraManager): List<RankedCameraSensor> {
        val ids = manager.cameraIdList.toSet()
        val candidates = mutableListOf<RankedCameraSensor>()
        fun inspect(parent: String, physical: String?, chars: CameraCharacteristics) {
            val standard = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
            val aperture = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.minOrNull() ?: 1.8f
            val ois = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                ?.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
            fun add(size: Size, maxMode: Boolean) {
                candidates += RankedCameraSensor(parent, physical, size.width, size.height, maxMode, aperture, ois)
            }
            val fast = standard.getOutputSizes(ImageFormat.JPEG).orEmpty().toList()
            val regular = (fast + slowJpegs(standard)).maxByOrNull { it.width.toLong() * it.height }
            regular?.let { add(it, false) }
            // Keep a regular, lower-bandwidth configuration as a fallback for rejected sessions.
            fast.filter { it.width.toLong() * it.height <= 20_000_000L }
                .maxByOrNull { it.width.toLong() * it.height }?.let { add(it, false) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)?.let { map ->
                    (map.getOutputSizes(ImageFormat.JPEG).orEmpty().toList() + slowJpegs(map))
                        .maxByOrNull { it.width.toLong() * it.height }?.let { add(it, true) }
                }
            }
        }
        for (id in ids) {
            val chars = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            if (chars.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            runCatching { inspect(id, null, chars) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                for (physical in chars.physicalCameraIds - ids) {
                    runCatching {
                        val lens = manager.getCameraCharacteristics(physical)
                        if (lens.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
                            inspect(id, physical, lens)
                        }
                    }
                }
            }
        }
        return rank(candidates)
    }

    internal fun rank(candidates: List<RankedCameraSensor>): List<RankedCameraSensor> {
        return candidates.distinct().sortedWith(
            compareByDescending<RankedCameraSensor> { it.width.toLong() * it.height }
                .thenBy { it.physicalCameraId != null }
                .thenBy { it.supportsMaxResMode }
                .thenByDescending { it.score },
        )
    }

    private fun slowJpegs(map: StreamConfigurationMap): List<Size> =
        runCatching { map.getHighResolutionOutputSizes(ImageFormat.JPEG).orEmpty().toList() }.getOrDefault(emptyList())

    fun computeSensorScore(
        megapixels: Float,
        aperture: Float,
        hasOis: Boolean,
        supportsMaxResMode: Boolean,
    ): Double {
        val mpScore = megapixels.toDouble() * 100.0
        val apertureBonus = (3.5 - aperture.coerceIn(1.0f, 3.5f)) * 18.0
        val oisBonus = if (hasOis) 35.0 else 0.0
        val maxResBonus = if (supportsMaxResMode) 25.0 else 0.0
        return mpScore + apertureBonus + oisBonus + maxResBonus
    }
}
