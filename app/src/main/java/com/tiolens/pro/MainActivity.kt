package com.tiolens.pro

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import com.tiolens.pro.camera.Camera2Controller
import com.tiolens.pro.camera.CameraCapabilities
import com.tiolens.pro.media.HardwareVideoRecorder
import com.tiolens.pro.media.LivePhotoRingBuffer
import com.tiolens.pro.media.MediaStoreSaver
import com.tiolens.pro.ml.SelfieSegmenterHelper
import com.tiolens.pro.model.CameraMode
import com.tiolens.pro.model.CameraUiState
import com.tiolens.pro.model.CapturedMediaItem
import com.tiolens.pro.model.FlashMode
import com.tiolens.pro.hdr.SmartHdrProcessor
import com.tiolens.pro.hdr.YuvToRgbConverter
import com.tiolens.pro.ui.CameraScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var uiState by mutableStateOf(CameraUiState())
    private var controller: Camera2Controller? = null
    private var videoRecorder: HardwareVideoRecorder? = null
    private var livePhotoBuffer: LivePhotoRingBuffer? = null
    private var selfieSegmenter: SelfieSegmenterHelper? = null

    private var previewSurface: Surface? = null
    private var currentCameraId: String = ""
    private var isFront = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.all { it.value }) {
            initCameraEngine()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        videoRecorder = HardwareVideoRecorder(this)
        livePhotoBuffer = LivePhotoRingBuffer(this)
        selfieSegmenter = SelfieSegmenterHelper { mask, w, h, rot, front ->
            // Masker dikirim ke OpenGL Renderer untuk Cinematic Bokeh
        }

        setContent {
            M3Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                if (hasPermissions()) {
                    CameraScreen(
                        uiState = uiState,
                        controller = controller,
                        onModeChanged = { mode ->
                            uiState = uiState.copy(mode = mode)
                            if (mode == CameraMode.LIVE) {
                                livePhotoBuffer?.start()
                            } else {
                                livePhotoBuffer?.stop()
                            }
                        },
                        onFlashChanged = { flash ->
                            uiState = uiState.copy(flashMode = flash)
                            restartPreviewSession()
                        },
                        onZoomChanged = { zoom ->
                            uiState = uiState.copy(zoomRatio = zoom)
                            controller?.updateZoomAndFlash(
                                previewSurface ?: return@CameraScreen,
                                zoom,
                                uiState.flashMode
                            )
                        },
                        onFlipCamera = {
                            isFront = !isFront
                            initCameraEngine()
                        },
                        onTapToFocus = { nx, ny ->
                            uiState = uiState.copy(
                                focusState = uiState.focusState.copy(
                                    isVisible = true,
                                    normalizedX = nx,
                                    normalizedY = ny
                                )
                            )
                            controller?.triggerTapToFocus(
                                previewSurface ?: return@CameraScreen,
                                uiState.zoomRatio,
                                uiState.flashMode,
                                nx,
                                ny
                            ) { locked ->
                                uiState = uiState.copy(
                                    focusState = uiState.focusState.copy(isLocked = locked)
                                )
                            }
                        },
                        onEvChanged = { ev ->
                            uiState = uiState.copy(
                                focusState = uiState.focusState.copy(evSteps = ev)
                            )
                        },
                        onCapturePhoto = {
                            executePhotoCapture()
                        },
                        onStartVideoRecord = {
                            startVideoRecording()
                        },
                        onStopVideoRecord = {
                            stopVideoRecording()
                        },
                        onSettingsUpdated = { set ->
                            uiState = uiState.copy(settings = set)
                        },
                        onSurfaceReady = { _, surf ->
                            previewSurface = surf
                            restartPreviewSession()
                        }
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(text = "Meminta Izin Kamera & Mikrofon...", color = Color.White)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasPermissions()) {
            initCameraEngine()
        } else {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO
                )
            )
        }
    }

    override fun onPause() {
        super.onPause()
        controller?.close()
        livePhotoBuffer?.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        selfieSegmenter?.close()
    }

    private fun hasPermissions(): Boolean {
        val cam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
        return cam == PackageManager.PERMISSION_GRANTED && mic == PackageManager.PERMISSION_GRANTED
    }

    private fun initCameraEngine() {
        val manager = getSystemService(CAMERA_SERVICE) as android.hardware.camera2.CameraManager
        val id = CameraCapabilities.findCameraId(manager, isFront) ?: return
        currentCameraId = id

        val ctrl = Camera2Controller(this, id)
        controller = ctrl

        uiState = uiState.copy(
            isFrontCamera = isFront,
            minZoom = ctrl.profile.minZoom,
            maxZoom = ctrl.profile.maxZoom,
            zoomRatio = ctrl.profile.minZoom,
            supports4K = ctrl.profile.supports4K,
            supports60Fps = ctrl.profile.supports60Fps,
            supportsRawDng = ctrl.profile.supportsRawDng,
            supportsVideoStabilization = ctrl.profile.supportsVideoStabilization
        )

        CoroutineScope(Dispatchers.Main).launch {
            try {
                ctrl.openCamera()
                restartPreviewSession()
            } catch (_: Exception) {
            }
        }
    }

    private fun restartPreviewSession() {
        val ctrl = controller ?: return
        val surf = previewSurface ?: return
        ctrl.createPreviewSession(
            previewSurface = surf,
            zoomRatio = uiState.zoomRatio,
            flashMode = uiState.flashMode,
            settings = uiState.settings
        ) { _ -> }
    }

    private fun executePhotoCapture() {
        val ctrl = controller ?: return
        val surf = previewSurface ?: return

        if (uiState.mode == CameraMode.LIVE) {
            val uri = livePhotoBuffer?.captureThreeSecondClipBlocking()
            val photoUri = MediaStoreSaver.saveJpegPhoto(this, ByteArray(0), 90)
            if (photoUri != null) {
                val item = CapturedMediaItem(uri = photoUri, isVideo = false, pairedVideoUri = uri)
                uiState = uiState.copy(
                    lastCapturedMedia = item,
                    galleryItems = listOf(item) + uiState.galleryItems
                )
            }
            return
        }

        if (uiState.settings.smartHdrEnabled) {
            ctrl.captureSmartHdrBurst(surf, uiState.zoomRatio, uiState.flashMode) { images, _ ->
                CoroutineScope(Dispatchers.Default).launch {
                    try {
                        val rgbFrames = images.map { img -> YuvToRgbConverter.yuvImageToRgbFrame(img) }
                        images.forEach { try { it.close() } catch (_: Exception) {} }

                        val fusedBmp = SmartHdrProcessor.fuseFrames(rgbFrames, uiState.settings.photographicStyle)
                        val stream = java.io.ByteArrayOutputStream()
                        fusedBmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, uiState.settings.jpegQuality, stream)
                        val bytes = stream.toByteArray()

                        val uri = MediaStoreSaver.saveJpegPhoto(this@MainActivity, bytes, ctrl.profile.sensorOrientation)
                        if (uri != null) {
                            val item = CapturedMediaItem(uri = uri, isVideo = false)
                            CoroutineScope(Dispatchers.Main).launch {
                                uiState = uiState.copy(
                                    lastCapturedMedia = item,
                                    galleryItems = listOf(item) + uiState.galleryItems,
                                    statusBanner = "Smart HDR 3-Frame Saved"
                                )
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun startVideoRecording() {
        val recorder = videoRecorder ?: return
        val res = uiState.settings.videoResolution
        val gpuSurf = recorder.start(
            width = res.width,
            height = res.height,
            fps = uiState.settings.videoFps.fps,
            bitrateBps = 30_000_000,
            preferHevc = true,
            recordAudio = true
        )
        // Bind GPU EGLSurface ke Renderer
        // (CameraGLSurfaceView akan otomatis merekam frame GPU)
        uiState = uiState.copy(isRecording = true)
    }

    private fun stopVideoRecording() {
        val recorder = videoRecorder ?: return
        val uri = recorder.stopAndSave()
        uiState = uiState.copy(isRecording = false)
        if (uri != null) {
            val item = CapturedMediaItem(uri = uri, isVideo = true)
            uiState = uiState.copy(
                lastCapturedMedia = item,
                galleryItems = listOf(item) + uiState.galleryItems,
                statusBanner = "Video Disimpan"
            )
        }
    }
}
