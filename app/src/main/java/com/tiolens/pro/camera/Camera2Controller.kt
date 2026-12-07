package com.tiolens.pro.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.tiolens.pro.model.CameraSettings
import com.tiolens.pro.model.FlashMode
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class Camera2Controller(
    private val context: Context,
    private val cameraId: String
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val profile: CameraProfile = CameraCapabilities.inspect(context, cameraId)

    private var cameraDevice: CameraDevice? = null
    var captureSession: CameraCaptureSession? = null
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private var imageReader: ImageReader? = null
    private var rawImageReader: ImageReader? = null

    @SuppressLint("MissingPermission")
    suspend fun openCamera(): CameraDevice = suspendCancellableCoroutine { continuation ->
        try {
            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    if (continuation.isActive) continuation.resume(camera)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    if (continuation.isActive) {
                        continuation.resumeWithException(RuntimeException("Camera open error: $error"))
                    }
                }
            }, mainHandler)
        } catch (e: Exception) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }
    }

    fun createPreviewSession(
        previewSurface: Surface,
        zoomRatio: Float,
        flashMode: FlashMode,
        settings: CameraSettings,
        onSessionReady: (CameraCaptureSession) -> Unit
    ) {
        val device = cameraDevice ?: return
        closeReaders()

        val photoSize = if (settings.photoResolution.preferFullSensor) {
            profile.maxPhotoSize
        } else {
            profile.fastHdrPhotoSize
        }

        val reader = ImageReader.newInstance(
            photoSize.width,
            photoSize.height,
            ImageFormat.YUV_420_888,
            4
        ).also { imageReader = it }

        val targets = mutableListOf(previewSurface, reader.surface)

        var rawReader: ImageReader? = null
        if (profile.supportsRawDng && profile.rawSize != null && settings.saveRawDng) {
            rawReader = ImageReader.newInstance(
                profile.rawSize.width,
                profile.rawSize.height,
                ImageFormat.RAW_SENSOR,
                2
            ).also { rawImageReader = it }
            targets.add(rawReader.surface)
        }

        device.createCaptureSession(
            targets,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    session.setRepeatingRequest(
                        createPreviewRequestBuilder(previewSurface, zoomRatio, flashMode).build(),
                        null,
                        mainHandler
                    )
                    onSessionReady(session)
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    // Konfigurasi gagal
                }
            },
            mainHandler
        )
    }

    fun updateZoomAndFlash(
        previewSurface: Surface,
        zoomRatio: Float,
        flashMode: FlashMode
    ) {
        val session = captureSession ?: return
        try {
            val request = createPreviewRequestBuilder(previewSurface, zoomRatio, flashMode).build()
            session.setRepeatingRequest(request, null, mainHandler)
        } catch (_: CameraAccessException) {
        }
    }

    fun triggerTapToFocus(
        previewSurface: Surface,
        zoomRatio: Float,
        flashMode: FlashMode,
        nx: Float,
        ny: Float,
        onLocked: (Boolean) -> Unit
    ) {
        val session = captureSession ?: return
        val device = cameraDevice ?: return
        try {
            val builder = createPreviewRequestBuilder(previewSurface, zoomRatio, flashMode)
            val meteringRect = ZoomHelper.createMeteringRectangle(nx, ny, zoomRatio, profile)

            builder.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(meteringRect))
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(meteringRect))
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
            builder.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START)

            session.capture(
                builder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        val afState = result.get(TotalCaptureResult.CONTROL_AF_STATE)
                        val focused = afState == TotalCaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                            afState == TotalCaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED
                        mainHandler.post { onLocked(focused) }
                    }
                },
                mainHandler
            )
        } catch (_: CameraAccessException) {
        }
    }

    fun captureSmartHdrBurst(
        previewSurface: Surface,
        zoomRatio: Float,
        flashMode: FlashMode,
        onHdrReady: (List<android.media.Image>, TotalCaptureResult?) -> Unit
    ) {
        val session = captureSession ?: return
        val readerSurface = imageReader?.surface ?: return

        try {
            val baseBuilder = createPreviewRequestBuilder(previewSurface, zoomRatio, flashMode)
            baseBuilder.addTarget(readerSurface)

            // Bracketing Exposure EV -2, 0, +2
            val evValues = intArrayOf(-4, 0, 4)
            val burstRequests = evValues.map { ev ->
                baseBuilder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, ev)
                baseBuilder.build()
            }

            val capturedImages = mutableListOf<android.media.Image>()
            var lastResult: TotalCaptureResult? = null

            val listener = object : ImageReader.OnImageAvailableListener {
                override fun onImageAvailable(reader: ImageReader) {
                    val img = reader.acquireNextImage()
                    if (img != null) {
                        synchronized(capturedImages) {
                            capturedImages.add(img)
                        }
                    }
                }
            }
            imageReader?.setOnImageAvailableListener(listener, mainHandler)

            session.captureBurst(
                burstRequests,
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        lastResult = result
                        synchronized(capturedImages) {
                            if (capturedImages.size >= evValues.size) {
                                imageReader?.setOnImageAvailableListener(null, null)
                                onHdrReady(capturedImages.toList(), lastResult)
                            }
                        }
                    }
                },
                mainHandler
            )
        } catch (_: CameraAccessException) {
        }
    }

    private fun createPreviewRequestBuilder(
        previewSurface: Surface,
        zoomRatio: Float,
        flashMode: FlashMode
    ): CaptureRequest.Builder {
        val device = cameraDevice ?: error("Camera belum dibuka")
        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(previewSurface)
            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO)

            if (profile.supportsVideoStabilization) {
                set(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                )
            }
            if (profile.supportsOis) {
                set(
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
                )
            }
        }

        ZoomHelper.applyZoom(builder, zoomRatio, profile)

        when (flashMode) {
            FlashMode.AUTO -> {
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH)
                builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_SINGLE)
            }
            FlashMode.ON -> {
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
                builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_SINGLE)
            }
            FlashMode.OFF -> {
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }
        }

        return builder
    }

    private fun closeReaders() {
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null
        try {
            rawImageReader?.close()
        } catch (_: Exception) {
        }
        rawImageReader = null
    }

    fun close() {
        closeReaders()
        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null
        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null
    }
}
