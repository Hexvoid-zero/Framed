package app.framed.camera

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import java.io.File
import app.framed.camera.data.PhotoSource
import app.framed.camera.model.PhotoSize
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.framed.camera.camera.PanoramaStitcher4K
import app.framed.camera.camera.PreviewLumaFrame
import app.framed.camera.coaching.CompositionSearch
import app.framed.camera.coaching.Gemini4LiveCoach
import app.framed.camera.coaching.LiveConnectionStatus
import app.framed.camera.coaching.LiveSubjectTracker
import app.framed.camera.coaching.LiveTrackingState
import app.framed.camera.coaching.NormalizedBox
import app.framed.camera.coaching.PoseGuide
import app.framed.camera.data.PhotoProject
import app.framed.camera.editing.AiProGradeEngine
import app.framed.camera.editing.ProGradeProposal
import app.framed.camera.finishing.PrintBorderComposer
import app.framed.camera.gl.OffscreenFilmRenderer
import app.framed.camera.model.AspectRatio
import app.framed.camera.model.BorderStyle
import app.framed.camera.model.EditRecipe
import app.framed.camera.model.FlashMode
import app.framed.camera.model.GridOverlayMode
import app.framed.camera.model.PhotoExifMetadata
import app.framed.camera.presets.FilmLookCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface FramedScreen {
    data object Camera : FramedScreen
    data class Editor(val projectId: String) : FramedScreen
    data object Library : FramedScreen
    data object Settings : FramedScreen
}

data class CameraUiState(
    val aspectRatio: AspectRatio = AspectRatio.RATIO_3_4,
    val flashMode: FlashMode = FlashMode.OFF,
    val isFrontCamera: Boolean = false,
    val isManualMode: Boolean = false,
    val rawEnabled: Boolean = false,
    val autoCatchBestShot: Boolean = false,
    val gridMode: GridOverlayMode = GridOverlayMode.RULE_OF_THIRDS,
    val isNightMode: Boolean = false,
    val nightCaptureProgress: String? = null,
    val isPanoramaMode: Boolean = false,
    val isRecordingPanorama: Boolean = false,
    val isStitchingPanorama: Boolean = false,
    val panoramaFrameCount: Int = 0,
    val panoramaAngleDeg: Float = 0f,
    val proShotSensorLabel: String? = null,
    val isAutoModeOn: Boolean = false,
    val isScanningAutoFrame: Boolean = false,
    val frameEnabled: Boolean = true,
    val outputSize: PhotoSize = PhotoSize.FOUR_K,
    val isRunningProShot: Boolean = false,
    val isDrawingYourFrame: Boolean = false,
    val activePose: PoseGuide? = null,
    val poseOpacity: Float = 0.62f,
    val showPosePicker: Boolean = false,
    val showManualControls: Boolean = false,
    val isCapturing: Boolean = false,
    val statusBanner: String? = null,
)

data class EditorUiState(
    val project: PhotoProject? = null,
    val previewBitmap: Bitmap? = null,
    val lookThumbnails: Map<String, Bitmap> = emptyMap(),
    val proGrades: List<ProGradeProposal> = emptyList(),
    val proGradeThumbnails: Map<String, Bitmap> = emptyMap(),
    val isGeneratingProGrades: Boolean = false,
    val appliedProGradeId: String? = null,
    val recipe: EditRecipe = EditRecipe(),
    val undoStack: List<EditRecipe> = emptyList(),
    val redoStack: List<EditRecipe> = emptyList(),
    val isComparingOriginal: Boolean = false,
    val isExporting: Boolean = false,
    val toastMessage: String? = null,
)

class FramedViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as FramedApplication
    val repo = app.photoRepository
    val prefs = app.preferences

    private val subjectTracker = LiveSubjectTracker()
    @Volatile private var latestLumaFrame: PreviewLumaFrame? = null
    @Volatile private var latestZoom: Float = 1f
    @Volatile private var latestRollDeg: Float = 0f

    private val _screen = MutableStateFlow<FramedScreen>(FramedScreen.Camera)
    val screen: StateFlow<FramedScreen> = _screen.asStateFlow()

    val projects: StateFlow<List<PhotoProject>> = repo.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _cameraUi = MutableStateFlow(
        CameraUiState(
            rawEnabled = prefs.rawCaptureEnabled,
            frameEnabled = prefs.frameEnabled,
            outputSize = if (prefs.eightK) PhotoSize.EIGHT_K else PhotoSize.FOUR_K,
            autoCatchBestShot = prefs.autoCatchBestShot,
            gridMode = prefs.gridOverlayMode,
        ),
    )
    val cameraUi: StateFlow<CameraUiState> = _cameraUi.asStateFlow()

    private val _tracking = MutableStateFlow(LiveTrackingState())
    val tracking: StateFlow<LiveTrackingState> = _tracking.asStateFlow()

    private val _editorUi = MutableStateFlow(EditorUiState())
    val editorUi: StateFlow<EditorUiState> = _editorUi.asStateFlow()

    private val geminiLiveCoach = Gemini4LiveCoach { prefs.geminiApiKey }
    private var scanJob: Job? = null
    private var editorJob: Job? = null

    // ── Navigation ──

    fun navigateToCamera() {
        _screen.value = FramedScreen.Camera
    }

    fun navigateToLibrary() {
        stopAutoMode()
        _screen.value = FramedScreen.Library
    }

    fun navigateToSettings() {
        stopAutoMode()
        _screen.value = FramedScreen.Settings
    }

    fun openEditor(projectId: String) {
        stopAutoMode()
        editorJob?.cancel()
        _editorUi.value = EditorUiState()
        _screen.value = FramedScreen.Editor(projectId)
        editorJob = viewModelScope.launch {
            val project = repo.getProject(projectId) ?: return@launch
            val preview = withContext(Dispatchers.IO) {
                PhotoSource(File(project.originalPath), project.exif.mirrorHorizontal).preview(1800)
            }
            _editorUi.value = EditorUiState(
                project = project,
                previewBitmap = preview,
                lookThumbnails = emptyMap(),
                isGeneratingProGrades = true,
                recipe = project.recipe,
            )
            // Publish local grades and thumbnails without waiting on the network.
            launch {
                launch {
                    loadAiProGradesFor(projectId, preview, project.recipe.finish)
                }

                val baseThumb = thumbnailBase(preview, project.recipe.finish)
                try {
                    // Show the selected look and first row before filling the rest of the strip.
                    val priority = FilmLookCatalog.byId(project.recipe.filmLookId)
                    val ordered = listOf(priority) + FilmLookCatalog.presets.filter { it.id != priority.id }
                    for (batch in ordered.chunked(6)) {
                        val generated = withContext(Dispatchers.Default) {
                            batch.associate { it.id to FilmLookCatalog.generateLookThumbnail(baseThumb, it) }
                        }
                        if (_editorUi.value.project?.id != projectId) break
                        _editorUi.value = _editorUi.value.copy(lookThumbnails = _editorUi.value.lookThumbnails + generated)
                    }
                } finally {
                    baseThumb.recycle()
                }
            }
        }
    }

    private suspend fun thumbnailBase(
        preview: Bitmap,
        finish: app.framed.camera.model.FinishParams,
    ): Bitmap = withContext(Dispatchers.Default) {
        val crop = OffscreenFilmRenderer.cropForFinish(preview, finish.copy(aspectRatio = AspectRatio.ORIGINAL))
        val tile = OffscreenFilmRenderer.cropToAspectRatio(crop, 144f / 184f)
        val scaled = Bitmap.createScaledBitmap(tile, 144, 184, true)
        if (tile !== crop && tile !== scaled) tile.recycle()
        if (crop !== preview && crop !== scaled) crop.recycle()
        if (scaled === preview) scaled.copy(Bitmap.Config.ARGB_8888, false) else scaled
    }

    private suspend fun loadAiProGradesFor(
        projectId: String,
        preview: Bitmap,
        finish: app.framed.camera.model.FinishParams,
    ) {
        val gradeSource = withContext(Dispatchers.Default) {
            OffscreenFilmRenderer.cropForFinish(preview, finish)
        }
        val key = prefs.geminiApiKey.trim()
        val local = withContext(Dispatchers.Default) {
            AiProGradeEngine.buildHistogramAdaptiveFallback(gradeSource, finish)
        }
        publishGrades(projectId, preview, finish, local, key.isNotEmpty())
        if (key.isEmpty()) {
            if (gradeSource !== preview) gradeSource.recycle()
            return
        }
        val proposals = AiProGradeEngine.generateProGrades(
            sourceBitmap = gradeSource,
            currentFinish = finish,
            apiKey = key,
            localProposals = local,
        )
        if (gradeSource !== preview) gradeSource.recycle()
        if (_editorUi.value.project?.id != projectId) return
        if (proposals === local) {
            _editorUi.value = _editorUi.value.copy(isGeneratingProGrades = false)
            return
        }
        publishGrades(projectId, preview, finish, proposals, false)
    }

    private suspend fun publishGrades(
        projectId: String,
        preview: Bitmap,
        finish: app.framed.camera.model.FinishParams,
        proposals: List<ProGradeProposal>,
        refining: Boolean,
    ) {
        val baseThumb = thumbnailBase(preview, finish)
        val thumbs = withContext(Dispatchers.Default) {
            proposals.associate { prop ->
                val basePreset = FilmLookCatalog.byId(prop.recipe.filmLookId)
                val effectivePreset = basePreset.copy(
                    defaultLight = prop.recipe.light,
                    defaultColor = prop.recipe.color,
                )
                prop.id to FilmLookCatalog.generateLookThumbnail(baseThumb, effectivePreset)
            }
        }
        baseThumb.recycle()
        if ((_screen.value as? FramedScreen.Editor)?.projectId == projectId) {
            _editorUi.value = _editorUi.value.copy(
                proGrades = proposals,
                proGradeThumbnails = thumbs,
                isGeneratingProGrades = refining,
            )
        }
    }

    fun applyProGrade(proposal: ProGradeProposal) {
        val current = _editorUi.value
        val mergedRecipe = proposal.recipe.copy(finish = current.recipe.finish)
        commitRecipeChange(mergedRecipe)
        _editorUi.value = _editorUi.value.copy(appliedProGradeId = proposal.id)
    }

    fun regenerateProGrades() {
        val state = _editorUi.value
        val project = state.project ?: return
        val preview = state.previewBitmap ?: return
        if (state.isGeneratingProGrades) return
        _editorUi.value = state.copy(isGeneratingProGrades = true)
        viewModelScope.launch {
            loadAiProGradesFor(project.id, preview, state.recipe.finish)
        }
    }

    @Synchronized
    fun onPreviewLumaFrame(frame: PreviewLumaFrame, currentZoom: Float, currentRollDeg: Float) {
        latestLumaFrame = frame
        latestZoom = currentZoom
        latestRollDeg = currentRollDeg
        if (_tracking.value.isActive) {
            _tracking.value = subjectTracker.update(frame, currentZoom, currentRollDeg)
        }
    }

    fun selectOutputSize(size: PhotoSize) {
        prefs.eightK = size == PhotoSize.EIGHT_K
        _cameraUi.value = _cameraUi.value.copy(outputSize = size)
    }

    fun setFrameEnabled(enabled: Boolean) {
        prefs.frameEnabled = enabled
        _cameraUi.value = _cameraUi.value.copy(frameEnabled = enabled)
    }

    @Synchronized
    fun startAutoMode(zoomLimit: Float) {
        stopAutoMode()
        val frame = latestLumaFrame
        if (frame == null) {
            _cameraUi.value = _cameraUi.value.copy(statusBanner = "Waiting for camera · Tap Auto again")
            return
        }
        val zoom = latestZoom
        val aspect = _cameraUi.value.aspectRatio
        _cameraUi.value = _cameraUi.value.copy(
            isAutoModeOn = true, isScanningAutoFrame = true, isDrawingYourFrame = false,
            statusBanner = null,
        )
        scanJob = viewModelScope.launch {
            val first = geminiLiveCoach.localFrame(frame, zoom, aspect)
            fun lock(result: app.framed.camera.coaching.GeminiLiveCoachingOutput) = synchronized(this@FramedViewModel) {
                val box = qualityCrop(frame, result.subjectBox, aspect)
                subjectTracker.lockTarget(
                    subjectLabel = result.subjectLabel, tip = result.tip,
                    subjectBox = box, idealAnchorBox = result.idealAnchorBox,
                    targetZoom = zoom / maxOf(box.width, box.height), evOffset = result.evOffset,
                    targetRollDeg = result.targetRollDeg, shotScore = result.shotScore,
                    isBestShot = false, suggestedLookId = result.suggestedLookId,
                    liveStatus = result.status, isCustomYourFrame = false,
                    seedFrame = frame, seedZoom = zoom, zoomLimit = zoomLimit,
                )
                _tracking.value = subjectTracker.update(latestLumaFrame ?: frame, latestZoom, latestRollDeg)
                _cameraUi.value = _cameraUi.value.copy(isScanningAutoFrame = false)
            }
            lock(first)
            if (prefs.geminiApiKey.isNotBlank()) {
                val remote = geminiLiveCoach.remoteFrame(frame, zoom, aspect) ?: return@launch
                val current = _tracking.value
                val box = current.trackedBox ?: return@launch
                // Never move the goalposts after fitting, panning, zooming, or reaching Ready.
                val overlooksDetail = remote.targetZoom < zoom * 1.15f && first.targetZoom >= zoom * 1.8f
                if (!overlooksDetail && current.hasMatch && !current.isAutoFitted && !current.isAligned &&
                    !_cameraUi.value.isCapturing && kotlin.math.abs(latestZoom - zoom) < 0.02f &&
                    kotlin.math.abs(box.centerX - first.subjectBox.centerX) < 0.035f &&
                    kotlin.math.abs(box.centerY - first.subjectBox.centerY) < 0.035f
                ) lock(remote)
            }
        }
    }

    @Synchronized
    fun stopAutoMode() {
        scanJob?.cancel()
        scanJob = null
        subjectTracker.clear()
        _tracking.value = LiveTrackingState()
        _cameraUi.value = _cameraUi.value.copy(
            isAutoModeOn = false, isScanningAutoFrame = false, isRunningProShot = false,
            statusBanner = null,
        )
    }

    @Synchronized
    fun onCameraStopped() {
        stopAutoMode()
        latestLumaFrame = null
    }

    fun beginProSetup() {
        stopAutoMode()
        _cameraUi.value = _cameraUi.value.copy(
            isRunningProShot = true, isFrontCamera = false, proShotSensorLabel = null,
            isDrawingYourFrame = false, showPosePicker = false, showManualControls = false,
        )
    }

    fun proUnavailable() {
        _cameraUi.value = _cameraUi.value.copy(isRunningProShot = false, statusBanner = "Camera unavailable · Try Pro again")
    }

    fun triggerProfessionalShot(
        onApplyHardwareAdjust: (normX: Float, normY: Float, zoom: Float, evOffset: Float) -> Float,
        onCaptureProShot: (suggestedLookId: String, proCropBox: NormalizedBox?) -> Unit,
    ) {
        if (!_cameraUi.value.isRunningProShot || _cameraUi.value.isCapturing) return
        val frame = latestLumaFrame ?: return proUnavailable()
        val zoom = latestZoom
        scanJob = viewModelScope.launch {
            val proDirective = geminiLiveCoach.evaluateProfessionalShot(
                frame = frame,
                zoom = zoom,
                aspect = _cameraUi.value.aspectRatio,
            )

            val aspect = _cameraUi.value.aspectRatio
            val box = qualityCrop(frame, proDirective.subjectBox, aspect)
            val safe = CompositionSearch.safeZoom(box, zoom, proDirective.targetZoom)
            val aim = CompositionSearch.afterZoom(box, safe / zoom, frame.uprightRatio, aspect)
            val applied = onApplyHardwareAdjust(aim.centerX, aim.centerY, safe, proDirective.evOffset)
            setManualMode(false)
            // Give metering time to settle and wait for the Camera2 zoom result when changing lenses.
            kotlinx.coroutines.delay(180L)
            var remaining = 12
            while (kotlin.math.abs(latestZoom - applied) > 0.03f && remaining-- > 0) {
                kotlinx.coroutines.delay(25L)
            }
            val proCrop = CompositionSearch.afterZoom(box, applied / zoom, frame.uprightRatio, aspect)
            _cameraUi.value = _cameraUi.value.copy(isRunningProShot = false)
            onCaptureProShot(proDirective.suggestedLookId, proCrop)
        }
    }

    private fun qualityCrop(frame: PreviewLumaFrame, box: NormalizedBox, aspect: AspectRatio): NormalizedBox {
        val minimum = CompositionSearch.minimumFraction(frame.captureLongEdge, frame.appliedZoom, _cameraUi.value.outputSize)
        return CompositionSearch.fit(box.centerX, box.centerY,
            maxOf(minimum, box.width, box.height).coerceAtMost(1f), frame.uprightRatio, aspect)
    }

    @Synchronized
    fun currentAutoCrop(captureZoom: Float): NormalizedBox? {
        val state = _tracking.value
        val frame = latestLumaFrame ?: return null
        val box = state.trackedBox ?: return null
        if (!state.hasMatch || state.isCustomYourFrame || !_cameraUi.value.isAutoModeOn) return null
        return CompositionSearch.afterZoom(box, captureZoom / frame.appliedZoom, frame.uprightRatio, _cameraUi.value.aspectRatio)
    }

    @Synchronized
    fun triggerAutoFitToBestFrame(
        onApplyHardwareAdjust: (normX: Float, normY: Float, zoom: Float, evOffset: Float) -> Float,
    ) {
        val state = _tracking.value
        val box = state.trackedBox ?: return
        if (!state.hasMatch || !_cameraUi.value.isAutoModeOn) return
        val safeZoom = CompositionSearch.safeZoom(box, latestZoom, state.targetZoom)
        val gain = safeZoom / latestZoom
        onApplyHardwareAdjust(
            0.5f + (box.centerX - 0.5f) * gain,
            0.5f + (box.centerY - 0.5f) * gain,
            safeZoom, state.evOffset,
        )
        subjectTracker.markAutoFitted()
        _tracking.value = state.copy(isAligned = false, isBestShot = false, isAutoFitted = true)
        setManualMode(false)
    }

    fun toggleYourFrameDrawing() {
        val entering = !_cameraUi.value.isDrawingYourFrame
        if (entering) {
            stopAutoMode()
        }
        _cameraUi.value = _cameraUi.value.copy(
            isDrawingYourFrame = entering,
            showPosePicker = false,
            showManualControls = false,
        )
    }

    fun lockCustomYourFrame(
        drawnBox: NormalizedBox,
        currentZoom: Float,
        currentRollDeg: Float,
    ) {
        val clamped = drawnBox.clamped()
        val frame = latestLumaFrame
        subjectTracker.lockTarget(
            subjectLabel = "your frame",
            tip = "Align your subject inside the yellow frame.",
            subjectBox = clamped,
            idealAnchorBox = clamped,
            targetZoom = currentZoom,
            evOffset = 0f,
            targetRollDeg = 0f,
            shotScore = 82,
            isBestShot = false,
            suggestedLookId = "clean",
            liveStatus = LiveConnectionStatus.ON_DEVICE,
            isCustomYourFrame = true,
            seedFrame = frame,
            seedZoom = currentZoom,
        )
        _tracking.value = if (frame != null) {
            subjectTracker.update(frame, currentZoom, currentRollDeg)
        } else {
            LiveTrackingState(
                isActive = true,
                isCustomYourFrame = true,
                subjectLabel = "your frame",
                tip = "Align your subject inside the yellow frame.",
                trackedBox = clamped,
                idealAnchorBox = clamped,
            )
        }
        _cameraUi.value = _cameraUi.value.copy(isDrawingYourFrame = false)
    }

    fun clearTracking() {
        stopAutoMode()
    }

    fun toggleNightMode(): Boolean {
        val next = !_cameraUi.value.isNightMode
        _cameraUi.value = _cameraUi.value.copy(
            isNightMode = next,
            isPanoramaMode = if (next) false else _cameraUi.value.isPanoramaMode,
        )
        return next
    }

    fun togglePanoramaMode(): Boolean {
        val next = !_cameraUi.value.isPanoramaMode
        if (next) {
            stopAutoMode()
        }
        _cameraUi.value = _cameraUi.value.copy(
            isPanoramaMode = next,
            isNightMode = if (next) false else _cameraUi.value.isNightMode,
            isRecordingPanorama = false,
            panoramaFrameCount = 0,
            panoramaAngleDeg = 0f,
            showPosePicker = false,
            showManualControls = false,
        )
        return next
    }

    fun setNightCaptureProgress(progress: String?) {
        _cameraUi.value = _cameraUi.value.copy(nightCaptureProgress = progress)
    }

    fun setProShotSensorLabel(label: String?) {
        _cameraUi.value = _cameraUi.value.copy(proShotSensorLabel = label)
    }

    fun setPanoramaRecordingState(
        recording: Boolean,
        frameCount: Int = _cameraUi.value.panoramaFrameCount,
        angleDeg: Float = _cameraUi.value.panoramaAngleDeg,
    ) {
        _cameraUi.value = _cameraUi.value.copy(
            isRecordingPanorama = recording,
            panoramaFrameCount = frameCount,
            panoramaAngleDeg = angleDeg,
        )
    }

    fun finishAndSavePanorama(
        framesJpeg: List<ByteArray>,
        exif: PhotoExifMetadata,
        isFrontCamera: Boolean,
    ) {
        if (framesJpeg.isEmpty()) {
            setPanoramaRecordingState(recording = false, frameCount = 0, angleDeg = 0f)
            return
        }
        val size = _cameraUi.value.outputSize
        _cameraUi.value = _cameraUi.value.copy(
            isRecordingPanorama = false,
            isStitchingPanorama = true,
        )
        viewModelScope.launch {
            runCatching {
                val stitchedBytes = PanoramaStitcher4K.stitchJpegs(
                    targetEdge = size.longEdge,
                    framesJpeg = framesJpeg,
                    isFrontCamera = isFrontCamera,
                )
                val saved = repo.saveCapturedPhoto(
                    jpegBytes = stitchedBytes,
                    outputSize = size,
                    dngFile = null,
                    exif = exif.copy(lensLabel = "${size.label} Panorama"),
                    aspectRatio = AspectRatio.ORIGINAL,
                    isFrontCamera = false,
                    initialLookId = "clean",
                )
                _cameraUi.value = _cameraUi.value.copy(
                    isStitchingPanorama = false,
                    panoramaFrameCount = 0,
                    panoramaAngleDeg = 0f,
                )
                openEditor(saved.id)
            }.onFailure {
                _cameraUi.value = _cameraUi.value.copy(
                    isStitchingPanorama = false,
                    panoramaFrameCount = 0,
                    panoramaAngleDeg = 0f,
                    statusBanner = "Panorama stitch failed: ${it.message}",
                )
            }
        }
    }

    fun toggleAutoCatchBestShot() {
        val next = !_cameraUi.value.autoCatchBestShot
        prefs.autoCatchBestShot = next
        _cameraUi.value = _cameraUi.value.copy(autoCatchBestShot = next)
    }

    fun selectPose(pose: PoseGuide?) {
        _cameraUi.value = _cameraUi.value.copy(activePose = pose)
    }

    fun setPoseOpacity(opacity: Float) {
        _cameraUi.value = _cameraUi.value.copy(poseOpacity = opacity.coerceIn(0.15f, 0.95f))
    }

    fun togglePosePicker() {
        _cameraUi.value = _cameraUi.value.copy(
            showPosePicker = !_cameraUi.value.showPosePicker,
            showManualControls = false,
            isDrawingYourFrame = false,
        )
    }

    fun toggleManualControls() {
        _cameraUi.value = _cameraUi.value.copy(
            showManualControls = !_cameraUi.value.showManualControls,
            showPosePicker = false,
            isDrawingYourFrame = false,
        )
    }

    // ── Stage 2: Camera Controls ──

    fun cycleAspectRatio() {
        stopAutoMode()
        val order = listOf(AspectRatio.RATIO_3_4, AspectRatio.RATIO_4_5, AspectRatio.RATIO_1_1, AspectRatio.RATIO_9_16)
        val idx = order.indexOf(_cameraUi.value.aspectRatio)
        _cameraUi.value = _cameraUi.value.copy(aspectRatio = order[(idx + 1) % order.size])
    }

    fun cycleFlashMode(): FlashMode {
        val next = when (_cameraUi.value.flashMode) {
            FlashMode.OFF -> FlashMode.AUTO
            FlashMode.AUTO -> FlashMode.ON
            FlashMode.ON -> FlashMode.TORCH
            FlashMode.TORCH -> FlashMode.OFF
        }
        _cameraUi.value = _cameraUi.value.copy(flashMode = next)
        return next
    }

    fun cycleGridMode() {
        val all = GridOverlayMode.entries
        val next = all[(all.indexOf(_cameraUi.value.gridMode) + 1) % all.size]
        prefs.gridOverlayMode = next
        _cameraUi.value = _cameraUi.value.copy(gridMode = next)
    }

    fun setFrontCamera(front: Boolean) {
        if (front != _cameraUi.value.isFrontCamera) onCameraStopped()
        _cameraUi.value = _cameraUi.value.copy(isFrontCamera = front)
    }

    fun setManualMode(manual: Boolean) {
        _cameraUi.value = _cameraUi.value.copy(isManualMode = manual)
    }

    fun setRawEnabled(enabled: Boolean) {
        prefs.rawCaptureEnabled = enabled
        _cameraUi.value = _cameraUi.value.copy(rawEnabled = enabled)
    }

    fun setCapturing(capturing: Boolean) {
        _cameraUi.value = _cameraUi.value.copy(isCapturing = capturing)
    }

    fun importPhotoFromPicker(uri: Uri) {
        viewModelScope.launch {
            val project = repo.importFromUri(uri)
            if (project != null) openEditor(project.id)
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            repo.deleteProject(projectId)
            if ((_screen.value as? FramedScreen.Editor)?.projectId == projectId) {
                navigateToCamera()
            }
        }
    }

    // ── Stage 3 & 4: Non-Destructive Film Lab Editor ──

    fun applyFilmLookPreset(presetId: String) {
        val current = _editorUi.value
        val preset = FilmLookCatalog.byId(presetId)
        commitRecipeChange(preset.toRecipe(current.recipe.finish))
        _editorUi.value = _editorUi.value.copy(appliedProGradeId = null)
    }

    fun updateRecipe(transform: (EditRecipe) -> EditRecipe, recordUndo: Boolean = true) {
        val current = _editorUi.value
        val next = transform(current.recipe)
        if (next == current.recipe) return
        if (recordUndo) commitRecipeChange(next)
        else _editorUi.value = current.copy(recipe = next)
    }

    fun pushUndoCheckpoint(beforeDrag: EditRecipe) {
        val current = _editorUi.value
        if (beforeDrag == current.recipe) return
        _editorUi.value = current.copy(
            undoStack = (current.undoStack + beforeDrag).takeLast(30),
            redoStack = emptyList(),
        )
    }

    private fun commitRecipeChange(next: EditRecipe) {
        val current = _editorUi.value
        _editorUi.value = current.copy(
            recipe = next,
            undoStack = (current.undoStack + current.recipe).takeLast(30),
            redoStack = emptyList(),
        )
    }

    fun undoEdit() {
        val current = _editorUi.value
        val prev = current.undoStack.lastOrNull() ?: return
        _editorUi.value = current.copy(
            recipe = prev,
            undoStack = current.undoStack.dropLast(1),
            redoStack = (current.redoStack + current.recipe).takeLast(30),
        )
    }

    fun redoEdit() {
        val current = _editorUi.value
        val next = current.redoStack.lastOrNull() ?: return
        _editorUi.value = current.copy(
            recipe = next,
            undoStack = (current.undoStack + current.recipe).takeLast(30),
            redoStack = current.redoStack.dropLast(1),
        )
    }

    fun resetEdits() {
        val current = _editorUi.value
        commitRecipeChange(
            EditRecipe(
                filmLookId = "clean",
                finish = current.recipe.finish.copy(borderStyle = BorderStyle.PLAIN, dateStampEnabled = false, hiddenCrop = null, proCrop = null),
            ),
        )
    }

    fun setCompareOriginal(comparing: Boolean) {
        _editorUi.value = _editorUi.value.copy(isComparingOriginal = comparing)
    }

    fun persistCurrentEditorChanges(onDone: () -> Unit = {}) {
        val state = _editorUi.value
        val project = state.project ?: run { onDone(); return }
        viewModelScope.launch {
            val thumb = state.previewBitmap?.let { src ->
                runCatching {
                    val developed = OffscreenFilmRenderer.renderToBitmap(src, state.recipe, maxDimension = 540)
                    val finished = PrintBorderComposer.composeFinishedPrint(developed, state.recipe, project.exif)
                    if (developed !== src) developed.recycle()
                    finished
                }.getOrNull()
            }
            repo.updateRecipe(project.id, state.recipe, renderedThumb = thumb)
            thumb?.recycle()
            onDone()
        }
    }

    fun exportToGallery() {
        val state = _editorUi.value
        val project = state.project ?: return
        if (state.isExporting) return

        _editorUi.value = state.copy(isExporting = true, toastMessage = null)
        viewModelScope.launch {
            val msg = runCatching {
                val finished = OffscreenFilmRenderer.renderPrint(project, state.recipe)
                try {
                    PrintBorderComposer.saveToGallery(app, finished).getOrThrow()
                    repo.updateRecipe(project.id, state.recipe, renderedThumb = finished)
                    "Saved ${state.recipe.finish.outputSize.label} (${finished.width}×${finished.height}) to Pictures/Framed"
                } finally {
                    finished.recycle()
                }
            }.getOrElse { err ->
                "Export failed: ${err.message}"
            }
            _editorUi.value = _editorUi.value.copy(isExporting = false, toastMessage = msg)
        }
    }

    fun prepareShareIntent(preferInstagram: Boolean, onIntentReady: (Intent) -> Unit) {
        val state = _editorUi.value
        val project = state.project ?: return
        if (state.isExporting) return

        _editorUi.value = state.copy(isExporting = true, toastMessage = null)
        viewModelScope.launch {
            val result = runCatching {
                val finished = OffscreenFilmRenderer.renderPrint(project, state.recipe)
                try {
                    PrintBorderComposer.createShareIntent(app, finished, preferInstagram).getOrThrow()
                } finally {
                    finished.recycle()
                }
            }
            _editorUi.value = _editorUi.value.copy(
                isExporting = false,
                toastMessage = result.exceptionOrNull()?.let { "Share failed: ${it.message}" },
            )
            result.getOrNull()?.let(onIntentReady)
        }
    }

    fun clearEditorToast() {
        _editorUi.value = _editorUi.value.copy(toastMessage = null)
    }
}
