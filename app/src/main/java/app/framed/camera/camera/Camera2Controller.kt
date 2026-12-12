package app.framed.camera.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import app.framed.camera.model.FlashMode
import app.framed.camera.model.PhotoExifMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class WhiteBalancePreset(val label: String, val awbMode: Int) {
    AUTO("AWB", CaptureRequest.CONTROL_AWB_MODE_AUTO),
    DAYLIGHT("DAY", CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT),
    CLOUDY("CLD", CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
    TUNGSTEN("TNG", CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT),
    FLUORESCENT("FLR", CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT),
}

data class CameraCapabilities(
    val cameraId: String = "",
    val isFrontFacing: Boolean = false,
    val supportsRaw: Boolean = false,
    val supportsManualSensor: Boolean = false,
    val supportsFlash: Boolean = false,
    val minZoom: Float = 1f,
    val maxZoom: Float = 4f,
    val evRange: Range<Int> = Range(-12, 12),
    val evStep: Float = 1f / 3f,
    val isoRange: Range<Int> = Range(50, 3200),
    val exposureTimeRangeNs: Range<Long> = Range(100_000L, 500_000_000L),
    val focalLengthMm: Float = 4.5f,
    val focalLength35mm: Int = 26,
    val aperture: Float = 1.8f,
    val previewSize: Size = Size(1440, 1080),
    val sensorOrientation: Int = 90,
)

data class LiveTelemetry(
    val shutterNs: Long = 8_000_000L,
    val iso: Int = 100,
    val aperture: Float = 1.8f,
    val focal35mm: Int = 26,
    val zoomRatio: Float = 1f,
    val afState: Int = CaptureResult.CONTROL_AF_STATE_INACTIVE,
) {
    fun shutterLabel(): String {
        val sec = shutterNs / 1_000_000_000.0
        return if (sec >= 0.5) "%.1fs".format(sec)
        else "1/${(1.0 / sec.coerceAtLeast(1e-6)).roundToInt().coerceAtLeast(1)}"
    }
}

data class CapturedPhotoResult(
    val jpegBytes: ByteArray,
    val dngFile: File?,
    val exif: PhotoExifMetadata,
    val isFrontCamera: Boolean,
)

/**
 * Lightweight preview luma frame passed to Stage 1 on-device tracker and Auto Frame analyzer.
 */
data class PreviewLumaFrame(
    val width: Int,
    val height: Int,
    val luma: ByteArray,
    val sensorOrientation: Int,
    val isFrontCamera: Boolean,
    val appliedZoom: Float = 1f,
    val captureLongEdge: Int = 0,
    val uv: ByteArray? = null, // One interleaved Cb/Cr pair per 4x4 luma block.
) {
    val uprightRatio: Float get() = if (sensorOrientation == 90 || sensorOrientation == 270) {
        height.toFloat() / width
    } else width.toFloat() / height
}

class Camera2Controller(
    private val context: Context,
    private val onPreviewFrame: (PreviewLumaFrame) -> Unit,
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val cameraLock = Semaphore(1)

    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var previewTexture: SurfaceTexture? = null
    private var jpegReader: ImageReader? = null
    private var rawReader: ImageReader? = null
    private var analysisReader: ImageReader? = null

    private var activeCharacteristics: CameraCharacteristics? = null
    private var activeCameraId: String = ""
    private var isFront: Boolean = false
    private var rawModeRequested: Boolean = false
    private var nightModeEnabled: Boolean = false
    private var aeAwbLockedForPano: Boolean = false
    private var highResolution = false
    private var rankedOutputs: List<RankedCameraSensor> = emptyList()
    private var activeOutput: RankedCameraSensor? = null
    private var candidateIndex = 0
    private var onProReady: ((RankedCameraSensor?) -> Unit)? = null
    private var sessionGeneration = 0
    private val _jpegSize = MutableStateFlow<Size?>(null)
    val jpegSize: StateFlow<Size?> = _jpegSize.asStateFlow()
    private val _bestRearSensor = MutableStateFlow<RankedCameraSensor?>(null)
    val bestRearSensor: StateFlow<RankedCameraSensor?> = _bestRearSensor.asStateFlow()

    // Exposure / Manual state
    private var isManualMode: Boolean = false
    private var manualShutterNs: Long = 8_000_000L // 1/125s
    private var manualIso: Int = 100
    private var evCompensationSteps: Int = 0
    private var zoomRatio: Float = 1f
    private var flashMode: FlashMode = FlashMode.OFF
    private var wbPreset: WhiteBalancePreset = WhiteBalancePreset.AUTO

    // Capture synchronization for dual JPEG + RAW_SENSOR DNG
    private var pendingCaptureCallback: ((Result<CapturedPhotoResult>) -> Unit)? = null
    private var pendingDngDestination: File? = null
    private var pendingJpegBytes: ByteArray? = null
    private var pendingRawImage: Image? = null
    private var pendingCaptureResult: TotalCaptureResult? = null
    private var expectingRawForCurrentShot: Boolean = false

    private var lastAnalysisTimestampMs: Long = 0L
    private var previewZoom = 1f

    private val _capabilities = MutableStateFlow(CameraCapabilities())
    val capabilities: StateFlow<CameraCapabilities> = _capabilities.asStateFlow()

    private val _telemetry = MutableStateFlow(LiveTelemetry())
    val telemetry: StateFlow<LiveTelemetry> = _telemetry.asStateFlow()

    private val _cameraError = MutableStateFlow<String?>(null)
    val cameraError: StateFlow<String?> = _cameraError.asStateFlow()

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    fun start(surfaceTexture: SurfaceTexture, useFrontCamera: Boolean = isFront, enableRaw: Boolean = rawModeRequested, eightK: Boolean = false) {
        if (previewTexture === surfaceTexture && backgroundThread != null) return
        highResolution = eightK
        candidateIndex = 0
        previewTexture = surfaceTexture
        isFront = useFrontCamera
        rawModeRequested = enableRaw
        startBackgroundThread()
        backgroundHandler?.post {
            openCameraInternal()
        }
    }

    fun stop() {
        onProReady = null
        previewTexture = null
        val handler = backgroundHandler
        if (handler != null) {
            handler.post {
                closeCameraInternal()
            }
            stopBackgroundThread()
        } else {
            closeCameraInternal()
        }
    }

    fun switchCamera(front: Boolean) {
        if (isFront == front && cameraDevice != null) return
        isFront = front
        zoomRatio = 1f
        evCompensationSteps = 0
        backgroundHandler?.post {
            closeCameraInternal()
            openCameraInternal()
        }
    }

    fun setRawCaptureEnabled(enabled: Boolean) {
        if (rawModeRequested == enabled) return
        rawModeRequested = enabled
        if (cameraDevice != null && _capabilities.value.supportsRaw) {
            backgroundHandler?.post {
                closeCameraInternal()
                openCameraInternal()
            }
        }
    }

    fun setManualExposure(enabled: Boolean, shutterNs: Long = manualShutterNs, iso: Int = manualIso) {
        isManualMode = enabled
        val caps = _capabilities.value
        manualShutterNs = shutterNs.coerceIn(caps.exposureTimeRangeNs.lower, caps.exposureTimeRangeNs.upper)
        manualIso = iso.coerceIn(caps.isoRange.lower, caps.isoRange.upper)
        backgroundHandler?.post { updateRepeatingPreview() }
    }

    fun setEvCompensation(evOffset: Float) {
        val caps = _capabilities.value
        val step = caps.evStep.takeIf { it > 0f } ?: (1f / 3f)
        val steps = (evOffset / step).roundToInt().coerceIn(caps.evRange.lower, caps.evRange.upper)
        evCompensationSteps = steps
        isManualMode = false
        backgroundHandler?.post { updateRepeatingPreview() }
    }

    fun setZoomRatio(ratio: Float) {
        val caps = _capabilities.value
        zoomRatio = ratio.coerceIn(caps.minZoom, caps.maxZoom)
        _telemetry.value = _telemetry.value.copy(zoomRatio = zoomRatio)
        backgroundHandler?.post { updateRepeatingPreview() }
    }

    fun setFlashMode(mode: FlashMode) {
        flashMode = mode
        backgroundHandler?.post { updateRepeatingPreview() }
    }

    fun setNightMode(enabled: Boolean) {
        if (nightModeEnabled == enabled) return
        nightModeEnabled = enabled
        backgroundHandler?.post { updateRepeatingPreview() }
    }

    fun setPanoramaExposureLock(locked: Boolean) {
        aeAwbLockedForPano = locked
        backgroundHandler?.post { updateRepeatingPreview() }
    }

    fun setHighResolution(enabled: Boolean) {
        if (highResolution == enabled) return
        highResolution = enabled
        if (isFront || backgroundHandler == null) return
        _isReady.value = false
        backgroundHandler?.post {
            candidateIndex = 0
            configureSelectedOutput()
        }
    }

    /** Wait for an actual frame from the selected output instead of a fixed delay. */
    fun ensureBestRearCameraForPro(onReady: (RankedCameraSensor?) -> Unit) {
        val handler = backgroundHandler ?: return onReady(null)
        handler.post {
            val best = rankedOutputs.getOrNull(candidateIndex) ?: rankedOutputs.firstOrNull()
            if (!isFront && _isReady.value && best != null && activeCameraId == best.cameraId &&
                activeOutput?.physicalCameraId == best.physicalCameraId &&
                (activeOutput?.supportsMaxResMode == true) == best.supportsMaxResMode &&
                _jpegSize.value == best.maxOutputSize
            ) {
                onReady(best)
                return@post
            }
            onProReady = onReady
            handler.postDelayed({
                if (onProReady === onReady) {
                    onProReady = null
                    onReady(null)
                }
            }, 5500L)
            highResolution = true
            if (candidateIndex !in rankedOutputs.indices) candidateIndex = 0
            isFront = false
            zoomRatio = 1f
            configureSelectedOutput()
        }
    }

    private fun configureSelectedOutput() {
        _isReady.value = false
        val target = if (highResolution && !isFront) rankedOutputs.getOrNull(candidateIndex) else null
        if (cameraDevice != null && activeCameraId == (target?.cameraId ?: findCameraId(isFront))) {
            captureSession?.close()
            captureSession = null
            activeOutput = target
            prepareSession()
        } else {
            closeCameraInternal()
            openCameraInternal()
        }
    }

    private fun prepareSession() {
        runCatching {
            val id = activeOutput?.physicalCameraId ?: activeCameraId
            val chars = cameraManager.getCameraCharacteristics(id)
            activeCharacteristics = chars
            val caps = extractCapabilities(activeCameraId, chars)
            _capabilities.value = caps
            zoomRatio = zoomRatio.coerceIn(caps.minZoom, caps.maxZoom)
            previewZoom = zoomRatio
            createCaptureSessionInternal(chars, caps)
        }.onFailure { rejectOutput(it.message ?: "Camera configuration failed") }
    }

    private fun rejectOutput(message: String) {
        _isReady.value = false
        _jpegSize.value = null
        if (activeOutput != null && previewTexture != null) {
            candidateIndex++
            activeOutput = null
            backgroundHandler?.post { if (previewTexture != null) configureSelectedOutput() }
        } else {
            _cameraError.value = message
            val callback = onProReady
            onProReady = null
            callback?.invoke(null)
        }
    }

    /**
     * Multi-frame computational Night Mode capture:
     * Shoots 6 rapid stabilized low-light frames and stacks them via NightModeStacker
     * to cut ISO noise, recover shadow detail, and preserve bright highlights.
     */
    fun captureNightMode(
        frameCount: Int = 6,
        onProgress: (captured: Int, total: Int) -> Unit,
        onResult: (Result<CapturedPhotoResult>) -> Unit,
    ) {
        val total = frameCount.coerceIn(3, 6)
        val collected = mutableListOf<CapturedPhotoResult>()

        fun grabNext(idx: Int) {
            onProgress(idx, total)
            capturePhoto(null) { res ->
                res.onSuccess { collected.add(it) }
                if (idx < total && collected.isNotEmpty()) {
                    backgroundHandler?.postDelayed({ grabNext(idx + 1) }, 95L)
                } else {
                    if (collected.isEmpty()) {
                        onResult(res)
                    } else {
                        val ref = collected.first()
                        val jpegs = collected.map { it.jpegBytes }
                        Thread {
                            val stackedResult = runCatching {
                                val stackedBytes = kotlinx.coroutines.runBlocking {
                                    NightModeStacker.stackNightBurstToJpeg(jpegs)
                                }
                                ref.copy(jpegBytes = stackedBytes, dngFile = null)
                            }
                            onResult(stackedResult)
                        }.start()
                    }
                }
            }
        }
        grabNext(1)
    }

    fun setWhiteBalance(preset: WhiteBalancePreset) {
        wbPreset = preset
        backgroundHandler?.post { updateRepeatingPreview() }
    }

    /**
     * Maps normalized viewfinder tap (0..1, 0..1) through sensor orientation into active sensor MeteringRectangle.
     */
    fun triggerTapToFocus(normX: Float, normY: Float) {
        backgroundHandler?.post {
            val session = captureSession ?: return@post
            val device = cameraDevice ?: return@post
            val chars = activeCharacteristics ?: return@post
            val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@post

            // Convert portrait screen coordinates to sensor coordinates
            val orientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val sx: Float
            val sy: Float
            when (orientation) {
                90 -> {
                    sx = normY
                    sy = if (isFront) normX else 1f - normX
                }
                270 -> {
                    sx = 1f - normY
                    sy = if (isFront) 1f - normX else normX
                }
                180 -> {
                    sx = 1f - normX
                    sy = 1f - normY
                }
                else -> {
                    sx = normX
                    sy = normY
                }
            }

            val cx = (sx.coerceIn(0.05f, 0.95f) * activeArray.width()).toInt()
            val cy = (sy.coerceIn(0.05f, 0.95f) * activeArray.height()).toInt()
            val halfW = (activeArray.width() * 0.08f).toInt().coerceAtLeast(80)
            val halfH = (activeArray.height() * 0.08f).toInt().coerceAtLeast(80)

            val rect = Rect(
                (cx - halfW).coerceIn(0, activeArray.width() - 1),
                (cy - halfH).coerceIn(0, activeArray.height() - 1),
                (cx + halfW).coerceIn(1, activeArray.width()),
                (cy + halfH).coerceIn(1, activeArray.height()),
            )
            val metering = arrayOf(MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX - 1))

            runCatching {
                val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                previewSurface?.let { triggerBuilder.addTarget(it) }
                applyCommonControls(triggerBuilder)
                val maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
                val maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
                if (maxAfRegions > 0) {
                    triggerBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, metering)
                    triggerBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    triggerBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                }
                if (maxAeRegions > 0 && !isManualMode) {
                    triggerBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, metering)
                    triggerBuilder.set(
                        CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                        CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START,
                    )
                }
                session.capture(triggerBuilder.build(), previewCaptureCallback, backgroundHandler)

                // Resume repeating with locked regions
                val repeatBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                previewSurface?.let { repeatBuilder.addTarget(it) }
                analysisReader?.surface?.let { repeatBuilder.addTarget(it) }
                applyCommonControls(repeatBuilder)
                if (maxAfRegions > 0) {
                    repeatBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, metering)
                }
                if (maxAeRegions > 0 && !isManualMode) {
                    repeatBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, metering)
                }
                session.setRepeatingRequest(repeatBuilder.build(), previewCaptureCallback, backgroundHandler)
            }
        }
    }

    /**
     * One-tap Auto-Fit: locks zoom, EV compensation, and focus/exposure metering directly onto
     * the recommended subject frame.
     */
    fun autoAdjustToTarget(
        targetNormX: Float,
        targetNormY: Float,
        targetZoom: Float,
        evOffset: Float,
    ): Float {
        val caps = _capabilities.value
        val clampedZoom = targetZoom.coerceIn(caps.minZoom, caps.maxZoom)
        zoomRatio = clampedZoom
        _telemetry.value = _telemetry.value.copy(zoomRatio = clampedZoom)

        val step = caps.evStep.takeIf { it > 0f } ?: (1f / 3f)
        evCompensationSteps = (evOffset / step).roundToInt().coerceIn(caps.evRange.lower, caps.evRange.upper)
        isManualMode = false

        backgroundHandler?.post { updateRepeatingPreview() }
        triggerTapToFocus(targetNormX, targetNormY)
        return clampedZoom
    }

    /**
     * Smart Best-Shot Capture: captures a rapid 3-frame micro-burst (when not shooting RAW DNG),
     * evaluates each frame's Laplacian edge sharpness + highlight/shadow exposure balance, and
     * returns the single sharpest, cleanest shot automatically.
     */
    fun captureBestShot(
        dngDestination: File?,
        useSmartBurst: Boolean = true,
        burstCount: Int = 3,
        onResult: (Result<CapturedPhotoResult>) -> Unit,
    ) {
        if (!useSmartBurst || burstCount == 1 || (_jpegSize.value?.let { it.width.toLong() * it.height > 20_000_000L } == true) || (rawModeRequested && dngDestination != null)) {
            capturePhoto(dngDestination, onResult)
            return
        }
        val burstTarget = burstCount.coerceIn(1, 5)
        val collected = mutableListOf<CapturedPhotoResult>()

        fun shootNext(remaining: Int) {
            capturePhoto(null) { res ->
                res.onSuccess { collected.add(it) }
                if (remaining > 1 && collected.isNotEmpty()) {
                    backgroundHandler?.postDelayed({ shootNext(remaining - 1) }, 75L)
                } else {
                    if (collected.isEmpty()) {
                        onResult(res)
                    } else {
                        val best = collected.maxByOrNull { scoreJpegSharpnessAndExposure(it.jpegBytes) }
                            ?: collected.first()
                        onResult(Result.success(best))
                    }
                }
            }
        }
        shootNext(burstTarget)
    }

    private fun scoreJpegSharpnessAndExposure(jpegBytes: ByteArray): Float {
        return runCatching {
            val opts = BitmapFactory.Options().apply { inSampleSize = if (zoomRatio > 1.3f) 4 else 8 }
            val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts) ?: return 0f
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            bmp.recycle()

            val luma = FloatArray(w * h)
            var sum = 0f
            var clipped = 0
            for (i in pixels.indices) {
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val y = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                luma[i] = y
                sum += y
                if (y > 0.96f || y < 0.04f) clipped++
            }
            // Laplacian variance sharpness metric
            var lapSum = 0.0
            var count = 0
            for (y in 1 until h - 1 step 2) {
                for (x in 1 until w - 1 step 2) {
                    val c = luma[y * w + x]
                    val lap = 4f * c - luma[(y - 1) * w + x] - luma[(y + 1) * w + x] -
                        luma[y * w + (x - 1)] - luma[y * w + (x + 1)]
                    lapSum += lap * lap
                    count++
                }
            }
            val sharpness = if (count > 0) (lapSum / count).toFloat() * 1000f else 0f
            val clipPenalty = (clipped.toFloat() / pixels.size) * 25f
            val meanLuma = sum / pixels.size
            val midExposureBonus = (1f - abs(meanLuma - 0.48f) * 2f).coerceIn(0f, 1f) * 4f
            sharpness + midExposureBonus - clipPenalty
        }.getOrDefault(0f)
    }

    /**
     * Captures a full-sensor photo (JPEG + optional RAW DNG) with exact manual/auto controls.
     */
    fun capturePhoto(
        dngDestination: File?,
        onResult: (Result<CapturedPhotoResult>) -> Unit,
    ) {
        backgroundHandler?.post {
            val device = cameraDevice
            val session = captureSession
            val jpegSurface = jpegReader?.surface
            if (device == null || session == null || jpegSurface == null) {
                onResult(Result.failure(IllegalStateException("Camera is not ready")))
                return@post
            }

            pendingCaptureCallback = onResult
            val shotGeneration = sessionGeneration
            backgroundHandler?.postDelayed({
                if (shotGeneration == sessionGeneration && pendingCaptureCallback === onResult) {
                    pendingCaptureCallback = null
                    onResult(Result.failure(IllegalStateException("Capture timed out")))
                    if (activeOutput != null) rejectOutput("Capture timed out")
                }
            }, 12000L)
            pendingDngDestination = dngDestination
            pendingJpegBytes = null
            pendingRawImage?.close()
            pendingRawImage = null
            pendingCaptureResult = null
            expectingRawForCurrentShot = rawModeRequested && rawReader != null && dngDestination != null

            runCatching {
                val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                builder.addTarget(jpegSurface)
                if (expectingRawForCurrentShot) {
                    rawReader?.surface?.let { builder.addTarget(it) }
                }
                applyCommonControls(builder, isStillCapture = true)
                builder.set(CaptureRequest.JPEG_QUALITY, 98.toByte())
                builder.set(CaptureRequest.JPEG_ORIENTATION, computeJpegOrientation())

                session.capture(
                    builder.build(),
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            result: TotalCaptureResult,
                        ) {
                            if (pendingCaptureCallback !== onResult) return
                            pendingCaptureResult = result
                            tryFinalizeCapture()
                        }

                        override fun onCaptureFailed(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            failure: CaptureFailure,
                        ) {
                            if (pendingCaptureCallback !== onResult) return
                            pendingCaptureCallback = null
                            onResult(Result.failure(IllegalStateException("Still capture failed")))
                            if (activeOutput != null) rejectOutput("Still capture rejected")
                        }
                    },
                    backgroundHandler,
                )
            }.onFailure { err ->
                val cb = pendingCaptureCallback
                pendingCaptureCallback = null
                cb?.invoke(Result.failure(err))
                if (activeOutput != null) rejectOutput("Still capture rejected")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCameraInternal() {
        _isReady.value = false
        _cameraError.value = null

        if (rankedOutputs.isEmpty()) {
            rankedOutputs = runCatching { BestCameraSelector.rankedRearCameras(cameraManager) }.getOrDefault(emptyList())
            _bestRearSensor.value = rankedOutputs.firstOrNull()
        }
        activeOutput = if (highResolution && !isFront) rankedOutputs.getOrNull(candidateIndex) else null
        val targetId = activeOutput?.cameraId ?: findCameraId(isFront)
        if (targetId == null) {
            rejectOutput("No camera hardware found on this device")
            return
        }
        activeCameraId = targetId

        try {
            if (!cameraLock.tryAcquire(2500, TimeUnit.MILLISECONDS)) {
                rejectOutput("Camera open timed out")
                return
            }
            val chars = cameraManager.getCameraCharacteristics(targetId)
            activeCharacteristics = chars
            val caps = extractCapabilities(targetId, chars)
            _capabilities.value = caps
            _telemetry.value = _telemetry.value.copy(
                aperture = caps.aperture,
                focal35mm = caps.focalLength35mm,
                zoomRatio = zoomRatio.coerceIn(caps.minZoom, caps.maxZoom),
            )

            cameraManager.openCamera(
                targetId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraLock.release()
                        cameraDevice = camera
                        prepareSession()
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        cameraLock.release()
                        camera.close()
                        cameraDevice = null
                        _isReady.value = false
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        cameraLock.release()
                        camera.close()
                        cameraDevice = null
                        _isReady.value = false
                        rejectOutput("Camera error ($error)")
                    }
                },
                backgroundHandler,
            )
        } catch (e: Exception) {
            if (cameraLock.availablePermits() == 0) cameraLock.release()
            rejectOutput(e.message ?: "Failed to open camera")
        }
    }

    private fun createCaptureSessionInternal(
        chars: CameraCharacteristics,
        caps: CameraCapabilities,
    ) {
        val device = cameraDevice ?: return
        val texture = previewTexture ?: return
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: error("No stream map")

        val previewSize = caps.previewSize
        texture.setDefaultBufferSize(previewSize.width, previewSize.height)
        previewSurface?.release()
        previewSurface = Surface(texture)

        val generation = ++sessionGeneration
        val output = activeOutput
        val bestJpeg = output?.maxOutputSize
            ?: chooseBest43Size(map.getOutputSizes(ImageFormat.JPEG).orEmpty(), maxPixels = 20_000_000)
            ?: error("No JPEG output available")
        val maximum = output?.supportsMaxResMode == true
        // RAW and JPEG in the same request must use the same pixel mode.
        val rawMap = if (maximum && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
        } else map
        if (maximum && rawModeRequested && caps.supportsRaw &&
            rawMap?.getOutputSizes(ImageFormat.RAW_SENSOR).isNullOrEmpty()
        ) error("This lens requires standard pixel mode for RAW")
        jpegReader?.close()
        jpegReader = ImageReader.newInstance(bestJpeg.width, bestJpeg.height, ImageFormat.JPEG, 2).apply {
            setOnImageAvailableListener({ reader ->
                if (generation != sessionGeneration) return@setOnImageAvailableListener
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                val buf = image.planes[0].buffer
                val bytes = ByteArray(buf.remaining())
                buf.get(bytes)
                image.close()
                pendingJpegBytes = bytes
                tryFinalizeCapture()
            }, backgroundHandler)
        }

        // Low-res YUV stream for real-time Stage 1 tracking + Auto Frame saliency scan
        val yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
        val analysisSize = yuvSizes
            .filter { it.width in 240..1024 && it.height in 180..768 }
            .minByOrNull { abs(it.width - 640) + abs(it.height - 480) + 4 * abs(it.width * 3 - it.height * 4) }
            ?: yuvSizes.minByOrNull { it.width.toLong() * it.height } ?: error("No analysis stream")
        analysisReader?.close()
        analysisReader = ImageReader.newInstance(
            analysisSize.width,
            analysisSize.height,
            ImageFormat.YUV_420_888,
            2,
        ).apply {
            setOnImageAvailableListener({ reader ->
                if (generation != sessionGeneration) return@setOnImageAvailableListener
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val now = System.currentTimeMillis()
                    if (now - lastAnalysisTimestampMs >= 33L) { // ~30 fps cap
                        lastAnalysisTimestampMs = now
                        val yPlane = image.planes[0]
                        val w = image.width
                        val h = image.height
                        val rowStride = yPlane.rowStride
                        val buf = yPlane.buffer
                        val luma = ByteArray(w * h)
                        if (rowStride == w) {
                            buf.get(luma, 0, w * h)
                        } else {
                            for (row in 0 until h) {
                                buf.position(row * rowStride)
                                buf.get(luma, row * w, w)
                            }
                        }
                        val u = image.planes[1]
                        val v = image.planes[2]
                        val ub = u.buffer
                        val vb = v.buffer
                        val uv = ByteArray(((w + 3) / 4) * ((h + 3) / 4) * 2)
                        var index = 0
                        for (row in 0 until h step 4) {
                            val ui = ub.position() + row / 2 * u.rowStride
                            val vi = vb.position() + row / 2 * v.rowStride
                            for (col in 0 until w step 4) {
                                uv[index++] = ub.get(ui + col / 2 * u.pixelStride)
                                uv[index++] = vb.get(vi + col / 2 * v.pixelStride)
                            }
                        }
                        onPreviewFrame(
                            PreviewLumaFrame(
                                width = w,
                                height = h,
                                luma = luma,
                                sensorOrientation = caps.sensorOrientation,
                                appliedZoom = previewZoom,
                                captureLongEdge = maxOf(bestJpeg.width, bestJpeg.height),
                                uv = uv,
                                isFrontCamera = isFront,
                            ),
                        )
                        if (_isReady.value && onProReady != null) {
                            val cb = onProReady
                            onProReady = null
                            cb?.invoke(output)
                        }
                    }
                } finally {
                    image.close()
                }
            }, backgroundHandler)
        }

        // Optional RAW_SENSOR DNG surface
        rawReader?.close()
        rawReader = null
        if (rawModeRequested && caps.supportsRaw) {
            val rawSizes = rawMap?.getOutputSizes(ImageFormat.RAW_SENSOR).orEmpty()
            val bestRaw = rawSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
            if (bestRaw != null) {
                rawReader = ImageReader.newInstance(
                    bestRaw.width,
                    bestRaw.height,
                    ImageFormat.RAW_SENSOR,
                    2,
                ).apply {
                    setOnImageAvailableListener({ reader ->
                        if (generation != sessionGeneration) return@setOnImageAvailableListener
                        val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                        pendingRawImage?.close()
                        pendingRawImage = image
                        tryFinalizeCapture()
                    }, backgroundHandler)
                }
            }
        }

        val surfaces = buildList {
            previewSurface?.let { add(it) }
            analysisReader?.surface?.let { add(it) }
            jpegReader?.surface?.let { add(it) }
            rawReader?.surface?.let { add(it) }
        }

        val stateCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (generation != sessionGeneration || cameraDevice !== device) {
                    session.close()
                    return
                }
                captureSession = session
                if (!updateRepeatingPreview()) {
                    rejectOutput("Could not start camera preview")
                    return
                }
                _jpegSize.value = bestJpeg
                _cameraError.value = null
                _isReady.value = true
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                if (generation == sessionGeneration) rejectOutput("Failed to configure camera session")
            }
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val configs = surfaces.map { surface ->
                    OutputConfiguration(surface).apply {
                        output?.physicalCameraId?.let { setPhysicalCameraId(it) }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && maximum &&
                            (surface === jpegReader?.surface || surface === rawReader?.surface)
                        ) {
                            addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
                        }
                    }
                }
                val sessionConfig = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    configs,
                    { command -> backgroundHandler?.post(command) },
                    stateCallback,
                )
                device.createCaptureSession(sessionConfig)
            } else {
                @Suppress("DEPRECATION")
                device.createCaptureSession(surfaces, stateCallback, backgroundHandler)
            }
        }.onFailure { err ->
            rejectOutput(err.message ?: "Camera session setup failed")
        }
    }

    private fun updateRepeatingPreview(): Boolean {
        val device = cameraDevice ?: return false
        val session = captureSession ?: return false
        val pSurface = previewSurface ?: return false
        return runCatching {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            builder.addTarget(pSurface)
            analysisReader?.surface?.let { builder.addTarget(it) }
            applyCommonControls(builder, isStillCapture = false)
            session.setRepeatingRequest(builder.build(), previewCaptureCallback, backgroundHandler)
        }.isSuccess
    }

    private fun applyCommonControls(
        builder: CaptureRequest.Builder,
        isStillCapture: Boolean = false,
    ) {
        val chars = activeCharacteristics
        builder.set(
            CaptureRequest.CONTROL_AF_MODE,
            if (isStillCapture) CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
        )

        if (isManualMode && _capabilities.value.supportsManualSensor) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, manualShutterNs)
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, manualIso)
        } else {
            val aeMode = when (flashMode) {
                FlashMode.AUTO -> if (_capabilities.value.supportsFlash && !nightModeEnabled) CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH else CaptureRequest.CONTROL_AE_MODE_ON
                FlashMode.ON -> if (_capabilities.value.supportsFlash && isStillCapture && !nightModeEnabled) CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH else CaptureRequest.CONTROL_AE_MODE_ON
                else -> CaptureRequest.CONTROL_AE_MODE_ON
            }
            builder.set(CaptureRequest.CONTROL_AE_MODE, aeMode)
            val nightBoostSteps = if (nightModeEnabled) {
                val step = _capabilities.value.evStep.takeIf { it > 0f } ?: (1f / 3f)
                (0.65f / step).roundToInt()
            } else 0
            val targetEv = (evCompensationSteps + nightBoostSteps)
                .coerceIn(_capabilities.value.evRange.lower, _capabilities.value.evRange.upper)
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, targetEv)
        }

        // Night Mode hardware quality & stabilization tuning
        if (nightModeEnabled) {
            val sceneModes = chars?.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES) ?: IntArray(0)
            if (sceneModes.contains(CaptureRequest.CONTROL_SCENE_MODE_NIGHT)) {
                builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_USE_SCENE_MODE)
                builder.set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_NIGHT)
            }
            if (isStillCapture) {
                builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
            }
        }

        // Enable OIS when hardware supports it for sharper Night / 4K / Pro shots
        val oisModes = chars?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: IntArray(0)
        if (oisModes.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)) {
            builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
        }

        // Enable Android 12+ MAXIMUM_RESOLUTION sensor pixel mode for 50MP/108MP/200MP Pro Shot captures
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && activeOutput?.supportsMaxResMode == true && isStillCapture) {
            builder.set(CaptureRequest.SENSOR_PIXEL_MODE, CaptureRequest.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
        }

        // Lock exposure & white balance during Panorama sweep so frames stitch seamlessly
        if (aeAwbLockedForPano) {
            builder.set(CaptureRequest.CONTROL_AE_LOCK, true)
            builder.set(CaptureRequest.CONTROL_AWB_LOCK, true)
        }

        if (_capabilities.value.supportsFlash) {
            val flashVal = when (flashMode) {
                FlashMode.TORCH -> CaptureRequest.FLASH_MODE_TORCH
                FlashMode.ON -> if (isStillCapture) CaptureRequest.FLASH_MODE_SINGLE else CaptureRequest.FLASH_MODE_OFF
                else -> CaptureRequest.FLASH_MODE_OFF
            }
            builder.set(CaptureRequest.FLASH_MODE, flashVal)
        }

        builder.set(CaptureRequest.CONTROL_AWB_MODE, wbPreset.awbMode)

        // Smooth zoom
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoomRatio)
        } else if (chars != null && zoomRatio > 1f) {
            val sensorRect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            if (sensorRect != null) {
                val cropW = (sensorRect.width() / zoomRatio).toInt()
                val cropH = (sensorRect.height() / zoomRatio).toInt()
                val left = (sensorRect.width() - cropW) / 2
                val top = (sensorRect.height() - cropH) / 2
                builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + cropW, top + cropH))
            }
        }
    }

    private fun tryFinalizeCapture() {
        val cb = pendingCaptureCallback ?: return
        val jpeg = pendingJpegBytes ?: return
        val result = pendingCaptureResult ?: return
        if (expectingRawForCurrentShot && pendingRawImage == null) return

        var savedDng: File? = null
        val rawImage = pendingRawImage
        val dngDest = pendingDngDestination
        val chars = activeCharacteristics
        if (expectingRawForCurrentShot && rawImage != null && dngDest != null && chars != null) {
            runCatching {
                DngCreator(chars, result).use { dngCreator ->
                    FileOutputStream(dngDest).use { out ->
                        dngCreator.writeImage(out, rawImage)
                    }
                }
                savedDng = dngDest
            }
            rawImage.close()
            pendingRawImage = null
        }

        val caps = _capabilities.value
        val focalUsed = result.get(CaptureResult.LENS_FOCAL_LENGTH) ?: caps.focalLengthMm
        val apertureUsed = result.get(CaptureResult.LENS_APERTURE) ?: caps.aperture
        val shutterUsed = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: _telemetry.value.shutterNs
        val isoUsed = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: _telemetry.value.iso
        val focal35 = (caps.focalLength35mm * zoomRatio).roundToInt().coerceIn(13, 400)

        val exif = PhotoExifMetadata(
            focalLengthMm = focalUsed,
            focalLength35mm = focal35,
            aperture = apertureUsed,
            exposureTimeNs = shutterUsed,
            iso = isoUsed,
            cameraModel = Build.MODEL,
            lensLabel = if (isFront) "Front" else "${focal35}mm",
            dateTakenEpochMs = System.currentTimeMillis(),
            isRawAvailable = savedDng != null,
        )

        pendingCaptureCallback = null
        pendingJpegBytes = null
        pendingCaptureResult = null
        cb(
            Result.success(
                CapturedPhotoResult(
                    jpegBytes = jpeg,
                    dngFile = savedDng,
                    exif = exif,
                    isFrontCamera = isFront,
                ),
            ),
        )
    }

    private val previewCaptureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            // Match tracking to camera output, not the slider while a lens change is pending.
            previewZoom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                result.get(CaptureResult.CONTROL_ZOOM_RATIO) ?: zoomRatio
            } else {
                val sensor = activeCharacteristics?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                val crop = result.get(CaptureResult.SCALER_CROP_REGION)
                if (sensor != null && crop != null && crop.width() > 0) sensor.width().toFloat() / crop.width() else zoomRatio
            }
            val shutter = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: _telemetry.value.shutterNs
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: _telemetry.value.iso
            val aperture = result.get(CaptureResult.LENS_APERTURE) ?: _capabilities.value.aperture
            val af = result.get(CaptureResult.CONTROL_AF_STATE) ?: CaptureResult.CONTROL_AF_STATE_INACTIVE
            val focal35 = (_capabilities.value.focalLength35mm * zoomRatio).roundToInt()
            _telemetry.value = LiveTelemetry(
                shutterNs = shutter,
                iso = iso,
                aperture = aperture,
                focal35mm = focal35,
                zoomRatio = zoomRatio,
                afState = af,
            )
        }
    }

    private fun extractCapabilities(id: String, chars: CameraCharacteristics): CameraCapabilities {
        val capsArr = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val supportsRaw = capsArr.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val supportsManual = capsArr.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        val supportsFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: Range(1f, 4f)
        } else {
            val maxDigital = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4f
            Range(1f, maxDigital.coerceAtLeast(1f))
        }

        val evRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(-12, 12)
        val evStepRat = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
        val evStep = evStepRat?.toFloat()?.takeIf { it > 0f } ?: (1f / 3f)
        val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(50, 3200)
        val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?: Range(100_000L, 500_000_000L)

        val focal = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.5f
        val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val focal35 = if (sensorSize != null && sensorSize.width > 0f && sensorSize.height > 0f) {
            val diag = hypot(sensorSize.width.toDouble(), sensorSize.height.toDouble()).toFloat()
            (focal * 43.2666f / diag).roundToInt().coerceIn(13, 200)
        } else {
            26
        }
        val aperture = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull() ?: 1.8f

        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val previewSizes = map?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
        val bestPreview = chooseBest43Size(previewSizes, maxPixels = 2_200_000) ?: Size(1440, 1080)
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

        return CameraCapabilities(
            cameraId = id,
            isFrontFacing = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT,
            supportsRaw = supportsRaw,
            supportsManualSensor = supportsManual,
            supportsFlash = supportsFlash,
            minZoom = zoomRange.lower,
            maxZoom = zoomRange.upper.coerceAtMost(9f),
            evRange = evRange,
            evStep = evStep,
            isoRange = isoRange,
            exposureTimeRangeNs = expRange,
            focalLengthMm = focal,
            focalLength35mm = focal35,
            aperture = aperture,
            previewSize = bestPreview,
            sensorOrientation = sensorOrientation,
        )
    }

    private fun chooseBest43Size(sizes: Array<out Size>, maxPixels: Int): Size? {
        if (sizes.isEmpty()) return null
        val targetRatio = 4f / 3f
        val valid = sizes.filter { it.width.toLong() * it.height.toLong() <= maxPixels }
            .ifEmpty { sizes.toList() }
        val fourThree = valid.filter {
            val r = maxOf(it.width, it.height).toFloat() / minOf(it.width, it.height).coerceAtLeast(1)
            abs(r - targetRatio) < 0.08f
        }
        val pool = fourThree.ifEmpty { valid }
        return pool.maxByOrNull { it.width.toLong() * it.height.toLong() }
    }

    private fun computeJpegOrientation(): Int {
        val sensor = _capabilities.value.sensorOrientation
        return if (isFront) (sensor) % 360 else sensor % 360
    }

    private fun findCameraId(front: Boolean): String? {
        if (!front) {
            _bestRearSensor.value?.let { return it.cameraId }
        }
        val desiredFacing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        var fallback: String? = null
        for (id in cameraManager.cameraIdList) {
            val chars = cameraManager.getCameraCharacteristics(id)
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (facing == desiredFacing) return id
            if (fallback == null) fallback = id
        }
        return fallback
    }

    private fun closeCameraInternal() {
        sessionGeneration++
        _jpegSize.value = null
        try {
            cameraLock.acquire()
            captureSession?.close()
            captureSession = null
            cameraDevice?.close()
            cameraDevice = null
            jpegReader?.close()
            jpegReader = null
            rawReader?.close()
            rawReader = null
            analysisReader?.close()
            analysisReader = null
            previewSurface?.release()
            previewSurface = null
            pendingRawImage?.close()
            pendingRawImage = null
            _isReady.value = false
        } catch (_: Exception) {
        } finally {
            cameraLock.release()
        }
    }

    private fun startBackgroundThread() {
        if (backgroundThread != null) return
        backgroundThread = HandlerThread("FramedCamera2").apply { start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        runCatching { backgroundThread?.join(1000) }
        backgroundThread = null
        backgroundHandler = null
    }
}
