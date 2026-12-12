package app.framed.camera.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.framed.camera.FramedViewModel
import app.framed.camera.editing.ProGradeProposal
import app.framed.camera.finishing.PrintBorderComposer
import app.framed.camera.gl.FilmLabGLSurfaceView
import app.framed.camera.model.AspectRatio
import app.framed.camera.ui.PhotoSizePicker
import app.framed.camera.gl.OffscreenFilmRenderer
import app.framed.camera.model.BorderStyle
import app.framed.camera.model.ColorWheelGrade
import app.framed.camera.model.CurvePoint
import app.framed.camera.model.DateStampStyle
import app.framed.camera.model.EditRecipe
import app.framed.camera.model.HslChannel
import app.framed.camera.model.LightParams
import app.framed.camera.model.PhotoExifMetadata
import app.framed.camera.model.ToneCurve
import app.framed.camera.presets.FilmLookCatalog
import app.framed.camera.ui.theme.FramedColors
import app.framed.camera.ui.theme.FramedMono
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.framed.camera.data.PhotoSource
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private val EditorYellow = Color(0xFFEBC547)
private val EditorCapsuleBg = Color(0xFF141416)
private val EditorPillActive = Color(0xFF2C2C30)

private enum class VideoEditorTab(val label: String) {
    LOOKS("Looks"),
    ADJUST("Adjust"),
    EFFECTS("Effects"),
    FRAMES("Frames"),
    PRO("Pro"),
}

private enum class AdjustSubTab(val label: String) {
    LIGHT("Light"),
    DETAIL("Detail"),
    HSL("HSL"),
    WHEELS("Wheels"),
    CURVES("Curves"),
    CALIBRATION("Calibrate"),
}

private enum class CurveChannel(val label: String, val color: Color) {
    MASTER("RGB", Color(0xFFF4F2EC)),
    RED("R", Color(0xFFE05252)),
    GREEN("G", Color(0xFF66B96E)),
    BLUE("B", Color(0xFF5383DC)),
}

