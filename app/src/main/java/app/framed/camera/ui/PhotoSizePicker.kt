package app.framed.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.framed.camera.model.PhotoSize

@Composable
fun PhotoSizePicker(size: PhotoSize, enabled: Boolean, onSelect: (PhotoSize) -> Unit) {
    Row(Modifier.selectableGroup().clip(RoundedCornerShape(8.dp)).background(Color(0xFF242426))) {
        PhotoSize.entries.forEach { choice ->
            val selected = size == choice
            Box(
                Modifier.size(36.dp, 32.dp)
                    .background(if (selected) Color(0xFFFFD54A) else Color.Transparent)
                    .selectable(selected, enabled = enabled, role = Role.RadioButton) { if (!selected) onSelect(choice) },
                contentAlignment = Alignment.Center,
            ) {
                Text(choice.label, color = if (selected) Color.Black else Color.White,
                    fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}
