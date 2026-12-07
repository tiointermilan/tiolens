package com.tiolens.pro.model

import android.net.Uri

enum class CameraMode(val label: String) {
    CINEMATIC("CINEMATIC"),
    VIDEO("VIDEO"),
    PHOTO("PHOTO"),
    LIVE("LIVE"),
    SLOW_MO("SLO-MO")
}

enum class FlashMode(val label: String) {
    AUTO("Auto"),
    ON("On"),
    OFF("Off")
}

enum class PhotographicStyle(
    val id: Int,
    val label: String,
    val contrast: Float,
    val saturation: Float,
    val warmth: Float,
    val toneStrength: Float
) {
    STANDARD(0, "Standard", 1.00f, 1.00f, 0.00f, 0.00f),
    VIBRANT(1, "Vibrant", 1.06f, 1.24f, 0.03f, 0.14f),
    RICH_CONTRAST(2, "Rich Contrast", 1.18f, 1.08f, -0.02f, 0.28f),
    WARM(3, "Warm", 1.04f, 1.10f, 0.18f, 0.10f)
}

enum class PhotoResolutionOption(val label: String, val preferFullSensor: Boolean) {
    MAX_SENSOR("Full Sensor (Tertinggi)", true),
    BALANCED_12MP("12 MP (Smart HDR Cepat)", false)
}

enum class VideoResolutionOption(val label: String, val width: Int, val height: Int) {
    HD_720("720p HD", 1280, 720),
    FHD_1080("1080p FHD", 1920, 1080),
    UHD_4K("4K UHD", 3840, 2160)
}

enum class VideoFpsOption(val fps: Int, val label: String) {
    FPS_30(30, "30 FPS"),
    FPS_60(60, "60 FPS")
}

enum class SlowMoFpsOption(val fps: Int, val label: String) {
    FPS_120(120, "120 FPS (0.25x)"),
    FPS_60(60, "60 FPS (0.5x)")
}

data class FocusState(
    val isVisible: Boolean = false,
    val normalizedX: Float = 0.5f,
    val normalizedY: Float = 0.5f,
    val isLocked: Boolean = false,
    val evSteps: Int = 0,
    val minEvSteps: Int = -12,
    val maxEvSteps: Int = 12,
    val evStepSize: Float = 0.333f
)

data class CapturedMediaItem(
    val uri: Uri,
    val isVideo: Boolean,
    val pairedVideoUri: Uri? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val displayName: String = ""
)

data class CameraSettings(
    val photoResolution: PhotoResolutionOption = PhotoResolutionOption.MAX_SENSOR,
    val videoResolution: VideoResolutionOption = VideoResolutionOption.FHD_1080,
    val videoFps: VideoFpsOption = VideoFpsOption.FPS_30,
    val slowMoFps: SlowMoFpsOption = SlowMoFpsOption.FPS_120,
    val jpegQuality: Int = 100,
    val photographicStyle: PhotographicStyle = PhotographicStyle.STANDARD,
    val smartHdrEnabled: Boolean = true,
    val saveRawDng: Boolean = false,
    val gridEnabled: Boolean = false
)

data class CameraUiState(
    val mode: CameraMode = CameraMode.PHOTO,
    val isFrontCamera: Boolean = false,
    val flashMode: FlashMode = FlashMode.AUTO,
    val zoomRatio: Float = 1.0f,
    val minZoom: Float = 1.0f,
    val maxZoom: Float = 8.0f,
    val isRecording: Boolean = false,
    val recordingDurationSec: Long = 0L,
    val isCapturingPhoto: Boolean = false,
    val livePhotoBufferActive: Boolean = false,
    val bokehApertureFStop: Float = 2.0f,
    val focusState: FocusState = FocusState(),
    val settings: CameraSettings = CameraSettings(),
    val supports4K: Boolean = true,
    val supports60Fps: Boolean = false,
    val supports120FpsSlowMo: Boolean = false,
    val supportsRawDng: Boolean = false,
    val supportsVideoStabilization: Boolean = false,
    val lastCapturedMedia: CapturedMediaItem? = null,
    val galleryItems: List<CapturedMediaItem> = emptyList(),
    val statusBanner: String? = null
)
