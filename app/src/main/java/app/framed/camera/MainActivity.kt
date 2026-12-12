package app.framed.camera

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import app.framed.camera.ui.camera.CameraScreen
import app.framed.camera.ui.editor.FilmLabEditorScreen
import app.framed.camera.ui.library.LibraryScreen
import app.framed.camera.ui.settings.SettingsScreen
import app.framed.camera.ui.theme.FramedTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        setContent {
            FramedTheme {
                val vm: FramedViewModel = viewModel()
                val screen by vm.screen.collectAsState()

                var hasCameraPermission by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED,
                    )
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    hasCameraPermission = granted
                }

                val photoPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia(),
                ) { uri ->
                    if (uri != null) {
                        vm.importPhotoFromPicker(uri)
                    }
                }

                fun launchPhotoImport() {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                }

                BackHandler(enabled = screen !is FramedScreen.Camera) {
                    when (screen) {
                        is FramedScreen.Editor -> vm.persistCurrentEditorChanges { vm.navigateToLibrary() }
                        is FramedScreen.Library -> vm.navigateToCamera()
                        is FramedScreen.Settings -> vm.navigateToCamera()
                        is FramedScreen.Camera -> Unit
                    }
                }

                when (screen) {
                    is FramedScreen.Camera -> CameraScreen(
                        viewModel = vm,
                        hasCameraPermission = hasCameraPermission,
                        onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        onImportPhoto = ::launchPhotoImport,
                    )

                    is FramedScreen.Editor -> FilmLabEditorScreen(
                        viewModel = vm,
                        onBack = { vm.navigateToLibrary() },
                    )

                    is FramedScreen.Library -> LibraryScreen(
                        viewModel = vm,
                        onBackToCamera = { vm.navigateToCamera() },
                        onImportPhoto = ::launchPhotoImport,
                    )

                    is FramedScreen.Settings -> SettingsScreen(
                        viewModel = vm,
                        onBack = { vm.navigateToCamera() },
                    )
                }
            }
        }
    }
}
