package app.framed.camera.ui.camera

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Camera
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.PanoramaHorizontal
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.framed.camera.FramedViewModel
import app.framed.camera.camera.Camera2Controller
import app.framed.camera.camera.DeviceOrientationTracker
import app.framed.camera.camera.WhiteBalancePreset
import app.framed.camera.coaching.GuidanceArrow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.ui.graphics.vector.ImageVector
import app.framed.camera.coaching.NormalizedBox
import app.framed.camera.coaching.PoseCategory
import app.framed.camera.coaching.PoseGuideCatalog
import app.framed.camera.model.AspectRatio
import app.framed.camera.model.PhotoSize
import app.framed.camera.ui.PhotoSizePicker
import app.framed.camera.model.FlashMode
import app.framed.camera.model.GridOverlayMode
import app.framed.camera.ui.theme.FramedColors
import app.framed.camera.ui.theme.FramedMono
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private val VideoYellow = Color(0xFFF0CA52)
private val VideoGreen = Color(0xFF34C759)
private val VideoGlass = Color(0xC618181A)

@Composable
fun CameraScreen(
    viewModel: FramedViewModel,
    hasCameraPermission: Boolean,
    onRequestPermission: () -> Unit,
    onImportPhoto: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val uiState by viewModel.cameraUi.collectAsState()
    val tracking by viewModel.tracking.collectAsState()
    var findingHidden by remember { mutableStateOf(false) }
    val projects by viewModel.projects.collectAsState()

    val orientationTracker = remember { DeviceOrientationTracker(context) }
    val orientation by orientationTracker.state.collectAsState()

    var currentZoomState by remember { mutableFloatStateOf(1f) }
    val controller = remember {
        Camera2Controller(context) { frame ->
            viewModel.onPreviewLumaFrame(frame, frame.appliedZoom, orientationTracker.state.value.rollDeg)
        }
    }
    val caps by controller.capabilities.collectAsState()
    val cameraReady by controller.isReady.collectAsState()
    val bestRearSensor by controller.bestRearSensor.collectAsState()
    val jpegSize by controller.jpegSize.collectAsState()
    val cameraError by controller.cameraError.collectAsState()

    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    var surfaceTextureRef by remember { mutableStateOf<SurfaceTexture?>(null) }
    var viewfinderSize by remember { mutableStateOf(IntSize(1, 1)) }

    var focusIndicator by remember { mutableStateOf<Offset?>(null) }
    var shutterFlashAlpha by remember { mutableFloatStateOf(0f) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    // Panorama recording buffers
    val panoFrames = remember { mutableListOf<ByteArray>() }
    var panoReferenceExif by remember { mutableStateOf<app.framed.camera.model.PhotoExifMetadata?>(null) }
    var panoStartYaw by remember { mutableFloatStateOf(0f) }
    var panoLastCapturedYaw by remember { mutableFloatStateOf(0f) }
    var panoCaptureBusy by remember { mutableStateOf(false) }

    // Manual exposure controls
    var evValue by remember { mutableFloatStateOf(0f) }
    var manualIso by remember { mutableStateOf(200) }
    var manualShutterNs by remember { mutableLongStateOf(8_000_000L) }
    var selectedWb by remember { mutableStateOf(WhiteBalancePreset.AUTO) }

    // Your Frame custom drag box
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragCurrent by remember { mutableStateOf<Offset?>(null) }

    fun performBestShotCapture(
        overrideLookId: String? = null,
        overrideCropBox: NormalizedBox? = null,
        burstFrames: Int = 3,
        hiddenShot: Boolean = false,
    ) {
        if (!hasCameraPermission || uiState.isCapturing) return
        if (viewModel.prefs.hapticsEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        findingHidden = hiddenShot
        shutterFlashAlpha = 0.72f
        viewModel.setCapturing(true)
        val dngDest = if (uiState.rawEnabled && caps.supportsRaw) {
            viewModel.repo.allocateRawDngFile()
        } else null

        val captureZoom = currentZoomState
        val selectedCrop = overrideCropBox ?: if (!hiddenShot) viewModel.currentAutoCrop(currentZoomState) else null
        val suggestedLook = overrideLookId ?: if (tracking.isActive) tracking.suggestedLookId else "clean"
        val aspect = uiState.aspectRatio
        val outputSize = uiState.outputSize
        val frameEnabled = uiState.frameEnabled

        controller.captureBestShot(
            dngDestination = dngDest,
            useSmartBurst = !uiState.rawEnabled,
            burstCount = burstFrames,
        ) { result ->
            scope.launch {
                try {
                    val captured = result.getOrThrow()
                    val saved = viewModel.repo.saveCapturedPhoto(
                        jpegBytes = captured.jpegBytes,
                        dngFile = captured.dngFile,
                        exif = captured.exif,
                        aspectRatio = aspect,
                        isFrontCamera = captured.isFrontCamera,
                        initialLookId = suggestedLook,
                        autoCropNormBox = selectedCrop,
                        hiddenShot = hiddenShot,
                        captureZoom = captureZoom,
                        frameEnabled = frameEnabled,
                        outputSize = outputSize,
                    )
                    if (hiddenShot && saved.recipe.finish.hiddenCrop == null) {
                        android.widget.Toast.makeText(context, "No distinct detail found · Kept the whole photo", android.widget.Toast.LENGTH_LONG).show()
                    }
                    viewModel.openEditor(saved.id)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.widget.Toast.makeText(context, "Couldn't save the shot. Try again.", android.widget.Toast.LENGTH_SHORT).show()
                } finally {
                    findingHidden = false
                    viewModel.setCapturing(false)
                }
            }
        }
    }

    fun stopAndStitchPanorama() {
        controller.setPanoramaExposureLock(false)
        val capturedCopy = panoFrames.toList()
        panoFrames.clear()
        val refExif = panoReferenceExif ?: app.framed.camera.model.PhotoExifMetadata(
            focalLengthMm = caps.focalLengthMm,
            focalLength35mm = caps.focalLength35mm,
            aperture = caps.aperture,
            cameraModel = android.os.Build.MODEL,
        )
        viewModel.finishAndSavePanorama(capturedCopy, refExif, uiState.isFrontCamera)
    }

    fun captureNextPanoramaFrame(currentYaw: Float) {
        if (panoCaptureBusy) return
        panoCaptureBusy = true
        controller.capturePhoto(null) { res ->
            scope.launch {
                panoCaptureBusy = false
                res.onSuccess { cap ->
                    panoFrames.add(cap.jpegBytes)
                    if (panoReferenceExif == null) panoReferenceExif = cap.exif
                    panoLastCapturedYaw = currentYaw
                    val totalAngle = abs(currentYaw - panoStartYaw)
                    viewModel.setPanoramaRecordingState(
                        recording = true,
                        frameCount = panoFrames.size,
                        angleDeg = totalAngle,
                    )
                    if (viewModel.prefs.hapticsEnabled) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    if (panoFrames.size >= 8 || totalAngle >= 120f) {
                        stopAndStitchPanorama()
                    }
                }
            }
        }
    }

    fun togglePanoramaCapture() {
        if (!hasCameraPermission || uiState.isStitchingPanorama) return
        if (uiState.isRecordingPanorama) {
            stopAndStitchPanorama()
        } else {
            panoFrames.clear()
            panoReferenceExif = null
            panoStartYaw = orientation.yawDeg
            panoLastCapturedYaw = orientation.yawDeg
            controller.setPanoramaExposureLock(true)
            viewModel.setPanoramaRecordingState(recording = true, frameCount = 0, angleDeg = 0f)
            captureNextPanoramaFrame(orientation.yawDeg)
        }
    }

    // Gyro-driven automatic Panorama overlap frame capture as user pans smoothly
    LaunchedEffect(uiState.isRecordingPanorama, orientation.yawDeg) {
        if (uiState.isRecordingPanorama && !panoCaptureBusy && panoFrames.isNotEmpty()) {
            val deltaSinceLast = abs(orientation.yawDeg - panoLastCapturedYaw)
            val totalAngle = abs(orientation.yawDeg - panoStartYaw)
            viewModel.setPanoramaRecordingState(
                recording = true,
                frameCount = panoFrames.size,
                angleDeg = totalAngle,
            )
            if (deltaSinceLast >= 15.5f && panoFrames.size < 8) {
                captureNextPanoramaFrame(orientation.yawDeg)
            }
        }
    }

    fun performNightModeCapture() {
        if (!hasCameraPermission || uiState.isCapturing) return
        if (viewModel.prefs.hapticsEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        viewModel.setCapturing(true)
        viewModel.setNightCaptureProgress("Night · Hold steady (1/6)")
        controller.captureNightMode(
            frameCount = 6,
            onProgress = { idx, total ->
                scope.launch {
                    val label = if (idx < total) "Night · Hold steady ($idx/$total)" else "Stacking Night exposure..."
                    viewModel.setNightCaptureProgress(label)
                }
            },
            onResult = { res ->
                scope.launch {
                    viewModel.setCapturing(false)
                    viewModel.setNightCaptureProgress(null)
                    res.onSuccess { captured ->
                        val saved = viewModel.repo.saveCapturedPhoto(
                            jpegBytes = captured.jpegBytes,
                            dngFile = null,
                            exif = captured.exif,
                            aspectRatio = uiState.aspectRatio,
                            isFrontCamera = captured.isFrontCamera,
                            initialLookId = "dusk",
                            outputSize = uiState.outputSize,
                        )
                        viewModel.openEditor(saved.id)
                    }
                }
            },
        )
    }

    fun launchProShot() {
        if (!hasCameraPermission || uiState.isRunningProShot || uiState.isCapturing) return
        if (viewModel.prefs.hapticsEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        viewModel.beginProSetup()
        controller.ensureBestRearCameraForPro { rankedSensor ->
            scope.launch {
                if (!viewModel.cameraUi.value.isRunningProShot) return@launch
                if (rankedSensor == null || !controller.isReady.value) {
                    viewModel.proUnavailable()
                    return@launch
                }
                viewModel.setProShotSensorLabel(rankedSensor.label())
                viewModel.triggerProfessionalShot(
                    onApplyHardwareAdjust = { nx, ny, targetZ, ev ->
                        val appliedZ = controller.autoAdjustToTarget(nx, ny, targetZ, ev)
                        currentZoomState = appliedZ
                        evValue = ev
                        appliedZ
                    },
                    onCaptureProShot = { lookId, cropBox ->
                        performBestShotCapture(
                            overrideLookId = lookId,
                            overrideCropBox = cropBox,
                            burstFrames = if (currentZoomState > 1.2f || cropBox != null) 3 else 1,
                        )
                    },
                )
            }
        }
    }

    // Fit once when the subject is centered. Leave panning and subsequent manual zoom alone.
    LaunchedEffect(uiState.isAutoModeOn, tracking.hasMatch, tracking.arrow, tracking.isAutoFitted) {
        if (uiState.isAutoModeOn && tracking.hasMatch && !tracking.isCustomYourFrame &&
            !tracking.isAutoFitted && tracking.arrow == GuidanceArrow.ZOOM_IN &&
            tracking.targetZoom > currentZoomState * 1.04f && !uiState.isCapturing
        ) {
            kotlinx.coroutines.delay(150L)
            if (!uiState.isCapturing && tracking.targetZoom > currentZoomState * 1.04f) {
                viewModel.triggerAutoFitToBestFrame { nx, ny, targetZ, ev ->
                    val applied = controller.autoAdjustToTarget(nx, ny, targetZ, ev)
                    currentZoomState = applied
                    evValue = ev
                    applied
                }
            }
        }
    }

    // Haptic pulse on Ready lock + Automatic Best-Shot Catch when enabled!
    var wasAligned by remember { mutableStateOf(false) }
    var lastAutoCatchMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(tracking.isAligned, uiState.autoCatchBestShot, uiState.isAutoModeOn) {
        if (tracking.isAligned && !wasAligned && viewModel.prefs.hapticsEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        wasAligned = tracking.isAligned

        if (uiState.autoCatchBestShot && uiState.isAutoModeOn && tracking.isAligned && !uiState.isCapturing) {
            val now = System.currentTimeMillis()
            if (now - lastAutoCatchMs > 3000L) {
                delay(420L) // Brief hold-steady settle before auto-catching peak sharp shot
                if (viewModel.tracking.value.isAligned && viewModel.cameraUi.value.isAutoModeOn && !viewModel.cameraUi.value.isCapturing) {
                    lastAutoCatchMs = System.currentTimeMillis()
                    if (uiState.isNightMode) performNightModeCapture() else performBestShotCapture()
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner, hasCameraPermission) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    orientationTracker.start()
                    if (hasCameraPermission) {
                        surfaceTextureRef?.let { st ->
                            controller.start(st, uiState.isFrontCamera, uiState.rawEnabled, uiState.outputSize == PhotoSize.EIGHT_K && !uiState.isNightMode && !uiState.isPanoramaMode)
                        }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    viewModel.onCameraStopped()
                    orientationTracker.stop()
                    controller.stop()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onCameraStopped()
            orientationTracker.stop()
            controller.stop()
        }
    }

    LaunchedEffect(caps.previewSize, viewfinderSize) {
        textureViewRef?.let { tv ->
            applyCenterCropTransform(
                tv,
                viewfinderSize.width,
                viewfinderSize.height,
                caps.previewSize.width,
                caps.previewSize.height,
            )
        }
    }

    LaunchedEffect(focusIndicator) {
        if (focusIndicator != null) {
            delay(1200)
            focusIndicator = null
        }
    }

    LaunchedEffect(shutterFlashAlpha) {
        if (shutterFlashAlpha > 0f) {
            delay(100)
            shutterFlashAlpha = 0f
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // ── EXACT VIDEO TOP BAR: [□ 3:4 ∨] on left; Flash, Aperture ∨, ••• on right ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 7.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Left: Minimal aspect ratio selector `[□ 3:4 ∨]` + crisp subtle 4K indicator
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { viewModel.cycleAspectRatio() }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 13.dp, height = 16.dp)
                            .border(1.3.dp, Color.White, RoundedCornerShape(2.5.dp)),
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = uiState.aspectRatio.label,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Aspect Ratio",
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(16.dp),
                    )
                }

                PhotoSizePicker(uiState.outputSize, !uiState.isCapturing && !uiState.isRunningProShot &&
                    !uiState.isRecordingPanorama && !uiState.isStitchingPanorama && cameraReady) {
                    viewModel.stopAutoMode()
                    viewModel.selectOutputSize(it)
                    controller.setHighResolution(it == PhotoSize.EIGHT_K && !uiState.isNightMode && !uiState.isPanoramaMode)
                }
            }

            // Right: Night Mode | Panorama 4K | Flash | Aperture (Manual) | •••
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                IconButton(
                    onClick = {
                        val nextNight = viewModel.toggleNightMode()
                        controller.setNightMode(nextNight)
                        controller.setHighResolution(!nextNight && uiState.outputSize == PhotoSize.EIGHT_K)
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NightsStay,
                        contentDescription = "Night Mode",
                        tint = if (uiState.isNightMode) VideoYellow else Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp),
                    )
                }

                IconButton(
                    onClick = {
                        val nextPano = viewModel.togglePanoramaMode()
                        if (nextPano) controller.setNightMode(false)
                        controller.setHighResolution(!nextPano && uiState.outputSize == PhotoSize.EIGHT_K)
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PanoramaHorizontal,
                        contentDescription = "${uiState.outputSize.label} Panorama",
                        tint = if (uiState.isPanoramaMode) VideoYellow else Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(21.dp),
                    )
                }

                IconButton(
                    onClick = {
                        val next = viewModel.cycleFlashMode()
                        controller.setFlashMode(next)
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    val icon = when (uiState.flashMode) {
                        FlashMode.OFF -> Icons.Rounded.FlashOff
                        FlashMode.AUTO -> Icons.Rounded.FlashAuto
                        FlashMode.ON -> Icons.Rounded.FlashOn
                        FlashMode.TORCH -> Icons.Rounded.FlashlightOn
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = "Flash",
                        tint = if (uiState.flashMode == FlashMode.OFF) Color.White else VideoYellow,
                        modifier = Modifier.size(21.dp),
                    )
                }

                // Aperture / Manual exposure dropdown button
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { viewModel.toggleManualControls() }
                        .padding(horizontal = 2.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Camera,
                        contentDescription = "Manual Exposure",
                        tint = if (uiState.showManualControls || uiState.isManualMode) VideoYellow else Color.White,
                        modifier = Modifier.size(21.dp),
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.65f),
                        modifier = Modifier.size(14.dp),
                    )
                }

                // Three-dot overflow menu (Your Frame, RAW DNG, Grid, Import, Settings)
                Box {
                    IconButton(
                        onClick = { showOverflowMenu = true },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = "More Options",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false },
                        containerColor = Color(0xFF1C1C1E),
                    ) {
                        bestRearSensor?.let { best ->
                            Text(
                                "Pro · Camera2 maximum ${best.label()}\n${best.maxOutputSize.width} × ${best.maxOutputSize.height}",
                                color = VideoYellow, fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(if (uiState.frameEnabled) "Use No Frame" else "Use Specs frame",
                                    color = VideoYellow, fontSize = 13.sp)
                            },
                            onClick = {
                                viewModel.setFrameEnabled(!uiState.frameEnabled)
                                showOverflowMenu = false
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Draw Your Frame", color = Color.White, fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Rounded.CropFree, null, tint = VideoYellow, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                showOverflowMenu = false
                                viewModel.toggleYourFrameDrawing()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Import from Gallery", color = Color.White, fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Rounded.PhotoLibrary, null, tint = Color.White, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                showOverflowMenu = false
                                onImportPhoto()
                            },
                        )
                        if (caps.supportsRaw) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (uiState.rawEnabled) "RAW DNG: ON" else "RAW DNG: OFF",
                                        color = if (uiState.rawEnabled) VideoYellow else Color.White,
                                        fontSize = 13.sp,
                                    )
                                },
                                onClick = {
                                    val next = !uiState.rawEnabled
                                    viewModel.setRawEnabled(next)
                                    controller.setRawCaptureEnabled(next)
                                    showOverflowMenu = false
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Grid: ${uiState.gridMode.label}", color = Color.White, fontSize = 13.sp) },
                            onClick = {
                                viewModel.cycleGridMode()
                                showOverflowMenu = false
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Settings & Gemini", color = Color.White, fontSize = 13.sp) },
                            onClick = {
                                showOverflowMenu = false
                                viewModel.navigateToSettings()
                            },
                        )
                    }
                }
            }
        }

        // Fit the sensor preview without clipping the edges that the scan can select.
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .aspectRatio(caps.previewSize.height.toFloat() / caps.previewSize.width)
                    .background(Color.Black)
                    .onSizeChanged { viewfinderSize = it }
                    .pointerInput(uiState.isDrawingYourFrame, caps.minZoom, caps.maxZoom) {
                        if (uiState.isDrawingYourFrame) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    dragStart = offset
                                    dragCurrent = offset
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    dragCurrent = change.position
                                },
                                onDragEnd = {
                                    val s = dragStart
                                    val e = dragCurrent
                                    if (s != null && e != null && viewfinderSize.width > 10 && viewfinderSize.height > 10) {
                                        val l = minOf(s.x, e.x) / viewfinderSize.width
                                        val t = minOf(s.y, e.y) / viewfinderSize.height
                                        val r = maxOf(s.x, e.x) / viewfinderSize.width
                                        val b = maxOf(s.y, e.y) / viewfinderSize.height
                                        if (r - l > 0.06f && b - t > 0.06f) {
                                            viewModel.lockCustomYourFrame(
                                                drawnBox = NormalizedBox(l, t, r, b),
                                                currentZoom = currentZoomState,
                                                currentRollDeg = orientation.rollDeg,
                                            )
                                        }
                                    }
                                    dragStart = null
                                    dragCurrent = null
                                },
                                onDragCancel = {
                                    dragStart = null
                                    dragCurrent = null
                                },
                            )
                        } else {
                            detectTransformGestures { _, _, zoomChange, _ ->
                                if (abs(zoomChange - 1f) > 0.005f) {
                                    val nextZoom = (currentZoomState * zoomChange).coerceIn(caps.minZoom, caps.maxZoom)
                                    currentZoomState = nextZoom
                                    controller.setZoomRatio(nextZoom)
                                }
                            }
                        }
                    }
                    .pointerInput(uiState.isDrawingYourFrame) {
                        if (!uiState.isDrawingYourFrame) {
                            detectTapGestures { offset ->
                                if (viewfinderSize.width > 0 && viewfinderSize.height > 0) {
                                    focusIndicator = offset
                                    controller.triggerTapToFocus(
                                        normX = offset.x / viewfinderSize.width,
                                        normY = offset.y / viewfinderSize.height,
                                    )
                                    if (viewModel.prefs.hapticsEnabled) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }
                        }
                    },
            ) {
                if (hasCameraPermission) {
                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                textureViewRef = this
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                        surfaceTextureRef = st
                                        controller.start(st, uiState.isFrontCamera, uiState.rawEnabled, uiState.outputSize == PhotoSize.EIGHT_K && !uiState.isNightMode && !uiState.isPanoramaMode)
                                        applyCenterCropTransform(
                                            this@apply,
                                            w,
                                            h,
                                            controller.capabilities.value.previewSize.width,
                                            controller.capabilities.value.previewSize.height,
                                        )
                                    }

                                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                        applyCenterCropTransform(
                                            this@apply,
                                            w,
                                            h,
                                            controller.capabilities.value.previewSize.width,
                                            controller.capabilities.value.previewSize.height,
                                        )
                                    }

                                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                        surfaceTextureRef = null
                                        controller.stop()
                                        return true
                                    }

                                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("FRAMED", color = VideoYellow, fontFamily = FramedMono, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Enable camera access for composition coaching, Auto-Fit framing, and film development.",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(
                                onClick = onRequestPermission,
                                shape = RoundedCornerShape(22.dp),
                                color = VideoYellow,
                            ) {
                                Text(
                                    "Enable Camera",
                                    color = Color.Black,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                            Surface(
                                onClick = onImportPhoto,
                                shape = RoundedCornerShape(22.dp),
                                color = Color(0xFF1E1E20),
                            ) {
                                Text(
                                    "Import Photo",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }

                // ── EXACT VIDEO VIEWFINDER OVERLAYS ──
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val frameRect = computeAspectFrameRect(w, h, uiState.aspectRatio)

                    // Matte black curtains if non-3:4 aspect selected
                    val curtainColor = Color.Black.copy(alpha = 0.85f)
                    if (frameRect.top > 1f) {
                        drawRect(curtainColor, Offset.Zero, Size(w, frameRect.top))
                        drawRect(curtainColor, Offset(0f, frameRect.bottom), Size(w, h - frameRect.bottom))
                    }
                    if (frameRect.left > 1f) {
                        drawRect(curtainColor, Offset(0f, frameRect.top), Size(frameRect.left, frameRect.height))
                        drawRect(curtainColor, Offset(frameRect.right, frameRect.top), Size(w - frameRect.right, frameRect.height))
                    }

                    // Thin 3x3 hairline grid (matching video)
                    drawVideoGrid(frameRect, uiState.gridMode)

                    // Pose Coaching Overlay (mirrored automatically on front camera)
                    uiState.activePose?.let { pose ->
                        PoseGuideCatalog.drawPoseOverlay(
                            scope = this,
                            pose = pose,
                            frameLeft = frameRect.left,
                            frameTop = frameRect.top,
                            frameWidth = frameRect.width,
                            frameHeight = frameRect.height,
                            mirrorHorizontal = uiState.isFrontCamera,
                            opacity = uiState.poseOpacity,
                        )
                    }

                    // Center Horizon Level + Crosshair (or Panorama Sweep Track in Panorama mode)
                    if (uiState.isPanoramaMode) {
                        val trackY = h * 0.5f
                        val barLeft = w * 0.10f
                        val barRight = w * 0.90f
                        val barW = barRight - barLeft
                        drawRoundRect(
                            color = Color.Black.copy(alpha = 0.45f),
                            topLeft = Offset(barLeft, trackY - 26f),
                            size = Size(barW, 52f),
                            cornerRadius = CornerRadius(12f, 12f),
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.55f),
                            start = Offset(barLeft + 14f, trackY),
                            end = Offset(barRight - 14f, trackY),
                            strokeWidth = 2f,
                            cap = StrokeCap.Round,
                        )
                        val progressFrac = (uiState.panoramaAngleDeg / 120f).coerceIn(0f, 1f)
                        val progressX = barLeft + 14f + (barW - 28f) * progressFrac
                        drawLine(
                            color = VideoYellow,
                            start = Offset(barLeft + 14f, trackY),
                            end = Offset(progressX, trackY),
                            strokeWidth = 5f,
                            cap = StrokeCap.Round,
                        )
                        val pitchOffset = (orientation.rollDeg * 1.4f).coerceIn(-18f, 18f)
                        val dotColor = if (abs(orientation.rollDeg) < 3f) VideoGreen else VideoYellow
                        drawCircle(
                            color = dotColor,
                            radius = 8f,
                            center = Offset(progressX, trackY + pitchOffset),
                        )
                    } else {
                        val centerColor = when {
                            tracking.isActive && tracking.isAligned -> VideoGreen
                            tracking.isActive -> VideoYellow
                            orientation.isLevel -> VideoGreen.copy(alpha = 0.85f)
                            else -> VideoYellow.copy(alpha = 0.85f)
                        }
                        drawVideoHorizonAndCrosshair(w, h, orientation.rollDeg, centerColor, showCrosshair = tracking.isActive)
                    }

                    // Yellow Rounded Target Frame + Dashed Vector Line from center crosshair (EXACT match to frame_001.png!)
                    if (tracking.hasMatch && !tracking.isAligned) {
                        tracking.trackedBox?.let { tb ->
                            val rect = Rect(
                                left = tb.left * w,
                                top = tb.top * h,
                                right = tb.right * w,
                                bottom = tb.bottom * h,
                            )
                            // Dashed yellow vector line connecting viewfinder center to target box center
                            drawLine(
                                color = VideoYellow.copy(alpha = 0.85f),
                                start = Offset(w * 0.5f, h * 0.5f),
                                end = rect.center,
                                strokeWidth = 3f,
                                cap = StrokeCap.Round,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
                            )
                            // Rounded yellow target rectangle (exact radius & weight from video!)
                            drawRoundRect(
                                color = VideoYellow,
                                topLeft = rect.topLeft,
                                size = rect.size,
                                cornerRadius = CornerRadius(32f, 32f),
                                style = Stroke(width = 7f),
                            )
                        }
                    }

                    // Custom "Your Frame" drag rectangle
                    val ds = dragStart
                    val dc = dragCurrent
                    if (uiState.isDrawingYourFrame && ds != null && dc != null) {
                        val rect = Rect(
                            left = minOf(ds.x, dc.x),
                            top = minOf(ds.y, dc.y),
                            right = maxOf(ds.x, dc.x),
                            bottom = maxOf(ds.y, dc.y),
                        )
                        drawRoundRect(
                            color = VideoYellow.copy(alpha = 0.14f),
                            topLeft = rect.topLeft,
                            size = rect.size,
                            cornerRadius = CornerRadius(28f, 28f),
                        )
                        drawRoundRect(
                            color = VideoYellow,
                            topLeft = rect.topLeft,
                            size = rect.size,
                            cornerRadius = CornerRadius(28f, 28f),
                            style = Stroke(width = 6f),
                        )
                    }

                    // Tap-to-focus yellow box
                    focusIndicator?.let { pt ->
                        val half = 34f
                        drawRoundRect(
                            color = VideoYellow,
                            topLeft = Offset(pt.x - half, pt.y - half),
                            size = Size(half * 2, half * 2),
                            cornerRadius = CornerRadius(10f, 10f),
                            style = Stroke(width = 3f),
                        )
                    }
                }

                // ── EXACT VIDEO SUBJECT PILL + NIGHT / PANORAMA / PRO SHOT BANNERS ──
                if (uiState.nightCaptureProgress != null) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = VideoGlass,
                        border = BorderStroke(1.dp, VideoYellow.copy(alpha = 0.75f)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(color = VideoYellow, strokeWidth = 1.8.dp, modifier = Modifier.size(13.dp))
                            Text(
                                text = uiState.nightCaptureProgress!!,
                                color = VideoYellow,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                } else if (uiState.isStitchingPanorama) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = VideoGlass,
                        border = BorderStroke(1.dp, VideoYellow.copy(alpha = 0.75f)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(color = VideoYellow, strokeWidth = 1.8.dp, modifier = Modifier.size(13.dp))
                            Text("Stitching ${uiState.outputSize.label} Panorama...", color = VideoYellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else if (uiState.isPanoramaMode) {
                    // Live Panorama Sweep Guide Pill + Progress Bar
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = VideoGlass,
                            border = BorderStroke(1.dp, if (uiState.isRecordingPanorama) VideoYellow else Color.White.copy(alpha = 0.2f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = if (uiState.isRecordingPanorama) {
                                        "→ Pan steadily · ${uiState.panoramaAngleDeg.roundToInt()}° (${uiState.panoramaFrameCount}/8)"
                                    } else {
                                        "${uiState.outputSize.label} Panorama · Tap shutter & pan slowly →"
                                    },
                                    color = if (uiState.isRecordingPanorama) VideoYellow else Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        if (uiState.isRecordingPanorama) {
                            Spacer(Modifier.height(6.dp))
                            // Manual "+ Frame" button fallback for devices without gyro / slow pans
                            Surface(
                                onClick = { captureNextPanoramaFrame(orientation.yawDeg) },
                                shape = RoundedCornerShape(14.dp),
                                color = VideoGlass,
                            ) {
                                Text(
                                    "+ Add Frame",
                                    color = Color.White.copy(alpha = 0.85f),
                                    fontSize = 10.5.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                } else if (uiState.isRunningProShot) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = VideoGlass,
                        border = BorderStroke(1.dp, VideoYellow.copy(alpha = 0.75f)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(color = VideoYellow, strokeWidth = 1.8.dp, modifier = Modifier.size(13.dp))
                            val sensorTag = uiState.proShotSensorLabel?.let { "$it · " } ?: ""
                            Text(
                                text = "Pro · ${sensorTag}${uiState.outputSize.label}",
                                color = VideoYellow,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                } else if (uiState.isDrawingYourFrame) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = VideoGlass,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp),
                    ) {
                        Text(
                            text = "Drag to draw your target frame",
                            color = VideoYellow,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                } else if (uiState.isScanningAutoFrame && !tracking.isActive) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = VideoGlass,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(color = VideoYellow, strokeWidth = 1.8.dp, modifier = Modifier.size(13.dp))
                            Text(
                                text = "Finding best frame…",
                                color = Color.White,
                                fontSize = 12.sp,
                            )
                        }
                    }
                } else if (tracking.isActive) {
                    if (tracking.isAligned) {
                        // EXACT TOP-CENTER PILL WITH GREEN "Ready" BADGE (from frame_024.png / 00:16)
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = VideoGlass,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 14.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = tracking.subjectLabel.ifBlank { "best frame" },
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(VideoGreen)
                                        .padding(horizontal = 9.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = "Ready",
                                        color = Color.Black,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    } else {
                        // EXACT FLOATING SUBJECT PILL BELOW YELLOW BOX WITH DIRECTIONAL ARROW (from frame_001.png!)
                        val box = tracking.trackedBox
                        val arrowChar = when (tracking.arrow) {
                            GuidanceArrow.RIGHT -> "→"
                            GuidanceArrow.LEFT -> "←"
                            GuidanceArrow.UP -> "↑"
                            GuidanceArrow.DOWN -> "↓"
                            GuidanceArrow.UP_RIGHT -> "↗"
                            GuidanceArrow.UP_LEFT -> "↖"
                            GuidanceArrow.DOWN_RIGHT -> "↘"
                            GuidanceArrow.DOWN_LEFT -> "↙"
                            GuidanceArrow.ZOOM_IN -> "⊕"
                            GuidanceArrow.ZOOM_OUT -> "⊖"
                            GuidanceArrow.TILT_LEFT -> "↶"
                            GuidanceArrow.TILT_RIGHT -> "↷"
                            else -> "…"
                        }
                        val pillY = if (box != null && viewfinderSize.height > 0) {
                            ((box.bottom * viewfinderSize.height) + with(density) { 10.dp.toPx() })
                                .toInt()
                                .coerceIn(24, (viewfinderSize.height - with(density) { 105.dp.toPx() }).toInt().coerceAtLeast(24))
                        } else 40

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .offset { IntOffset(0, pillY) },
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = VideoGlass,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = if (tracking.hasMatch) tracking.subjectLabel.ifBlank { "subject" } else "Target lost",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .height(12.dp)
                                            .background(Color.White.copy(alpha = 0.25f)),
                                    )
                                    Text(
                                        text = arrowChar,
                                        color = Color.White.copy(alpha = 0.9f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                } else if (cameraError != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = VideoGlass,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 14.dp),
                    ) {
                        Text(
                            cameraError!!,
                            color = FramedColors.FilmCrimson,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                // Zoom and Auto Fit
                if (hasCameraPermission) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Frosted pill: .5x  1x  2x  4.5x  9x
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(24.dp))
                                .background(VideoGlass)
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            val zoomStops = listOf(0.5f, 1.0f, 2.0f, 4.5f, 9.0f)
                                .filter { it in caps.minZoom..caps.maxZoom && (!uiState.isAutoModeOn || it <= 3f) }
                            zoomStops.forEach { z ->
                                val clampedTarget = z.coerceIn(caps.minZoom, caps.maxZoom)
                                val isSelected = abs(currentZoomState - clampedTarget) < (if (z >= 4f) 0.8f else 0.28f)
                                val label = when (z) {
                                    0.5f -> ".5x"
                                    1.0f -> "1x"
                                    2.0f -> "2x"
                                    4.5f -> "4.5x"
                                    else -> "9x"
                                }
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(width = 36.dp, height = 30.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                                        .clickable {
                                            currentZoomState = clampedTarget
                                            controller.setZoomRatio(clampedTarget)
                                        },
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) VideoYellow else Color.White.copy(alpha = 0.82f),
                                    )
                                }
                            }
                        }

                        // Right circular icon button beside zoom pill:
                        // When AUTO is ON -> ONE-TAP AUTO-ADJUST TO BEST FRAME!
                        // When AUTO is OFF -> Flip Front/Rear camera!
                        if (uiState.isAutoModeOn) {
                            Surface(
                                onClick = {
                                    if (viewModel.prefs.hapticsEnabled) {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    viewModel.triggerAutoFitToBestFrame { nx, ny, targetZ, ev ->
                                        val appliedZ = controller.autoAdjustToTarget(nx, ny, targetZ, ev)
                                        currentZoomState = appliedZ
                                        evValue = ev
                                        appliedZ
                                    }
                                },
                                shape = CircleShape,
                                enabled = tracking.hasMatch,
                                color = if (tracking.isAligned) VideoGreen else VideoYellow,
                                modifier = Modifier.height(38.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    if (uiState.isScanningAutoFrame) {
                                        CircularProgressIndicator(
                                            color = Color.Black,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.CenterFocusStrong,
                                            contentDescription = "Auto-Adjust to Best Frame",
                                            tint = Color.Black,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    Text(
                                        text = "Auto Fit",
                                        color = Color.Black,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        } else {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(VideoGlass)
                                    .clickable {
                                        val nextFront = !uiState.isFrontCamera
                                        viewModel.setFrontCamera(nextFront)
                                        currentZoomState = 1f
                                        controller.switchCamera(nextFront)
                                    },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Cameraswitch,
                                    contentDescription = "Switch Camera",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                if (shutterFlashAlpha > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.White.copy(alpha = shutterFlashAlpha)),
                    )
                }
            }
        }

        // ── EXPANDABLE POSE PICKER DRAWER ──
        AnimatedVisibility(visible = uiState.showPosePicker, enter = fadeIn(), exit = fadeOut()) {
            PosePickerDrawer(
                activePose = uiState.activePose,
                opacity = uiState.poseOpacity,
                onSelectPose = { viewModel.selectPose(it) },
                onOpacityChange = { viewModel.setPoseOpacity(it) },
            )
        }

        // ── EXPANDABLE MANUAL PRO CONTROLS DRAWER ──
        AnimatedVisibility(visible = uiState.showManualControls, enter = fadeIn(), exit = fadeOut()) {
            ManualControlsDrawer(
                isManual = uiState.isManualMode,
                supportsManualSensor = caps.supportsManualSensor,
                evValue = evValue,
                evMin = caps.evRange.lower * caps.evStep,
                evMax = caps.evRange.upper * caps.evStep,
                iso = manualIso,
                isoRange = caps.isoRange.lower..caps.isoRange.upper,
                shutterNs = manualShutterNs,
                shutterRange = caps.exposureTimeRangeNs.lower..caps.exposureTimeRangeNs.upper,
                wbPreset = selectedWb,
                onToggleManual = { manual ->
                    viewModel.setManualMode(manual)
                    if (manual) controller.setManualExposure(true, manualShutterNs, manualIso)
                    else {
                        controller.setManualExposure(false)
                        controller.setEvCompensation(evValue)
                    }
                },
                onEvChange = { ev ->
                    evValue = ev
                    viewModel.setManualMode(false)
                    controller.setEvCompensation(ev)
                },
                onIsoChange = { nextIso ->
                    manualIso = nextIso
                    viewModel.setManualMode(true)
                    controller.setManualExposure(true, manualShutterNs, nextIso)
                },
                onShutterChange = { nextNs ->
                    manualShutterNs = nextNs
                    viewModel.setManualMode(true)
                    controller.setManualExposure(true, nextNs, manualIso)
                },
                onWbChange = { wb ->
                    selectedWb = wb
                    controller.setWhiteBalance(wb)
                },
            )
        }

        // ── EXACT VIDEO PURE-BLACK BOTTOM DECK ──
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black)
                .padding(top = 10.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Keep the live direction and exposure recommendation visible together.
            val hintText = when {
                uiState.isStitchingPanorama -> "Blending seams into ${uiState.outputSize.label} panorama..."
                uiState.isRecordingPanorama -> "Keep arrow level and tap shutter to finish"
                uiState.isPanoramaMode -> "${uiState.outputSize.label} Panorama · Pan horizontally after tapping shutter"
                findingHidden -> "Searching the whole photo for hidden details…"
                uiState.statusBanner != null -> uiState.statusBanner!!
                tracking.isAligned -> "Hold steady  ·  %+.1f EV".format(tracking.evOffset)
                tracking.isActive -> if (tracking.hasMatch) {
                    "%s  ·  %+.1f EV".format(tracking.cue, tracking.evOffset)
                } else tracking.cue
                uiState.isAutoModeOn -> "Hold steady while Auto scans…"
                uiState.isNightMode -> "Night Mode · 6-frame low-light stack active"
                uiState.activePose != null -> uiState.activePose!!.tip
                uiState.isRunningProShot -> "Finding the best composition…"
                currentZoomState > 1.05f && jpegSize != null &&
                    maxOf(jpegSize!!.width, jpegSize!!.height) / currentZoomState < uiState.outputSize.longEdge ->
                    "%.1f× · %s export · Zoom out for finer detail".format(currentZoomState, uiState.outputSize.label)
                uiState.outputSize == PhotoSize.EIGHT_K && jpegSize != null ->
                    if (maxOf(jpegSize!!.width, jpegSize!!.height) < PhotoSize.EIGHT_K.longEdge)
                        "8K export · Upscaled from ${jpegSize!!.width} × ${jpegSize!!.height}"
                    else "8K export · ${jpegSize!!.width} × ${jpegSize!!.height} capture"
                else -> "Auto guides you · Pro and Hidden Shot capture"
            }
            Text(
                text = hintText,
                color = if (tracking.isActive) Color.White.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.42f),
                fontSize = 12.5.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 24.dp),
            )

            Spacer(Modifier.height(10.dp))

            val canShoot = hasCameraPermission && cameraReady && !uiState.isCapturing && !uiState.isRunningProShot &&
                !uiState.isPanoramaMode && !uiState.isStitchingPanorama
            val guiding = uiState.isAutoModeOn || tracking.isActive
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ShotAction(
                    if (guiding) "Cancel" else "Auto",
                    if (guiding) Icons.Rounded.Close else Icons.Rounded.AutoAwesome,
                    canShoot, guiding, Modifier.weight(1f),
                ) {
                    if (guiding) viewModel.clearTracking() else viewModel.startAutoMode(caps.maxZoom)
                }
                ShotAction("Pro", Icons.Rounded.WorkspacePremium, canShoot, uiState.isRunningProShot, Modifier.weight(0.9f)) {
                    launchProShot()
                }
                ShotAction("Hidden Shot", Icons.Rounded.ImageSearch, canShoot, findingHidden, Modifier.weight(1.45f)) {
                    viewModel.clearTracking()
                    performBestShotCapture(overrideLookId = "clean", hiddenShot = true)
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left: Gallery / Contact Sheet Thumbnail (balanced width with right button cluster)
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF1C1C1E))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                            .clickable { viewModel.navigateToLibrary() },
                        contentAlignment = Alignment.Center,
                    ) {
                        val latest = projects.firstOrNull()
                        if (latest != null && File(latest.thumbnailPath).exists()) {
                            AsyncImage(
                                model = File(latest.thumbnailPath),
                                contentDescription = "Library",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = "Library",
                                tint = Color.White.copy(alpha = 0.6f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                // Center: Iconic Framed White Shutter Button (morphs into Stop square during Panorama, rings green on Ready!)
                VideoShutterButton(
                    isReady = tracking.isActive && tracking.isAligned,
                    isRecordingPano = uiState.isRecordingPanorama,
                    isNightMode = uiState.isNightMode,
                    isCapturing = uiState.isCapturing || uiState.isRunningProShot || uiState.isStitchingPanorama,
                    enabled = hasCameraPermission && cameraReady && !uiState.isCapturing && !uiState.isRunningProShot && !uiState.isStitchingPanorama,
                    onClick = {
                        when {
                            uiState.isPanoramaMode -> togglePanoramaCapture()
                            uiState.isNightMode -> performNightModeCapture()
                            else -> performBestShotCapture()
                        }
                    },
                )

                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = { viewModel.toggleAutoCatchBestShot() }) {
                        Icon(Icons.Rounded.Timer, "Auto-Catch Best Shot",
                            tint = if (uiState.autoCatchBestShot) VideoYellow else Color.White)
                    }
                    IconButton(onClick = { viewModel.togglePosePicker() }) {
                        Icon(Icons.Rounded.AccessibilityNew, "Pose Guide",
                            tint = if (uiState.showPosePicker || uiState.activePose != null) VideoYellow else Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun ShotAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    active: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val tint = when {
        active -> Color.Black
        enabled -> VideoYellow
        else -> Color.Gray
    }
    Surface(
        modifier = modifier.height(48.dp),
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (active) VideoYellow else Color(0xFF1C1C1E),
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun VideoShutterButton(
    isReady: Boolean,
    isRecordingPano: Boolean = false,
    isNightMode: Boolean = false,
    isCapturing: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val ringColor by animateColorAsState(
        targetValue = when {
            isRecordingPano -> FramedColors.FilmCrimson
            isReady -> VideoGreen
            isNightMode -> VideoYellow
            else -> Color.White
        },
        label = "shutterRing",
    )
    val fillColor by animateColorAsState(
        targetValue = when {
            isRecordingPano -> FramedColors.FilmCrimson
            isReady -> Color(0xFFF3F8F4)
            isNightMode -> Color(0xFFF7E5A8)
            else -> Color(0xFFE6E6E8)
        },
        label = "shutterFill",
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(76.dp)
            .clip(CircleShape)
            .border(3.dp, ringColor, CircleShape)
            .padding(5.dp)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        if (isRecordingPano) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(fillColor),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(if (enabled) fillColor else Color(0xFF555558)),
                contentAlignment = Alignment.Center,
            ) {
                if (isCapturing) {
                    CircularProgressIndicator(
                        color = Color.Black,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PosePickerDrawer(
    activePose: app.framed.camera.coaching.PoseGuide?,
    opacity: Float,
    onSelectPose: (app.framed.camera.coaching.PoseGuide?) -> Unit,
    onOpacityChange: (Float) -> Unit,
) {
    var selectedCategory by remember { mutableStateOf(PoseCategory.PORTRAIT) }
    val items = remember(selectedCategory) { PoseGuideCatalog.byCategory(selectedCategory) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF111113))
            .padding(vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                onClick = { onSelectPose(null) },
                shape = RoundedCornerShape(14.dp),
                color = if (activePose == null) VideoYellow else Color(0xFF1F1F22),
            ) {
                Text(
                    "Off",
                    fontSize = 11.sp,
                    color = if (activePose == null) Color.Black else Color.White.copy(alpha = 0.7f),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                )
            }
            PoseCategory.entries.forEach { cat ->
                val sel = selectedCategory == cat
                Surface(
                    onClick = { selectedCategory = cat },
                    shape = RoundedCornerShape(14.dp),
                    color = if (sel) Color.White else Color(0xFF1F1F22),
                ) {
                    Text(
                        cat.label,
                        fontSize = 11.sp,
                        color = if (sel) Color.Black else Color.White.copy(alpha = 0.7f),
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items, key = { it.id }) { pose ->
                val isSelected = activePose?.id == pose.id
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(70.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) VideoYellow.copy(alpha = 0.16f) else Color(0xFF1A1A1D))
                        .border(
                            1.dp,
                            if (isSelected) VideoYellow else Color.White.copy(alpha = 0.08f),
                            RoundedCornerShape(10.dp),
                        )
                        .clickable { onSelectPose(if (isSelected) null else pose) }
                        .padding(6.dp),
                ) {
                    Canvas(modifier = Modifier.size(50.dp, 62.dp)) {
                        PoseGuideCatalog.drawPoseOverlay(
                            scope = this,
                            pose = pose,
                            frameLeft = 2f,
                            frameTop = 2f,
                            frameWidth = size.width - 4f,
                            frameHeight = size.height - 4f,
                            mirrorHorizontal = false,
                            opacity = 0.9f,
                            accentColor = if (isSelected) VideoYellow else Color.White,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        pose.name,
                        fontSize = 9.sp,
                        maxLines = 1,
                        color = if (isSelected) VideoYellow else Color.White.copy(alpha = 0.7f),
                    )
                }
            }
        }

        if (activePose != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Opacity", fontSize = 11.sp, color = Color.White.copy(alpha = 0.65f))
                Slider(
                    value = opacity,
                    onValueChange = onOpacityChange,
                    valueRange = 0.15f..0.95f,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = VideoYellow,
                        activeTrackColor = VideoYellow,
                        inactiveTrackColor = Color(0xFF2E2E32),
                    ),
                )
                Text("${(opacity * 100).roundToInt()}%", fontSize = 11.sp, color = Color.White)
            }
        }
    }
}

@Composable
private fun ManualControlsDrawer(
    isManual: Boolean,
    supportsManualSensor: Boolean,
    evValue: Float,
    evMin: Float,
    evMax: Float,
    iso: Int,
    isoRange: IntRange,
    shutterNs: Long,
    shutterRange: LongRange,
    wbPreset: WhiteBalancePreset,
    onToggleManual: (Boolean) -> Unit,
    onEvChange: (Float) -> Unit,
    onIsoChange: (Int) -> Unit,
    onShutterChange: (Long) -> Unit,
    onWbChange: (WhiteBalancePreset) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF111113))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactPill("Auto EV", !isManual) { onToggleManual(false) }
                if (supportsManualSensor) {
                    CompactPill("Manual S/ISO", isManual) { onToggleManual(true) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                WhiteBalancePreset.entries.forEach { wb ->
                    CompactPill(wb.label, wbPreset == wb) { onWbChange(wb) }
                }
            }
        }

        if (!isManual) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("EV", fontSize = 11.sp, color = VideoYellow, modifier = Modifier.width(34.dp))
                Slider(
                    value = evValue,
                    onValueChange = onEvChange,
                    valueRange = evMin.coerceAtLeast(-3f)..evMax.coerceAtMost(3f),
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = VideoYellow,
                        activeTrackColor = VideoYellow,
                        inactiveTrackColor = Color(0xFF2E2E32),
                    ),
                )
                Text("%+.1f".format(evValue), fontSize = 11.sp, color = Color.White, modifier = Modifier.width(42.dp))
            }
        } else {
            val minLog = ln(shutterRange.first.coerceAtLeast(100_000L).toDouble()).toFloat()
            val maxLog = ln(shutterRange.last.coerceAtMost(500_000_000L).toDouble()).toFloat()
            val curLog = ln(shutterNs.coerceIn(shutterRange.first, shutterRange.last).toDouble()).toFloat()
            val shutterLabel = if (shutterNs >= 500_000_000L) "%.1fs".format(shutterNs / 1e9)
            else "1/${(1_000_000_000.0 / shutterNs.coerceAtLeast(1L)).roundToInt()}"

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Shutter", fontSize = 11.sp, color = VideoYellow, modifier = Modifier.width(52.dp))
                Slider(
                    value = curLog.coerceIn(minLog, maxLog),
                    onValueChange = { v -> onShutterChange(kotlin.math.E.pow(v.toDouble()).toLong()) },
                    valueRange = minLog..maxLog,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = VideoYellow, activeTrackColor = VideoYellow, inactiveTrackColor = Color(0xFF2E2E32)),
                )
                Text(shutterLabel, fontSize = 11.sp, color = Color.White, modifier = Modifier.width(46.dp))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ISO", fontSize = 11.sp, color = VideoYellow, modifier = Modifier.width(52.dp))
                Slider(
                    value = iso.toFloat().coerceIn(isoRange.first.toFloat(), isoRange.last.coerceAtMost(6400).toFloat()),
                    onValueChange = { v -> onIsoChange((v / 25f).roundToInt() * 25) },
                    valueRange = isoRange.first.toFloat()..isoRange.last.coerceAtMost(6400).toFloat(),
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = VideoYellow, activeTrackColor = VideoYellow, inactiveTrackColor = Color(0xFF2E2E32)),
                )
                Text("$iso", fontSize = 11.sp, color = Color.White, modifier = Modifier.width(46.dp))
            }
        }
    }
}

@Composable
private fun CompactPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) VideoYellow else Color(0xFF1F1F22),
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            color = if (selected) Color.Black else Color.White.copy(alpha = 0.72f),
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private fun computeAspectFrameRect(viewW: Float, viewH: Float, aspect: AspectRatio): Rect {
    val ratio = aspect.numericRatioOrNull() ?: return Rect(0f, 0f, viewW, viewH)
    val viewRatio = viewW / viewH.coerceAtLeast(1f)
    return if (viewRatio > ratio) {
        val fw = viewH * ratio
        val left = (viewW - fw) * 0.5f
        Rect(left, 0f, left + fw, viewH)
    } else {
        val fh = viewW / ratio
        val top = (viewH - fh) * 0.5f
        Rect(0f, top, viewW, top + fh)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawVideoGrid(
    frame: Rect,
    mode: GridOverlayMode,
) {
    val lineColor = Color.White.copy(alpha = 0.22f)
    when (mode) {
        GridOverlayMode.NONE -> Unit
        GridOverlayMode.RULE_OF_THIRDS -> {
            val t1x = frame.left + frame.width / 3f
            val t2x = frame.left + frame.width * 2f / 3f
            val t1y = frame.top + frame.height / 3f
            val t2y = frame.top + frame.height * 2f / 3f
            drawLine(lineColor, Offset(t1x, frame.top), Offset(t1x, frame.bottom), 1.1f)
            drawLine(lineColor, Offset(t2x, frame.top), Offset(t2x, frame.bottom), 1.1f)
            drawLine(lineColor, Offset(frame.left, t1y), Offset(frame.right, t1y), 1.1f)
            drawLine(lineColor, Offset(frame.left, t2y), Offset(frame.right, t2y), 1.1f)
        }
        GridOverlayMode.GOLDEN_RATIO -> {
            val p1 = 0.382f
            val p2 = 0.618f
            drawLine(lineColor, Offset(frame.left + frame.width * p1, frame.top), Offset(frame.left + frame.width * p1, frame.bottom), 1.1f)
            drawLine(lineColor, Offset(frame.left + frame.width * p2, frame.top), Offset(frame.left + frame.width * p2, frame.bottom), 1.1f)
            drawLine(lineColor, Offset(frame.left, frame.top + frame.height * p1), Offset(frame.right, frame.top + frame.height * p1), 1.1f)
            drawLine(lineColor, Offset(frame.left, frame.top + frame.height * p2), Offset(frame.right, frame.top + frame.height * p2), 1.1f)
        }
        GridOverlayMode.CROSSHAIR -> {
            val cx = frame.center.x
            val cy = frame.center.y
            drawLine(lineColor, Offset(cx - 24f, cy), Offset(cx + 24f, cy), 1.5f)
            drawLine(lineColor, Offset(cx, cy - 24f), Offset(cx, cy + 24f), 1.5f)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawVideoHorizonAndCrosshair(
    w: Float,
    h: Float,
    rollDeg: Float,
    color: Color,
    showCrosshair: Boolean,
) {
    val cx = w * 0.5f
    val cy = h * 0.5f
    val rad = Math.toRadians((-rollDeg).coerceIn(-30f, 30f).toDouble())
    // Thin full-width horizon guide matching frame_001.png & frame_010.png
    val halfLen = w * 0.22f
    val dx = (kotlin.math.cos(rad) * halfLen).toFloat()
    val dy = (kotlin.math.sin(rad) * halfLen).toFloat()

    drawLine(color.copy(alpha = 0.85f), Offset(cx - dx, cy - dy), Offset(cx + dx, cy + dy), 2.2f, StrokeCap.Round)

    if (showCrosshair) {
        val cross = 18f
        drawLine(color, Offset(cx - cross, cy), Offset(cx + cross, cy), 2.6f, StrokeCap.Round)
        drawLine(color, Offset(cx, cy - cross), Offset(cx, cy + cross), 2.6f, StrokeCap.Round)
    }
}

private fun applyCenterCropTransform(
    textureView: TextureView,
    viewWidth: Int,
    viewHeight: Int,
    bufferWidth: Int,
    bufferHeight: Int,
) {
    if (viewWidth <= 0 || viewHeight <= 0 || bufferWidth <= 0 || bufferHeight <= 0) return
    val previewW = minOf(bufferWidth, bufferHeight).toFloat()
    val previewH = maxOf(bufferWidth, bufferHeight).toFloat()
    val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()
    val previewRatio = previewW / previewH

    val scaleX: Float
    val scaleY: Float
    if (viewRatio > previewRatio) {
        scaleX = 1f
        scaleY = (viewWidth / previewRatio) / viewHeight
    } else {
        scaleX = (viewHeight * previewRatio) / viewWidth
        scaleY = 1f
    }
    val matrix = Matrix()
    matrix.setScale(scaleX, scaleY, viewWidth * 0.5f, viewHeight * 0.5f)
    textureView.setTransform(matrix)
}
