package app.framed.camera.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.framed.camera.FramedViewModel
import app.framed.camera.model.GridOverlayMode
import app.framed.camera.ui.theme.FramedColors
import app.framed.camera.ui.theme.FramedMono

@Composable
fun SettingsScreen(
    viewModel: FramedViewModel,
    onBack: () -> Unit,
) {
    var apiKey by remember { mutableStateOf(viewModel.prefs.geminiApiKey) }
    var rawEnabled by remember { mutableStateOf(viewModel.prefs.rawCaptureEnabled) }
    var hapticsEnabled by remember { mutableStateOf(viewModel.prefs.hapticsEnabled) }
    var gridMode by remember { mutableStateOf(viewModel.prefs.gridOverlayMode) }
    var savedBanner by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FramedColors.Obsidian)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = FramedColors.Alabaster)
            }
            Text("SETTINGS", style = MaterialTheme.typography.titleMedium, fontFamily = FramedMono)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 100% Free Banner
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = FramedColors.TungstenAmber.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, FramedColors.TungstenAmber.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        "100% FREE — ZERO PAYWALLS",
                        style = MaterialTheme.typography.labelLarge,
                        color = FramedColors.TungstenGlow,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Every feature in Framed for Android is unlocked permanently: Auto Frame coaching, Your Frame live tracking, 30+ pose guides, manual Camera2 + RAW DNG capture, all 10 film stocks, HSL/Color Wheels/Curves, Halation/Grain/Light Leaks, all 6 print borders, and full-resolution exports without watermarks or subscriptions.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = FramedColors.Alabaster,
                    )
                }
            }

            // Capture Preferences
            SettingsCard(title = "CAPTURE & VIEWFINDER") {
                var frameEnabled by remember { mutableStateOf(viewModel.prefs.frameEnabled) }
                SettingToggleRow(
                    title = "Add a frame to new photos",
                    subtitle = "Use the Specs border by default. Change it for any photo under Frames.",
                    checked = frameEnabled,
                    onCheckedChange = {
                        frameEnabled = it
                        viewModel.setFrameEnabled(it)
                    },
                )
                Spacer(Modifier.height(10.dp))
                SettingToggleRow(
                    title = "Capture RAW DNG + JPEG",
                    subtitle = "Saves linear 12-bit DNG alongside JPEG when lens supports Camera2 RAW_SENSOR.",
                    checked = rawEnabled,
                    onCheckedChange = {
                        rawEnabled = it
                        viewModel.setRawEnabled(it)
                    },
                )
                Spacer(Modifier.height(10.dp))
                SettingToggleRow(
                    title = "Tactile Haptics",
                    subtitle = "Subtle vibration feedback on tap-to-focus, composition lock, and shutter.",
                    checked = hapticsEnabled,
                    onCheckedChange = {
                        hapticsEnabled = it
                        viewModel.prefs.hapticsEnabled = it
                    },
                )
                Spacer(Modifier.height(12.dp))
                Text("VIEWFINDER GRID", style = MaterialTheme.typography.labelSmall, color = FramedColors.WarmGray)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    GridOverlayMode.entries.forEach { mode ->
                        val sel = gridMode == mode
                        Surface(
                            onClick = {
                                gridMode = mode
                                viewModel.prefs.gridOverlayMode = mode
                            },
                            shape = RoundedCornerShape(6.dp),
                            color = if (sel) FramedColors.TungstenAmber else FramedColors.ElevatedSurface,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                mode.label.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (sel) FramedColors.Obsidian else FramedColors.Alabaster,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                            )
                        }
                    }
                }
            }

            SettingsCard(title = "COMPOSITION SCAN") {
                Text(
                    "With a key, Auto and Pro send one preview per scan to Gemini. Tracking and Hidden Shot analysis run on this device. Clear the key to use local analysis only. The editor also uses this key for Pro grades.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FramedColors.WarmGray,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Gemini API key",
                    style = MaterialTheme.typography.labelSmall,
                    color = FramedColors.MutedAsh,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = {
                        apiKey = it
                        savedBanner = false
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    placeholder = { Text("Optional Gemini API Key", color = FramedColors.MutedAsh) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = FramedColors.TungstenAmber,
                        unfocusedBorderColor = FramedColors.HairlineBorder,
                        focusedTextColor = FramedColors.Alabaster,
                        unfocusedTextColor = FramedColors.Alabaster,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = {
                            viewModel.prefs.geminiApiKey = apiKey
                            savedBanner = true
                        },
                        shape = RoundedCornerShape(7.dp),
                        color = FramedColors.TungstenAmber,
                    ) {
                        Text(
                            "SAVE KEY",
                            style = MaterialTheme.typography.labelSmall,
                            color = FramedColors.Obsidian,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                    if (apiKey.isNotBlank()) {
                        Surface(
                            onClick = {
                                apiKey = ""
                                viewModel.prefs.geminiApiKey = ""
                                savedBanner = true
                            },
                            shape = RoundedCornerShape(7.dp),
                            color = FramedColors.ElevatedSurface,
                        ) {
                            Text(
                                "USE ON-DEVICE ONLY",
                                style = MaterialTheme.typography.labelSmall,
                                color = FramedColors.WarmGray,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                    }
                    if (savedBanner) {
                        Text("Saved", style = MaterialTheme.typography.labelSmall, color = FramedColors.AlignedEmerald)
                    }
                }
            }

            // Privacy Guarantee
            SettingsCard(title = "PRIVACY & STORAGE") {
                Text(
                    "• Originals stay strictly on your device in private app storage.\n" +
                        "• Gyroscope and visual subject tracking run 100% locally.\n" +
                        "• Zero analytics, zero ad SDKs, zero tracking, zero billing.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FramedColors.WarmGray,
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = FramedColors.DarkroomSurface,
        border = BorderStroke(1.dp, FramedColors.HairlineBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = FramedColors.TungstenAmber)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = FramedColors.Alabaster)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = FramedColors.WarmGray)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = FramedColors.Obsidian,
                checkedTrackColor = FramedColors.TungstenAmber,
            ),
        )
    }
}
