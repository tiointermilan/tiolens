package com.tiolens.pro.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Divider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tiolens.pro.model.CameraSettings
import com.tiolens.pro.model.PhotographicStyle

@Composable
fun SettingsBottomSheet(
    settings: CameraSettings,
    supportsRaw: Boolean,
    onSettingsChanged: (CameraSettings) -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF11141B))
            .padding(24.dp)
    ) {
        Text(
            text = "Pengaturan TioLens Pro",
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(16.dp))

        LazyColumn {
            // Photographic Styles
            item {
                Text(text = "Photographic Styles", color = Color(0xFFFFD166), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
                ) {
                    PhotographicStyle.values().forEach { style ->
                        val isSelected = settings.photographicStyle == style
                        Text(
                            text = style.label,
                            color = if (isSelected) Color(0xFFFFD166) else Color.LightGray,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier
                                .clickable {
                                    onSettingsChanged(settings.copy(photographicStyle = style))
                                }
                                .padding(8.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Divider(color = Color.DarkGray)
                Spacer(modifier = Modifier.height(16.dp))
            }

            // Smart HDR
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(text = "Smart HDR Multi-Frame", color = Color.White, fontSize = 16.sp)
                        Text(text = "Bracketing EV -2, 0, +2 otomatis", color = Color.Gray, fontSize = 12.sp)
                    }
                    Switch(
                        checked = settings.smartHdrEnabled,
                        onCheckedChange = { onSettingsChanged(settings.copy(smartHdrEnabled = it)) }
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Divider(color = Color.DarkGray)
                Spacer(modifier = Modifier.height(16.dp))
            }

            // Grid 3x3
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
                ) {
                    Text(text = "Garis Bantu Grid 3x3", color = Color.White, fontSize = 16.sp)
                    Switch(
                        checked = settings.gridEnabled,
                        onCheckedChange = { onSettingsChanged(settings.copy(gridEnabled = it)) }
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Divider(color = Color.DarkGray)
                Spacer(modifier = Modifier.height(16.dp))
            }

            // RAW (DNG)
            if (supportsRaw) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(text = "Simpan RAW (DNG)", color = Color.White, fontSize = 16.sp)
                            Text(text = "Format sensor mentah profesional", color = Color.Gray, fontSize = 12.sp)
                        }
                        Switch(
                            checked = settings.saveRawDng,
                            onCheckedChange = { onSettingsChanged(settings.copy(saveRawDng = it)) }
                        )
                    }
                }
            }
        }
    }
}