@Composable
fun FilmLabEditorScreen(
    viewModel: FramedViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val ui by viewModel.editorUi.collectAsState()
    var activeTab by remember { mutableStateOf(VideoEditorTab.LOOKS) }
    var adjustSubTab by remember { mutableStateOf(AdjustSubTab.LIGHT) }
    var selectedHslChannel by remember { mutableStateOf(HslChannel.ORANGE) }
    var selectedCurveChannel by remember { mutableStateOf(CurveChannel.MASTER) }
    var showIntensitySlider by remember { mutableStateOf(false) }
    var showShareChoices by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(ui.toastMessage) {
        if (ui.toastMessage != null) {
            delay(2500)
            viewModel.clearEditorToast()
        }
    }

    val recipe = ui.recipe
    val project = ui.project
    val exif = project?.exif ?: PhotoExifMetadata()

    val hasAdjustDot = recipe.light != LightParams() || recipe.color != EditRecipe().color
    val hasEffectsDot = recipe.effects != EditRecipe().effects
    val hasFramesDot = recipe.finish.hiddenCrop != null || recipe.finish.proCrop != null ||
        recipe.finish.borderStyle != BorderStyle.PLAIN || recipe.finish.dateStampEnabled
    val hasProDot = ui.appliedProGradeId != null

    // Auto-apply AI Master the first time the user opens the Pro section so the photo instantly transforms!
    LaunchedEffect(activeTab, ui.proGrades) {
        if (activeTab == VideoEditorTab.PRO && ui.appliedProGradeId == null && ui.proGrades.isNotEmpty()) {
            viewModel.applyProGrade(ui.proGrades.first())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // ── MINIMALIST VIDEO TOP BAR: Just clean Back arrow (matches frame_019.png / frame_026.png) ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = { viewModel.persistCurrentEditorChanges { onBack() } },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White,
                )
            }

            if (!showShareChoices && project != null) {
                val crop = OffscreenFilmRenderer.cropBounds(exif.width, exif.height, recipe.finish)
                val size = recipe.finish.outputSize
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                    Text("%.1f MP · %d × %d".format(exif.width.toLong() * exif.height / 1_000_000f,
                        exif.width, exif.height), color = Color.White, fontSize = 12.sp, maxLines = 1)
                    val sourceEdge = maxOf(crop.w, crop.h).roundToInt()
                    Text(if (sourceEdge + 1 < size.longEdge) "$sourceEdge → ${size.longEdge} px · Upscaled"
                        else "${size.longEdge} px export",
                        color = Color.White.copy(alpha = 0.62f), fontSize = 10.sp)
                }
                PhotoSizePicker(size, !ui.isExporting) { next ->
                    viewModel.updateRecipe({ it.copy(finish = it.finish.copy(outputSize = next)) })
                }
            }
            if (showShareChoices) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(end = 10.dp),
                ) {
                    Surface(
                        onClick = {
                            showShareChoices = false
                            viewModel.prepareShareIntent(preferInstagram = true) { context.startActivity(it) }
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = EditorYellow,
                    ) {
                        Text(
                            "Instagram",
                            color = Color.Black,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Surface(
                        onClick = {
                            showShareChoices = false
                            viewModel.prepareShareIntent(preferInstagram = false) { context.startActivity(it) }
                        },
                        shape = RoundedCornerShape(16.dp),
                        color = EditorPillActive,
                    ) {
                        Text(
                            "Share",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        // ── CENTER FRAMED PHOTO STAGE (EXACT WHITE SPECS FRAME FROM VIDEO + HOLD-TO-COMPARE) ──
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 18.dp, vertical = 4.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        viewModel.setCompareOriginal(true)
                        waitForUpOrCancellation()
                        viewModel.setCompareOriginal(false)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (ui.previewBitmap == null) {
                CircularProgressIndicator(color = EditorYellow)
            } else {
                val source = ui.previewBitmap!!
                val cropped = remember(source, recipe.finish.hiddenCrop, recipe.finish.proCrop, recipe.finish.aspectRatio) {
                    app.framed.camera.gl.OffscreenFilmRenderer.cropForFinish(source, recipe.finish)
                }
                var detailed by remember(cropped) { mutableStateOf(cropped) }
                LaunchedEffect(cropped) {
                    if (project == null || maxOf(cropped.width, cropped.height) >= 1200 ||
                        (recipe.finish.hiddenCrop == null && recipe.finish.proCrop == null)) return@LaunchedEffect
                    val crop = OffscreenFilmRenderer.cropBounds(exif.width, exif.height, recipe.finish)
                    detailed = withContext(Dispatchers.IO) {
                        runCatching {
                            PhotoSource(File(project.originalPath), exif.mirrorHorizontal).regionPreview(
                                android.graphics.RectF(crop.x, crop.y, crop.x + crop.w, crop.y + crop.h), 2560)
                        }.getOrDefault(cropped)
                    }
                }
                val bmp = if (ui.isComparingOriginal) source else detailed
                val displayRatio = bmp.width.toFloat() / bmp.height
                val activePreset = FilmLookCatalog.byId(recipe.filmLookId)

                LivePrintBorderPreviewFrame(
                    borderStyle = if (ui.isComparingOriginal) BorderStyle.PLAIN else recipe.finish.borderStyle,
                    exif = exif,
                    filmName = activePreset.name,
                    filmCode = activePreset.code,
                ) {
                    Box(
                        modifier = Modifier.aspectRatio(displayRatio.coerceIn(0.45f, 2.2f)),
                    ) {
                        AndroidView(
                            factory = { ctx -> FilmLabGLSurfaceView(ctx) },
                            update = { glView -> glView.updateState(bmp, recipe, ui.isComparingOriginal) },
                            modifier = Modifier.fillMaxSize(),
                        )

                        if (recipe.finish.dateStampEnabled && !ui.isComparingOriginal) {
                            Text(
                                text = PrintBorderComposer.formatDateStamp(exif.dateTakenEpochMs, recipe.finish.dateStampStyle),
                                fontFamily = FramedMono,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                letterSpacing = 1.6.sp,
                                color = Color(0xFFFF722E),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 12.dp, bottom = 10.dp),
                            )
                        }
                    }
                }
            }

            if (ui.isComparingOriginal) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Black.copy(alpha = 0.78f),
                    border = BorderStroke(1.dp, EditorYellow),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp),
                ) {
                    Text(
                        "ORIGINAL",
                        color = EditorYellow,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }

            ui.toastMessage?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xFF1C1C1E),
                    border = BorderStroke(1.dp, EditorYellow),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Check, null, tint = Color(0xFF34C759), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(msg, color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // ── EXACT VIDEO SEGMENTED CAPSULE BAR: Looks | Adjust • | Effects • | Frames • | ✦ Pro ──
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(EditorCapsuleBg)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                VideoEditorTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    val isPro = tab == VideoEditorTab.PRO
                    val showDot = when (tab) {
                        VideoEditorTab.LOOKS -> false
                        VideoEditorTab.ADJUST -> hasAdjustDot
                        VideoEditorTab.EFFECTS -> hasEffectsDot
                        VideoEditorTab.FRAMES -> hasFramesDot
                        VideoEditorTab.PRO -> hasProDot
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (selected) EditorPillActive else Color.Transparent)
                            .clickable { activeTab = tab }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            if (isPro) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = if (selected || hasProDot) EditorYellow else EditorYellow.copy(alpha = 0.72f),
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                            Text(
                                text = tab.label,
                                color = when {
                                    isPro && selected -> EditorYellow
                                    selected -> Color.White
                                    isPro -> EditorYellow.copy(alpha = 0.78f)
                                    else -> Color.White.copy(alpha = 0.56f)
                                },
                                fontSize = 12.5.sp,
                                fontWeight = if (selected || isPro) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                        if (showDot) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(4.5.dp)
                                    .clip(CircleShape)
                                    .background(EditorYellow),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ── ACTIVE TAB CONTENT DECK (152dp height matching video proportions) ──
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp),
        ) {
            when (activeTab) {
                VideoEditorTab.LOOKS -> VideoLooksStrip(
                    recipe = recipe,
                    thumbnails = ui.lookThumbnails,
                    showIntensitySlider = showIntensitySlider,
                    onSelectPreset = { id ->
                        if (recipe.filmLookId == id) {
                            showIntensitySlider = !showIntensitySlider
                        } else {
                            showIntensitySlider = false
                            viewModel.applyFilmLookPreset(id)
                        }
                    },
                    onIntensityChange = { v -> viewModel.updateRecipe({ it.copy(lookIntensity = v) }, recordUndo = false) },
                    onIntensityCommit = { before -> viewModel.pushUndoCheckpoint(before) },
                )

                VideoEditorTab.ADJUST -> AdjustPanel(
                    recipe = recipe,
                    subTab = adjustSubTab,
                    onSelectSubTab = { adjustSubTab = it },
                    selectedHsl = selectedHslChannel,
                    onSelectHsl = { selectedHslChannel = it },
                    selectedCurveChannel = selectedCurveChannel,
                    onSelectCurveChannel = { selectedCurveChannel = it },
                    onUpdate = { fn -> viewModel.updateRecipe(fn, recordUndo = false) },
                    onCommit = { before -> viewModel.pushUndoCheckpoint(before) },
                )

                VideoEditorTab.EFFECTS -> EffectsPanel(
                    recipe = recipe,
                    onUpdate = { fn -> viewModel.updateRecipe(fn, recordUndo = false) },
                    onCommit = { before -> viewModel.pushUndoCheckpoint(before) },
                )

                VideoEditorTab.FRAMES -> FinishPanel(
                    recipe = recipe,
                    exif = exif,
                    onUpdate = { fn -> viewModel.updateRecipe(fn, recordUndo = true) },
                )

                VideoEditorTab.PRO -> ProAiGradePanel(
                    proposals = ui.proGrades,
                    thumbnails = ui.proGradeThumbnails,
                    appliedId = ui.appliedProGradeId,
                    isGenerating = ui.isGeneratingProGrades,
                    onApply = { viewModel.applyProGrade(it) },
                    onRegenerate = { viewModel.regenerateProGrades() },
                )
            }
        }

        // ── EXACT VIDEO BOTTOM ACTION ROW: Delete | Undo Redo | Yellow ✓ Save + Share ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Left: Clean muted "Delete" text button (exact video match!)
            Text(
                text = "Delete",
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showDeleteConfirm = true }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
            )

            // Center: Minimalist Undo & Redo icons
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(
                    onClick = { viewModel.undoEdit() },
                    enabled = ui.undoStack.isNotEmpty(),
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = "Undo",
                        tint = if (ui.undoStack.isNotEmpty()) Color.White.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.22f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = { viewModel.redoEdit() },
                    enabled = ui.redoStack.isNotEmpty(),
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Redo,
                        contentDescription = "Redo",
                        tint = if (ui.redoStack.isNotEmpty()) Color.White.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.22f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // Right: Prominent Yellow `✓ Save` Pill + Circular Share icon
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(EditorCapsuleBg)
                        .clickable { showShareChoices = !showShareChoices },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.IosShare,
                        contentDescription = "Share",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Surface(
                    onClick = { viewModel.exportToGallery() },
                    enabled = !ui.isExporting,
                    shape = RoundedCornerShape(24.dp),
                    color = EditorYellow,
                    modifier = Modifier.height(42.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (ui.isExporting) {
                            CircularProgressIndicator(
                                color = Color.Black,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(15.dp),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Save",
                                tint = Color.Black,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = if (ui.isExporting) "Saving..." else "Save",
                            color = Color.Black,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirm && project != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = Color(0xFF1C1C1E),
            titleContentColor = Color.White,
            textContentColor = Color.White.copy(alpha = 0.72f),
            title = { Text("Delete photo?") },
            text = { Text("This removes the exposure from Framed's library. Any prints already saved to your gallery stay intact.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        viewModel.deleteProject(project.id)
                    },
                ) {
                    Text("Delete", color = FramedColors.FilmCrimson, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = Color.White)
                }
            },
        )
    }
}

/**
 * AI Professional Master Grade Panel (after Frames):
 * Displays Gemini 4's tailored full-stack edits (Look + Light + Color/HSL/Wheels + Effects + Frame)
 * ready to apply in one tap — and 100% non-destructive so every slider remains editable.
 */
@Composable
private fun ProAiGradePanel(
    proposals: List<ProGradeProposal>,
    thumbnails: Map<String, android.graphics.Bitmap>,
    appliedId: String?,
    isGenerating: Boolean,
    onApply: (ProGradeProposal) -> Unit,
    onRegenerate: () -> Unit,
) {
    val activeProposal = proposals.firstOrNull { it.id == appliedId } ?: proposals.firstOrNull()

    if (isGenerating && proposals.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(color = EditorYellow, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Text(
                    "Preparing photo adjustments…",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.5.sp,
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // 3 AI Pro Grade Cards (AI Master, Editorial, Gallery)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            proposals.forEach { prop ->
                val selected = prop.id == appliedId
                val thumb = thumbnails[prop.id]
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(92.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) EditorYellow.copy(alpha = 0.14f) else EditorCapsuleBg)
                        .border(
                            width = if (selected) 1.5.dp else 0.8.dp,
                            color = if (selected) EditorYellow else Color.White.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable { onApply(prop) }
                        .padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(44.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (thumb != null && !thumb.isRecycled) {
                            Image(
                                bitmap = thumb.asImageBitmap(),
                                contentDescription = prop.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(Icons.Rounded.AutoAwesome, null, tint = EditorYellow, modifier = Modifier.size(16.dp))
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (selected) EditorYellow else Color.White.copy(alpha = 0.12f))
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = prop.badge,
                                fontFamily = FramedMono,
                                fontSize = 7.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) Color.Black else EditorYellow,
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = prop.title,
                            color = if (selected) EditorYellow else Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = prop.summaryTags,
                            color = Color.White.copy(alpha = 0.52f),
                            fontSize = 8.5.sp,
                            lineHeight = 10.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Bottom colorist rationale line + Regenerate button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = activeProposal?.let {
                    val src = if (it.isFromGemini) "✦ Gemini · " else "✦ Pro AI: "
                    src + it.rationale
                } ?: "AI-crafted look, light, color & effects.",
                color = Color.White.copy(alpha = 0.68f),
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            )

            Surface(
                onClick = onRegenerate,
                enabled = !isGenerating,
                shape = RoundedCornerShape(14.dp),
                color = EditorCapsuleBg,
                border = BorderStroke(0.8.dp, EditorYellow.copy(alpha = 0.45f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isGenerating) {
                        CircularProgressIndicator(color = EditorYellow, strokeWidth = 1.5.dp, modifier = Modifier.size(11.dp))
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Re-analyze", tint = EditorYellow, modifier = Modifier.size(12.dp))
                    }
                    Text("Refresh", fontSize = 10.sp, color = EditorYellow, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * EXACT VIDEO LOOKS STRIP (from frame_026.png):
 * Tall rounded-corner real miniature photo thumbnails with yellow border + centered 3-slider icon on active tile.
 */
@Composable
private fun VideoLooksStrip(
    recipe: EditRecipe,
    thumbnails: Map<String, android.graphics.Bitmap>,
    showIntensitySlider: Boolean,
    onSelectPreset: (String) -> Unit,
    onIntensityChange: (Float) -> Unit,
    onIntensityCommit: (EditRecipe) -> Unit,
) {
    var beforeDrag by remember { mutableStateOf(recipe) }
    var category by remember { mutableStateOf("All") }
    val sections = remember { listOf("All") + FilmLookCatalog.presets.map { it.category }.distinct() }
    val visible = remember(category) {
        FilmLookCatalog.presets.filter { category == "All" || category == it.category }
    }
    val row = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(category) {
        val selected = visible.indexOfFirst { it.id == recipe.filmLookId }
        row.scrollToItem((selected - 1).coerceAtLeast(0))
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
    ) {
        if (showIntensitySlider) {
            DarkroomSlider(
                label = "INTENSITY",
                value = recipe.lookIntensity,
                range = 0f..1f,
                displayValue = "${(recipe.lookIntensity * 100).roundToInt()}%",
                onValueChange = onIntensityChange,
                onDragStart = { beforeDrag = recipe },
                onDragEnd = { onIntensityCommit(beforeDrag) },
                onReset = {
                    val p = recipe
                    onIntensityChange(1f)
                    onIntensityCommit(p)
                },
            )
            Spacer(Modifier.height(4.dp))
        }

        if (!showIntensitySlider) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(bottom = 7.dp),
            ) {
                items(sections) { section ->
                    val active = category == section
                    Surface(
                        onClick = { category = section },
                        shape = CircleShape,
                        color = if (active) EditorYellow else EditorCapsuleBg,
                    ) {
                        Text(section, fontSize = 11.sp, maxLines = 1, fontWeight = FontWeight.SemiBold,
                            color = if (active) Color.Black else Color.White,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp))
                    }
                }
            }
        }
        LazyRow(
            state = row,
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(visible, key = { it.id }) { preset ->
                val selected = recipe.filmLookId == preset.id
                val thumbBmp = thumbnails[preset.id]
                val tileH = if (showIntensitySlider) 74.dp else 84.dp

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(74.dp)
                        .clickable { onSelectPreset(preset.id) },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(tileH)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF141416))
                            .border(
                                width = if (selected) 1.6.dp else 0.6.dp,
                                color = if (selected) EditorYellow else Color.White.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(10.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (thumbBmp != null && !thumbBmp.isRecycled) {
                            Image(
                                bitmap = thumbBmp.asImageBitmap(),
                                contentDescription = preset.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            CircularProgressIndicator(
                                color = Color.White.copy(alpha = 0.3f),
                                strokeWidth = 1.5.dp,
                                modifier = Modifier.size(16.dp),
                            )
                        }

                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.34f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = "Adjust Intensity",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    Text(
                        text = preset.code,
                        fontSize = 10.sp,
                        letterSpacing = 0.9.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) EditorYellow else Color.White.copy(alpha = 0.56f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun LivePrintBorderPreviewFrame(
    borderStyle: BorderStyle,
    exif: PhotoExifMetadata,
    filmName: String,
    filmCode: String,
    content: @Composable () -> Unit,
) {
    when (borderStyle) {
        BorderStyle.PLAIN -> Box(contentAlignment = Alignment.Center) { content() }

        BorderStyle.WHITE -> Box(
            modifier = Modifier
                .background(Color.White)
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 24.dp),
        ) { content() }

        BorderStyle.PAPER -> Box(
            modifier = Modifier
                .background(Color(0xFFF1EBDF))
                .border(1.dp, Color(0xFFDAD1C1))
                .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 26.dp),
        ) { content() }

        BorderStyle.BLACK -> Box(
            modifier = Modifier
                .background(Color(0xFF0E0E10))
                .border(1.dp, FramedColors.HairlineBorder)
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 22.dp),
        ) {
            Box(
                modifier = Modifier
                    .border(0.75.dp, Color.White.copy(alpha = 0.3f))
                    .padding(3.dp),
            ) { content() }
        }

        BorderStyle.NEGATIVE -> Column(
            modifier = Modifier
                .background(Color(0xFF100E0D))
                .border(1.dp, Color(0xFF2B2622))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SprocketStripRow(label = "FRAMED  $filmCode  SAFETY FILM")
            Spacer(Modifier.height(4.dp))
            Box(modifier = Modifier.weight(1f, fill = false)) { content() }
            Spacer(Modifier.height(4.dp))
            SprocketStripRow(label = "36A ▸")
        }

        // EXACT WHITE SPECS PRINT FRAME FROM frame_019.png & frame_026.png!
        BorderStyle.SPECS -> Column(
            modifier = Modifier
                .background(Color.White)
                .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(modifier = Modifier.weight(1f, fill = false)) { content() }
            Spacer(Modifier.height(10.dp))
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = Color(0xFF7A7A80), fontWeight = FontWeight.Normal)) {
                        append("Shot on ")
                    }
                    withStyle(SpanStyle(color = Color(0xFF141416), fontWeight = FontWeight.Bold)) {
                        append(exif.cameraModel.ifBlank { "Android" })
                    }
                    withStyle(SpanStyle(color = Color(0xFF7A7A80), fontWeight = FontWeight.Normal)) {
                        append("  $filmName")
                    }
                },
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${exif.formattedFocal()}   ${exif.formattedAperture()}   ${exif.formattedShutter()}   ${exif.formattedIso()}",
                fontSize = 8.5.sp,
                color = Color(0xFF8C8C92),
                letterSpacing = 0.4.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SprocketStripRow(label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 2.dp)) {
            repeat(7) {
                Box(
                    modifier = Modifier
                        .size(width = 12.dp, height = 8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFF2A2826))
                        .border(0.5.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(2.dp)),
                )
            }
        }
        Text(label, fontFamily = FramedMono, fontSize = 7.sp, fontWeight = FontWeight.Bold, color = Color(0xFFE4A04A), letterSpacing = 1.sp)
    }
}

// ── ADJUST TAB (LIGHT + COLOR: HSL / WHEELS / CURVES / CALIBRATE) ──
@Composable
private fun AdjustPanel(
    recipe: EditRecipe,
    subTab: AdjustSubTab,
    onSelectSubTab: (AdjustSubTab) -> Unit,
    selectedHsl: HslChannel,
    onSelectHsl: (HslChannel) -> Unit,
    selectedCurveChannel: CurveChannel,
    onSelectCurveChannel: (CurveChannel) -> Unit,
    onUpdate: ((EditRecipe) -> EditRecipe) -> Unit,
    onCommit: (EditRecipe) -> Unit,
) {
    var before by remember { mutableStateOf(recipe) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AdjustSubTab.entries.forEach { st ->
                val sel = subTab == st
                Surface(
                    onClick = { onSelectSubTab(st) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (sel) EditorYellow else EditorCapsuleBg,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 5.dp)) {
                        Text(
                            st.label,
                            fontSize = 10.sp,
                            color = if (sel) Color.Black else Color.White.copy(alpha = 0.65f),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        when (subTab) {
            AdjustSubTab.LIGHT -> {
                val l = recipe.light
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    DarkroomSlider("EXPOSURE", l.exposure, -2f..2f, "%+.2f".format(l.exposure),
                        { v -> onUpdate { it.copy(light = it.light.copy(exposure = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(light = it.light.copy(exposure = 0f)) }; onCommit(p) })
                    DarkroomSlider("CONTRAST", l.contrast, -1f..1f, "%+.0f".format(l.contrast * 100),
                        { v -> onUpdate { it.copy(light = it.light.copy(contrast = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(light = it.light.copy(contrast = 0f)) }; onCommit(p) })
                    DarkroomSlider("HIGHLIGHTS", l.highlights, -1f..1f, "%+.0f".format(l.highlights * 100),
                        { v -> onUpdate { it.copy(light = it.light.copy(highlights = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(light = it.light.copy(highlights = 0f)) }; onCommit(p) })
                    DarkroomSlider("SHADOWS", l.shadows, -1f..1f, "%+.0f".format(l.shadows * 100),
                        { v -> onUpdate { it.copy(light = it.light.copy(shadows = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(light = it.light.copy(shadows = 0f)) }; onCommit(p) })
                    DarkroomSlider("WHITES", l.whites, -1f..1f, "%+.0f".format(l.whites * 100),
                        { v -> onUpdate { it.copy(light = it.light.copy(whites = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(light = it.light.copy(whites = 0f)) }; onCommit(p) })
                    DarkroomSlider("BLACKS", l.blacks, -1f..1f, "%+.0f".format(l.blacks * 100),
                        { v -> onUpdate { it.copy(light = it.light.copy(blacks = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(light = it.light.copy(blacks = 0f)) }; onCommit(p) })
                    DarkroomSlider("FADE", l.fade, 0f..1f, "${(l.fade * 100).roundToInt()}%",
                        { v -> onUpdate { it.copy(light = it.light.copy(fade = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(light = it.light.copy(fade = 0f)) }; onCommit(p) })
                    DarkroomSlider("TEMP", l.temperature, -1f..1f, "%+.0f".format(l.temperature * 100),
                        { v -> onUpdate { it.copy(light = it.light.copy(temperature = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(light = it.light.copy(temperature = 0f)) }; onCommit(p) })
                    DarkroomSlider("TINT", l.tint, -1f..1f, "%+.0f".format(l.tint * 100),
                        { v -> onUpdate { it.copy(light = it.light.copy(tint = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(light = it.light.copy(tint = 0f)) }; onCommit(p) })
                }
            }

            AdjustSubTab.DETAIL -> {
                val light = recipe.light
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    StudioSlider("SHARPNESS", light.sharpen, recipe, onUpdate, onCommit) { r, v -> r.copy(light = r.light.copy(sharpen = v)) }
                    StudioSlider("DENOISE", light.denoise, recipe, onUpdate, onCommit) { r, v -> r.copy(light = r.light.copy(denoise = v)) }
                    StudioSlider("COLOR NOISE", light.colorNoise, recipe, onUpdate, onCommit) { r, v -> r.copy(light = r.light.copy(colorNoise = v)) }
                    StudioSlider("TEXTURE", light.texture, recipe, onUpdate, onCommit, true) { r, v -> r.copy(light = r.light.copy(texture = v)) }
                    StudioSlider("CLARITY", light.clarity, recipe, onUpdate, onCommit, true) { r, v -> r.copy(light = r.light.copy(clarity = v)) }
                    StudioSlider("DEHAZE", light.dehaze, recipe, onUpdate, onCommit, true) { r, v -> r.copy(light = r.light.copy(dehaze = v)) }
                    StudioSlider("MIDTONES", light.midtones, recipe, onUpdate, onCommit, true) { r, v -> r.copy(light = r.light.copy(midtones = v)) }
                    StudioSlider("ROLLOFF", light.rolloff, recipe, onUpdate, onCommit) { r, v -> r.copy(light = r.light.copy(rolloff = v)) }
                }
            }

            AdjustSubTab.HSL -> {
                val adj = recipe.color.hslFor(selectedHsl)
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        HslChannel.entries.forEach { ch ->
                            val sel = ch == selectedHsl
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(Color(ch.swatchHex))
                                    .border(if (sel) 2.dp else 1.dp, if (sel) Color.White else Color.Black, CircleShape)
                                    .clickable { onSelectHsl(ch) },
                            )
                        }
                    }
                    DarkroomSlider("${selectedHsl.label.uppercase()} HUE", adj.hue, -1f..1f, "%+.0f".format(adj.hue * 30),
                        { v -> onUpdate { r -> r.copy(color = r.color.copy(hsl = r.color.hsl + (selectedHsl to adj.copy(hue = v)))) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { r -> r.copy(color = r.color.copy(hsl = r.color.hsl + (selectedHsl to adj.copy(hue = 0f)))) }; onCommit(p) })
                    DarkroomSlider("${selectedHsl.label.uppercase()} SAT", adj.saturation, -1f..1f, "%+.0f".format(adj.saturation * 100),
                        { v -> onUpdate { r -> r.copy(color = r.color.copy(hsl = r.color.hsl + (selectedHsl to adj.copy(saturation = v)))) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { r -> r.copy(color = r.color.copy(hsl = r.color.hsl + (selectedHsl to adj.copy(saturation = 0f)))) }; onCommit(p) })
                    DarkroomSlider("${selectedHsl.label.uppercase()} LUM", adj.luminance, -1f..1f, "%+.0f".format(adj.luminance * 100),
                        { v -> onUpdate { r -> r.copy(color = r.color.copy(hsl = r.color.hsl + (selectedHsl to adj.copy(luminance = v)))) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { r -> r.copy(color = r.color.copy(hsl = r.color.hsl + (selectedHsl to adj.copy(luminance = 0f)))) }; onCommit(p) })
                }
            }

            AdjustSubTab.WHEELS -> {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ColorWheelControl("SHADOWS", recipe.color.shadowsWheel,
                        { w -> onUpdate { it.copy(color = it.color.copy(shadowsWheel = w)) } },
                        { before = recipe }, { onCommit(before) })
                    ColorWheelControl("MIDTONES", recipe.color.midtonesWheel,
                        { w -> onUpdate { it.copy(color = it.color.copy(midtonesWheel = w)) } },
                        { before = recipe }, { onCommit(before) })
                    ColorWheelControl("HIGHLIGHTS", recipe.color.highlightsWheel,
                        { w -> onUpdate { it.copy(color = it.color.copy(highlightsWheel = w)) } },
                        { before = recipe }, { onCommit(before) })
                }
            }

            AdjustSubTab.CURVES -> {
                val activeCurve = when (selectedCurveChannel) {
                    CurveChannel.MASTER -> recipe.color.masterCurve
                    CurveChannel.RED -> recipe.color.redCurve
                    CurveChannel.GREEN -> recipe.color.greenCurve
                    CurveChannel.BLUE -> recipe.color.blueCurve
                }
                fun writeCurve(next: ToneCurve) {
                    onUpdate { r ->
                        val nextColor = when (selectedCurveChannel) {
                            CurveChannel.MASTER -> r.color.copy(masterCurve = next)
                            CurveChannel.RED -> r.color.copy(redCurve = next)
                            CurveChannel.GREEN -> r.color.copy(greenCurve = next)
                            CurveChannel.BLUE -> r.color.copy(blueCurve = next)
                        }
                        r.copy(color = nextColor)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        CurveChannel.entries.forEach { ch ->
                            val sel = selectedCurveChannel == ch
                            Surface(
                                onClick = { onSelectCurveChannel(ch) },
                                shape = RoundedCornerShape(6.dp),
                                color = if (sel) ch.color else EditorCapsuleBg,
                                modifier = Modifier.width(46.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 3.dp)) {
                                    Text(ch.label, fontSize = 9.sp, color = if (sel) Color.Black else ch.color, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    InteractiveToneCurveCanvas(
                        curve = activeCurve,
                        lineColor = selectedCurveChannel.color,
                        onChange = { writeCurve(it) },
                        onStart = { before = recipe },
                        onEnd = { onCommit(before) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(8.dp))
                            .background(EditorCapsuleBg)
                            .border(0.8.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(8.dp)),
                    )
                }
            }

            AdjustSubTab.CALIBRATION -> {
                val c = recipe.color
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    DarkroomSlider("SATURATION", c.saturation, -1f..1f, "%+.0f".format(c.saturation * 100),
                        { v -> onUpdate { it.copy(color = it.color.copy(saturation = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(color = it.color.copy(saturation = 0f)) }; onCommit(p) })
                    DarkroomSlider("VIBRANCE", c.vibrance, -1f..1f, "%+.0f".format(c.vibrance * 100),
                        { v -> onUpdate { it.copy(color = it.color.copy(vibrance = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(color = it.color.copy(vibrance = 0f)) }; onCommit(p) })
                    DarkroomSlider("RED HUE", c.redPrimaryHue, -1f..1f, "%+.0f".format(c.redPrimaryHue * 100),
                        { v -> onUpdate { it.copy(color = it.color.copy(redPrimaryHue = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(color = it.color.copy(redPrimaryHue = 0f)) }; onCommit(p) })
                    DarkroomSlider("GREEN HUE", c.greenPrimaryHue, -1f..1f, "%+.0f".format(c.greenPrimaryHue * 100),
                        { v -> onUpdate { it.copy(color = it.color.copy(greenPrimaryHue = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(color = it.color.copy(greenPrimaryHue = 0f)) }; onCommit(p) })
                    DarkroomSlider("BLUE HUE", c.bluePrimaryHue, -1f..1f, "%+.0f".format(c.bluePrimaryHue * 100),
                        { v -> onUpdate { it.copy(color = it.color.copy(bluePrimaryHue = v)) } },
                        { before = recipe }, { onCommit(before) },
                        { val p = recipe; onUpdate { it.copy(color = it.color.copy(bluePrimaryHue = 0f)) }; onCommit(p) })
                }
            }
        }
    }
}

@Composable
private fun StudioSlider(
    label: String, value: Float, recipe: EditRecipe,
    update: ((EditRecipe) -> EditRecipe) -> Unit, commit: (EditRecipe) -> Unit,
    signed: Boolean = false, change: (EditRecipe, Float) -> EditRecipe,
) {
    var before by remember { mutableStateOf(recipe) }
    DarkroomSlider(label, value, if (signed) -1f..1f else 0f..1f, "${(value * 100).roundToInt()}%",
        { v -> update { change(it, v) } }, { before = recipe }, { commit(before) },
        { update { change(it, 0f) }; commit(recipe) })
}

@Composable
private fun EffectsPanel(
    recipe: EditRecipe,
    onUpdate: ((EditRecipe) -> EditRecipe) -> Unit,
    onCommit: (EditRecipe) -> Unit,
) {
    val e = recipe.effects
    var before by remember { mutableStateOf(recipe) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        StudioSlider("BLEACH BYPASS", e.bypass, recipe, onUpdate, onCommit) { r, v -> r.copy(effects = r.effects.copy(bypass = v)) }
        StudioSlider("SPOTLIGHT", e.spotlight, recipe, onUpdate, onCommit) { r, v -> r.copy(effects = r.effects.copy(spotlight = v)) }
        StudioSlider("MIST", e.mist, recipe, onUpdate, onCommit) { r, v -> r.copy(effects = r.effects.copy(mist = v)) }
        StudioSlider("SEPIA", e.sepia, recipe, onUpdate, onCommit) { r, v -> r.copy(effects = r.effects.copy(sepia = v)) }
        StudioSlider("PRISM", e.prism, recipe, onUpdate, onCommit) { r, v -> r.copy(effects = r.effects.copy(prism = v)) }
        StudioSlider("EDGE LIGHT", e.edgeLight, recipe, onUpdate, onCommit) { r, v -> r.copy(effects = r.effects.copy(edgeLight = v)) }
        DarkroomSlider("GRAIN", e.grainAmount, 0f..1f, "${(e.grainAmount * 100).roundToInt()}%",
            { v -> onUpdate { it.copy(effects = it.effects.copy(grainAmount = v)) } },
            { before = recipe }, { onCommit(before) },
            { val p = recipe; onUpdate { it.copy(effects = it.effects.copy(grainAmount = 0f)) }; onCommit(p) })
        DarkroomSlider("GRAIN SIZE", e.grainSize, 0f..1f, "${(e.grainSize * 100).roundToInt()}%",
            { v -> onUpdate { it.copy(effects = it.effects.copy(grainSize = v)) } },
            { before = recipe }, { onCommit(before) },
            { val p = recipe; onUpdate { it.copy(effects = it.effects.copy(grainSize = 0.45f)) }; onCommit(p) })
        DarkroomSlider("HALATION", e.halation, 0f..1f, "${(e.halation * 100).roundToInt()}%",
            { v -> onUpdate { it.copy(effects = it.effects.copy(halation = v)) } },
            { before = recipe }, { onCommit(before) },
            { val p = recipe; onUpdate { it.copy(effects = it.effects.copy(halation = 0f)) }; onCommit(p) })
        DarkroomSlider("GLOW", e.glow, 0f..1f, "${(e.glow * 100).roundToInt()}%",
            { v -> onUpdate { it.copy(effects = it.effects.copy(glow = v)) } },
            { before = recipe }, { onCommit(before) },
            { val p = recipe; onUpdate { it.copy(effects = it.effects.copy(glow = 0f)) }; onCommit(p) })
        DarkroomSlider("LIGHT LEAKS", e.lightLeaks, 0f..1f, "${(e.lightLeaks * 100).roundToInt()}%",
            { v -> onUpdate { it.copy(effects = it.effects.copy(lightLeaks = v)) } },
            { before = recipe }, { onCommit(before) },
            { val p = recipe; onUpdate { it.copy(effects = it.effects.copy(lightLeaks = 0f)) }; onCommit(p) })
        DarkroomSlider("SCRATCHES", e.scratches, 0f..1f, "${(e.scratches * 100).roundToInt()}%",
            { v -> onUpdate { it.copy(effects = it.effects.copy(scratches = v)) } },
            { before = recipe }, { onCommit(before) },
            { val p = recipe; onUpdate { it.copy(effects = it.effects.copy(scratches = 0f)) }; onCommit(p) })
        DarkroomSlider("DUST", e.dust, 0f..1f, "${(e.dust * 100).roundToInt()}%",
            { v -> onUpdate { it.copy(effects = it.effects.copy(dust = v)) } },
            { before = recipe }, { onCommit(before) },
            { val p = recipe; onUpdate { it.copy(effects = it.effects.copy(dust = 0f)) }; onCommit(p) })
        DarkroomSlider("MOTION", e.motion, 0f..1f, "${(e.motion * 100).roundToInt()}%",
            { v -> onUpdate { it.copy(effects = it.effects.copy(motion = v)) } },
            { before = recipe }, { onCommit(before) },
            { val p = recipe; onUpdate { it.copy(effects = it.effects.copy(motion = 0f)) }; onCommit(p) })
        DarkroomSlider("VIGNETTE", e.vignette, 0f..1f, "${(e.vignette * 100).roundToInt()}%",
            { v -> onUpdate { it.copy(effects = it.effects.copy(vignette = v)) } },
            { before = recipe }, { onCommit(before) },
            { val p = recipe; onUpdate { it.copy(effects = it.effects.copy(vignette = 0f)) }; onCommit(p) })
    }
}

@Composable
private fun FinishPanel(
    recipe: EditRecipe,
    exif: PhotoExifMetadata,
    onUpdate: ((EditRecipe) -> EditRecipe) -> Unit,
) {
    val f = recipe.finish
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (f.hiddenOptions.size > 1 && f.hiddenCrop != null) {
            Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                f.hiddenOptions.forEachIndexed { index, box ->
                    val selected = f.hiddenCrop == box
                    Surface(
                        onClick = { onUpdate { it.copy(finish = it.finish.copy(hiddenCrop = box)) } },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) EditorYellow else EditorCapsuleBg,
                    ) {
                        Text("Shot ${index + 1}", color = if (selected) Color.Black else Color.White,
                            fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                    }
                }
            }
        }
        if (f.hiddenCrop != null || f.proCrop != null) {
            Surface(
                onClick = {
                    onUpdate { it.copy(finish = it.finish.copy(hiddenCrop = null, proCrop = null, aspectRatio = AspectRatio.ORIGINAL)) }
                },
                shape = RoundedCornerShape(10.dp),
                color = EditorCapsuleBg,
                modifier = Modifier.padding(horizontal = 14.dp),
            ) {
                Text("Restore full photo", color = EditorYellow, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(BorderStyle.entries) { style ->
                val sel = f.borderStyle == style
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(78.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (sel) EditorYellow.copy(alpha = 0.16f) else EditorCapsuleBg)
                        .border(1.dp, if (sel) EditorYellow else Color.White.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                        .clickable { onUpdate { it.copy(finish = it.finish.copy(borderStyle = style)) } }
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                ) {
                    Text(style.displayName, fontSize = 11.sp, color = if (sel) EditorYellow else Color.White, fontWeight = FontWeight.SemiBold)
                    Text(style.subtitle, fontSize = 8.sp, color = Color.White.copy(alpha = 0.48f), maxLines = 1)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Crop", fontSize = 11.sp, color = Color.White.copy(alpha = 0.6f))
            AspectRatio.entries.forEach { ar ->
                val sel = f.aspectRatio == ar
                Surface(
                    onClick = { onUpdate { it.copy(finish = it.finish.copy(aspectRatio = ar)) } },
                    shape = RoundedCornerShape(10.dp),
                    color = if (sel) EditorYellow else EditorCapsuleBg,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 5.dp)) {
                        Text(ar.label, fontSize = 10.sp, color = if (sel) Color.Black else Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Date Stamp", fontSize = 12.sp, color = Color.White)
                Text(
                    PrintBorderComposer.formatDateStamp(exif.dateTakenEpochMs, f.dateStampStyle),
                    fontFamily = FramedMono,
                    fontSize = 10.sp,
                    color = Color(0xFFFF722E),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (f.dateStampEnabled) {
                    DateStampStyle.entries.forEach { ds ->
                        val sel = f.dateStampStyle == ds
                        Surface(
                            onClick = { onUpdate { it.copy(finish = it.finish.copy(dateStampStyle = ds)) } },
                            shape = RoundedCornerShape(8.dp),
                            color = if (sel) EditorYellow else EditorCapsuleBg,
                        ) {
                            Text(
                                ds.displayName,
                                fontSize = 8.5.sp,
                                fontFamily = FramedMono,
                                color = if (sel) Color.Black else Color.White.copy(alpha = 0.7f),
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                Switch(
                    checked = f.dateStampEnabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(finish = it.finish.copy(dateStampEnabled = checked)) } },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = EditorYellow),
                )
            }
        }
    }
}

@Composable
private fun DarkroomSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    displayValue: String,
    onValueChange: (Float) -> Unit,
    onDragStart: () -> Unit,
    onDragEnd: () -> Unit,
    onReset: () -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontFamily = FramedMono,
            color = Color.White.copy(alpha = 0.65f),
            modifier = Modifier.width(92.dp).clickable { onReset() },
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = {
                if (!dragging) {
                    dragging = true
                    onDragStart()
                }
                onValueChange(it)
            },
            onValueChangeFinished = {
                dragging = false
                onDragEnd()
            },
            valueRange = range,
            modifier = Modifier.weight(1f).height(30.dp),
            colors = SliderDefaults.colors(
                thumbColor = EditorYellow,
                activeTrackColor = EditorYellow,
                inactiveTrackColor = Color(0xFF28282C),
            ),
        )
        Text(
            text = displayValue,
            fontSize = 10.sp,
            fontFamily = FramedMono,
            color = Color.White,
            modifier = Modifier.width(42.dp),
        )
    }
}

@Composable
private fun ColorWheelControl(
    label: String,
    grade: ColorWheelGrade,
    onChange: (ColorWheelGrade) -> Unit,
    onStart: () -> Unit,
    onEnd: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            modifier = Modifier
                .size(78.dp)
                .pointerInput(grade) {
                    detectDragGestures(
                        onDragStart = { onStart() },
                        onDragEnd = { onEnd() },
                        onDragCancel = { onEnd() },
                    ) { change, _ ->
                        change.consume()
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f
                        val r = (minOf(size.width, size.height) * 0.46f).coerceAtLeast(1f)
                        val dx = change.position.x - cx
                        val dy = change.position.y - cy
                        val sat = (hypot(dx, dy) / r).coerceIn(0f, 1f)
                        val hue = ((Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat() + 360f) % 360f)
                        onChange(grade.copy(hueDeg = hue, saturation = sat))
                    }
                }
                .clickable {
                    onStart()
                    onChange(ColorWheelGrade())
                    onEnd()
                },
        ) {
            val radius = size.minDimension * 0.46f
            drawCircle(
                brush = Brush.sweepGradient(
                    listOf(Color(0xFFE05252), Color(0xFFE4C94E), Color(0xFF66B96E), Color(0xFF4CB7C4), Color(0xFF5383DC), Color(0xFFD45FA2), Color(0xFFE05252)),
                ),
                radius = radius,
                center = center,
                alpha = 0.72f,
            )
            drawCircle(
                brush = Brush.radialGradient(listOf(Color(0xFF1A1A20), Color.Transparent), center = center, radius = radius),
                radius = radius,
                center = center,
            )
            val rad = Math.toRadians(grade.hueDeg.toDouble())
            val px = center.x + (cos(rad) * grade.saturation * radius).toFloat()
            val py = center.y + (sin(rad) * grade.saturation * radius).toFloat()
            drawCircle(Color.White, radius = 5.5f, center = Offset(px, py))
            drawCircle(Color.Black, radius = 5.5f, center = Offset(px, py), style = Stroke(1.5f))
        }
        Spacer(Modifier.height(3.dp))
        Text(label, fontSize = 8.5.sp, fontFamily = FramedMono, color = Color.White.copy(alpha = 0.6f))
    }
}

@Composable
private fun InteractiveToneCurveCanvas(
    curve: ToneCurve,
    lineColor: Color,
    onChange: (ToneCurve) -> Unit,
    onStart: () -> Unit,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activePointIdx by remember { mutableIntStateOf(-1) }

    Canvas(
        modifier = modifier.pointerInput(curve) {
            detectDragGestures(
                onDragStart = { offset ->
                    onStart()
                    val nx = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val ny = (1f - offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                    activePointIdx = curve.points.indices.minByOrNull { i ->
                        hypot(curve.points[i].x - nx, curve.points[i].y - ny)
                    } ?: -1
                },
                onDragEnd = { activePointIdx = -1; onEnd() },
                onDragCancel = { activePointIdx = -1; onEnd() },
            ) { change, _ ->
                change.consume()
                val idx = activePointIdx
                if (idx in curve.points.indices) {
                    val ny = (1f - change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val updated = curve.points.toMutableList()
                    updated[idx] = CurvePoint(updated[idx].x, ny)
                    onChange(ToneCurve(updated))
                }
            }
        },
    ) {
        val w = size.width
        val h = size.height
        val gridCol = Color.White.copy(alpha = 0.1f)
        for (i in 1..3) {
            val f = i / 4f
            drawLine(gridCol, Offset(w * f, 0f), Offset(w * f, h), 1f)
            drawLine(gridCol, Offset(0f, h * f), Offset(w, h * f), 1f)
        }
        drawLine(Color.White.copy(alpha = 0.16f), Offset(0f, h), Offset(w, 0f), 1.2f)

        val lut = curve.toLut256()
        val path = Path()
        for (i in 0 until 256 step 2) {
            val x = (i / 255f) * w
            val y = (1f - lut[i]) * h
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color = lineColor, style = Stroke(width = 2.6f))
        curve.points.forEach { pt ->
            val cx = pt.x * w
            val cy = (1f - pt.y) * h
            drawCircle(Color.Black, radius = 7f, center = Offset(cx, cy))
            drawCircle(lineColor, radius = 5.5f, center = Offset(cx, cy), style = Stroke(2f))
        }
    }
}
