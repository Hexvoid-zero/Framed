package app.framed.camera.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.framed.camera.FramedViewModel
import app.framed.camera.data.PhotoProject
import app.framed.camera.presets.FilmLookCatalog
import app.framed.camera.ui.theme.FramedColors
import app.framed.camera.ui.theme.FramedMono
import coil.compose.AsyncImage
import java.io.File

private enum class LibraryFilter(val label: String) {
    ALL("All Rolls"),
    EDITED("Developed"),
    RAW("RAW DNG"),
}

@Composable
fun LibraryScreen(
    viewModel: FramedViewModel,
    onBackToCamera: () -> Unit,
    onImportPhoto: () -> Unit,
) {
    val allProjects by viewModel.projects.collectAsState()
    var filter by remember { mutableStateOf(LibraryFilter.ALL) }
    var deleteCandidate by remember { mutableStateOf<PhotoProject?>(null) }

    val filtered = remember(allProjects, filter) {
        when (filter) {
            LibraryFilter.ALL -> allProjects
            LibraryFilter.EDITED -> allProjects.filter { it.isEdited }
            LibraryFilter.RAW -> allProjects.filter { it.rawDngPath != null }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FramedColors.Obsidian)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // ── HEADER ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBackToCamera) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Camera", tint = FramedColors.Alabaster)
                }
                Column {
                    Text("CONTACT SHEET", style = MaterialTheme.typography.titleMedium, fontFamily = FramedMono)
                    Text(
                        "${allProjects.size} EXPOSURES · NON-DESTRUCTIVE",
                        style = MaterialTheme.typography.labelSmall,
                        color = FramedColors.MutedAsh,
                    )
                }
            }

            Surface(
                onClick = onImportPhoto,
                shape = RoundedCornerShape(8.dp),
                color = FramedColors.TungstenAmber,
                modifier = Modifier.padding(end = 6.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = "Import", tint = FramedColors.Obsidian, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("IMPORT", style = MaterialTheme.typography.labelSmall, color = FramedColors.Obsidian, fontWeight = FontWeight.Bold)
                }
            }
        }

        // ── FILTER CHIPS ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibraryFilter.entries.forEach { f ->
                val sel = filter == f
                Surface(
                    onClick = { filter = f },
                    shape = RoundedCornerShape(6.dp),
                    color = if (sel) FramedColors.Alabaster else FramedColors.DarkroomSurface,
                    border = BorderStroke(1.dp, if (sel) FramedColors.Alabaster else FramedColors.HairlineBorder),
                ) {
                    Text(
                        text = f.label.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (sel) FramedColors.Obsidian else FramedColors.WarmGray,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }

        // ── CONTACT SHEET GRID ──
        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = null,
                        tint = FramedColors.MutedAsh,
                        modifier = Modifier.size(44.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "YOUR ROLL IS EMPTY",
                        style = MaterialTheme.typography.labelLarge,
                        color = FramedColors.Alabaster,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Shoot with Framed's camera or import any photo to develop it non-destructively in the Film Lab.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = FramedColors.WarmGray,
                    )
                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            onClick = onBackToCamera,
                            shape = RoundedCornerShape(8.dp),
                            color = FramedColors.TungstenAmber,
                        ) {
                            Text(
                                "OPEN CAMERA",
                                style = MaterialTheme.typography.labelLarge,
                                color = FramedColors.Obsidian,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            )
                        }
                        Surface(
                            onClick = onImportPhoto,
                            shape = RoundedCornerShape(8.dp),
                            color = FramedColors.ElevatedSurface,
                            border = BorderStroke(1.dp, FramedColors.HairlineBorder),
                        ) {
                            Text(
                                "IMPORT PHOTO",
                                style = MaterialTheme.typography.labelLarge,
                                color = FramedColors.Alabaster,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            )
                        }
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(filtered, key = { _, item -> item.id }) { index, project ->
                    val frameNumber = "%02dA".format(filtered.size - index)
                    val presetCode = FilmLookCatalog.byId(project.recipe.filmLookId).code

                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(FramedColors.DarkroomSurface)
                            .border(1.dp, FramedColors.HairlineBorder, RoundedCornerShape(6.dp))
                            .clickable { viewModel.openEditor(project.id) }
                            .padding(5.dp),
                    ) {
                        // Top film strip frame number
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "▸ $frameNumber",
                                fontFamily = FramedMono,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = FramedColors.TungstenAmber,
                            )
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete",
                                tint = FramedColors.MutedAsh,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { deleteCandidate = project },
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.8f)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color.Black),
                        ) {
                            val displayFile = File(project.thumbnailPath).takeIf { it.exists() }
                                ?: File(project.originalPath)
                            AsyncImage(
                                model = displayFile,
                                contentDescription = "Frame $frameNumber",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )

                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                if (project.rawDngPath != null) {
                                    TinyBadge("RAW", FramedColors.TungstenAmber, FramedColors.Obsidian)
                                }
                                if (project.isEdited) {
                                    TinyBadge(presetCode, Color.Black.copy(alpha = 0.72f), FramedColors.Alabaster)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    deleteCandidate?.let { candidate ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            containerColor = FramedColors.ElevatedSurface,
            titleContentColor = FramedColors.Alabaster,
            textContentColor = FramedColors.WarmGray,
            title = { Text("Delete exposure?") },
            text = { Text("This removes the original master and non-destructive edit recipe from Framed's library. Any prints already saved to your gallery remain untouched.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteProject(candidate.id)
                        deleteCandidate = null
                    },
                ) {
                    Text("DELETE", color = FramedColors.FilmCrimson, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) {
                    Text("CANCEL", color = FramedColors.Alabaster)
                }
            },
        )
    }
}

@Composable
private fun TinyBadge(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(bg)
            .padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Text(
            text = text,
            fontFamily = FramedMono,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
        )
    }
}
