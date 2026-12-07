package com.tiolens.pro.ui

import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.view.Surface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.tiolens.pro.camera.Camera2Controller
import com.tiolens.pro.gl.CameraGLSurfaceView
import com.tiolens.pro.model.CameraMode
import com.tiolens.pro.model.CameraUiState
import com.tiolens.pro.model.FlashMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(
    uiState: CameraUiState,
    controller: Camera2Controller?,
    onModeChanged: (CameraMode) -> Unit,
    onFlashChanged: (FlashMode) -> Unit,
    onZoomChanged: (Float) -> Unit,
    onFlipCamera: () -> Unit,
    onTapToFocus: (Float, Float) -> Unit,
    onEvChanged: (Int) -> Unit,
    onCapturePhoto: () -> Unit,
    onStartVideoRecord: () -> Unit,
    onStopVideoRecord: () -> Unit,
    onSettingsUpdated: (com.tiolens.pro.model.CameraSettings) -> Unit,
    onSurfaceReady: (SurfaceTexture, Surface) -> Unit
) {
    var showSettingsSheet by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState()
    val context = LocalContext.current

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // 1. Viewfinder OpenGL ES 3.0 (GLSurfaceView)
        AndroidView(
            factory = { ctx ->
                CameraGLSurfaceView(ctx) { st ->
                    val previewSurface = Surface(st)
                    onSurfaceReady(st, previewSurface)
                }.apply {
                    setPhotographicStyle(uiState.settings.photographicStyle)
                    setBokehState(uiState.mode == CameraMode.CINEMATIC, uiState.bokehApertureFStop)
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { offset ->
                            onTapToFocus(offset.x / size.width.toFloat(), offset.y / size.height.toFloat())
                        }
                    )
                }
        ) { glView ->
            glView.setPhotographicStyle(uiState.settings.photographicStyle)
            glView.setBokehState(uiState.mode == CameraMode.CINEMATIC, uiState.bokehApertureFStop)
        }

        // 2. Garis Bantu Grid 3x3
        if (uiState.settings.gridEnabled) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val colW = w / 3f
                val rowH = h / 3f
                val gridColor = Color.White.copy(alpha = 0.3f)
                val strokeW = 1.dp.toPx()

                drawLine(gridColor, androidx.compose.ui.geometry.Offset(colW, 0f), androidx.compose.ui.geometry.Offset(colW, h), strokeW)
                drawLine(gridColor, androidx.compose.ui.geometry.Offset(colW * 2f, 0f), androidx.compose.ui.geometry.Offset(colW * 2f, h), strokeW)
                drawLine(gridColor, androidx.compose.ui.geometry.Offset(0f, rowH), androidx.compose.ui.geometry.Offset(w, rowH), strokeW)
                drawLine(gridColor, androidx.compose.ui.geometry.Offset(0f, rowH * 2f), androidx.compose.ui.geometry.Offset(w, rowH * 2f), strokeW)
            }
        }

        // 3. Kotak Fokus & Slider Exposure
        FocusOverlay(
            focusState = uiState.focusState,
            screenWidthPx = context.resources.displayMetrics.widthPixels.toFloat(),
            screenHeightPx = context.resources.displayMetrics.heightPixels.toFloat(),
            onEvChanged = onEvChanged
        )

        // 4. Top Bar (Flash, Settings, Status Badge)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 48.dp, start = 24.dp, end = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = {
                val nextFlash = when (uiState.flashMode) {
                    FlashMode.AUTO -> FlashMode.ON
                    FlashMode.ON -> FlashMode.OFF
                    FlashMode.OFF -> FlashMode.AUTO
                }
                onFlashChanged(nextFlash)
            }) {
                val icon = when (uiState.flashMode) {
                    FlashMode.AUTO -> Icons.Default.FlashAuto
                    FlashMode.ON -> Icons.Default.FlashOn
                    FlashMode.OFF -> Icons.Default.FlashOff
                }
                Icon(imageVector = icon, contentDescription = "Flash", tint = Color.White)
            }

            if (uiState.statusBanner != null) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(text = uiState.statusBanner, color = Color(0xFFFFD166), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            IconButton(onClick = { showSettingsSheet = true }) {
                Icon(imageVector = Icons.Default.Settings, contentDescription = "Settings", tint = Color.White)
            }
        }

        // 5. Orbit Dock (Bottom Bar & Carousel)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Zoom Ruler
            ZoomRulerOverlay(
                currentZoom = uiState.zoomRatio,
                minZoom = uiState.minZoom,
                maxZoom = uiState.maxZoom,
                onZoomChanged = onZoomChanged
            )

            // Carousel Mode Geser Cepat
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CameraMode.values().forEach { mode ->
                    val isSelected = uiState.mode == mode
                    Text(
                        text = mode.label,
                        color = if (isSelected) Color(0xFFFFD166) else Color.LightGray,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier
                            .clickable { onModeChanged(mode) }
                            .padding(8.dp)
                    )
                }
            }

            // Shutter & Gallery Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 36.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                GalleryPreviewThumbnail(
                    item = uiState.lastCapturedMedia,
                    onClick = {}
                )

                // Tombol Shutter Utama ala iOS
                Box(
                    modifier = Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.2f))
                        .clickable {
                            when (uiState.mode) {
                                CameraMode.PHOTO, CameraMode.LIVE -> onCapturePhoto()
                                CameraMode.VIDEO, CameraMode.CINEMATIC, CameraMode.SLOW_MO -> {
                                    if (uiState.isRecording) onStopVideoRecord() else onStartVideoRecord()
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(62.dp)
                            .clip(CircleShape)
                            .background(if (uiState.isRecording) Color.Red else Color.White)
                    )
                }

                IconButton(onClick = onFlipCamera) {
                    Icon(
                        imageVector = Icons.Default.Cached,
                        contentDescription = "Flip Camera",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
        }

        // Modal Settings
        if (showSettingsSheet) {
            ModalBottomSheet(
                onDismissRequest = { showSettingsSheet = false },
                sheetState = sheetState
            ) {
                SettingsBottomSheet(
                    settings = uiState.settings,
                    supportsRaw = uiState.supportsRawDng,
                    onSettingsChanged = { updated ->
                        onSettingsUpdated(updated)
                    },
                    onDismiss = { showSettingsSheet = false }
                )
            }
        }
    }
}
