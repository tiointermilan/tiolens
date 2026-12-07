package com.tiolens.pro.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

@Composable
fun ZoomRulerOverlay(
    currentZoom: Float,
    minZoom: Float,
    maxZoom: Float,
    onZoomChanged: (Float) -> Unit
) {
    var showRuler by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!showRuler) {
            // Tombol Pill Preset Zoom Ala iOS (1x, 2x, 4x)
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val presets = listOf(1f, 2f, 4f).filter { it <= maxZoom }
                for (preset in presets) {
                    val isSelected = abs(currentZoom - preset) < 0.2f
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (isSelected) Color(0xFFFFD166) else Color.Black.copy(alpha = 0.5f))
                            .clickable {
                                if (isSelected && preset == 1f && maxZoom >= 2f) {
                                    showRuler = true
                                } else {
                                    onZoomChanged(preset)
                                    showRuler = false
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${preset.toInt()}x",
                            color = if (isSelected) Color.Black else Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else {
            // Penggaris Zoom Halus (Zoom Dial / Ruler)
            var dragAccumulator by remember { mutableStateOf(0f) }
            Box(
                modifier = Modifier
                    .width(240.dp)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { _, dragAmount ->
                                dragAccumulator -= dragAmount
                                if (abs(dragAccumulator) > 20f) {
                                    val delta = if (dragAccumulator > 0) 0.1f else -0.1f
                                    val newZoom = (currentZoom + delta).coerceIn(minZoom, maxZoom)
                                    onZoomChanged(newZoom)
                                    dragAccumulator = 0f
                                }
                            },
                            onDragEnd = {
                                showRuler = false
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = String.format("%.1fx", currentZoom),
                    color = Color(0xFFFFD166),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
