package com.tiolens.pro.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.tiolens.pro.model.FocusState
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun FocusOverlay(
    focusState: FocusState,
    screenWidthPx: Float,
    screenHeightPx: Float,
    onEvChanged: (Int) -> Unit
) {
    val pixelX = focusState.normalizedX * screenWidthPx
    val pixelY = focusState.normalizedY * screenHeightPx

    AnimatedVisibility(
        visible = focusState.isVisible,
        enter = fadeIn(),
        exit = fadeOut()
    ) {
        Box(
            modifier = Modifier
                .size(90.dp)
                .offset {
                    IntOffset(
                        (pixelX - 45.dp.toPx()).roundToInt(),
                        (pixelY - 45.dp.toPx()).roundToInt()
                    )
                }
        ) {
            // Kotak Fokus Kuning ala iPhone
            Canvas(modifier = Modifier.matchParentSize()) {
                val strokeW = 3.dp.toPx()
                val color = if (focusState.isLocked) Color.Red else Color(0xFFFFD166)
                val len = size.width * 0.25f

                // Sudut-sudut kotak fokus
                // Kiri-Atas
                drawLine(color, Offset(0f, 0f), Offset(len, 0f), strokeW)
                drawLine(color, Offset(0f, 0f), Offset(0f, len), strokeW)
                // Kanan-Atas
                drawLine(color, Offset(size.width, 0f), Offset(size.width - len, 0f), strokeW)
                drawLine(color, Offset(size.width, 0f), Offset(size.width, len), strokeW)
                // Kiri-Bawah
                drawLine(color, Offset(0f, size.height), Offset(len, size.height), strokeW)
                drawLine(color, Offset(0f, size.height), Offset(0f, size.height - len), strokeW)
                // Kanan-Bawah
                drawLine(color, Offset(size.width, size.height), Offset(size.width - len, size.height), strokeW)
                drawLine(color, Offset(size.width, size.height), Offset(size.width, size.height - len), strokeW)
            }

            // Slider Eksposur (Ikon Matahari) di samping kotak fokus
            var dragAccumulator by remember { mutableStateOf(0f) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .offset(x = 52.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { _, dragAmount ->
                                dragAccumulator -= dragAmount
                                if (abs(dragAccumulator) > 15f) {
                                    val stepDelta = if (dragAccumulator > 0) 1 else -1
                                    val newEv = (focusState.evSteps + stepDelta)
                                        .coerceIn(focusState.minEvSteps, focusState.maxEvSteps)
                                    onEvChanged(newEv)
                                    dragAccumulator = 0f
                                }
                            }
                        )
                    }
            ) {
                Icon(
                    imageVector = Icons.Default.WbSunny,
                    contentDescription = "Exposure Slider",
                    tint = Color(0xFFFFD166),
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}
