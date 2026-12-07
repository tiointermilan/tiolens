package com.tiolens.pro.camera

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import android.os.Build
import android.util.Range
import android.util.Size
import com.tiolens.pro.model.VideoResolutionOption
import kotlin.math.abs

data class CameraProfile(
    val cameraId: String,
    val isFront: Boolean,
    val sensorOrientation: Int,
    val activeArraySize: Rect,
    val minZoom: Float,
    val maxZoom: Float,
    val supportsControlZoomRatio: Boolean,
    val aeRangeSteps: Range<Int>,
    val aeStep: Float,
    val hasFlash: Boolean,
    val maxAfRegions: Int,
    val maxAeRegions: Int,
    val supportsRawDng: Boolean,
    val rawSize: Size?,
    val maxPhotoSize: Size,
    val fastHdrPhotoSize: Size,
    val yuvPreviewSize4x3: Size,
    val videoPreviewSize16x9: Size,
    val supports4K: Boolean,
    val supports60Fps: Boolean,
    val supportsVideoStabilization: Boolean,
    val supportsOis: Boolean,
    val slowMo120Size: Size?,
    val slowMo120Range: Range<Int>?,
    val slowMo60Size: Size?,
    val slowMo60Range: Range<Int>?
)

object CameraCapabilities {

    fun findCameraId(manager: CameraManager, preferFront: Boolean): String? {
        val targetFacing = if (preferFront) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        return manager.cameraIdList.firstOrNull { id ->
            val chars = manager.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.LENS_FACING) == targetFacing
        } ?: manager.cameraIdList.firstOrNull()
    }

    fun inspect(context: Context, cameraId: String): CameraProfile {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val chars = manager.getCameraCharacteristics(cameraId)
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: error("StreamConfigurationMap unavailable for camera $cameraId")

        val isFront = chars.get(CameraCharacteristics.LENS_FACING) ==
            CameraCharacteristics.LENS_FACING_FRONT
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            ?: Rect(0, 0, 4000, 3000)

        var minZoom = 1.0f
        var maxZoom = (chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4.0f)
            .coerceAtLeast(1.0f)
        var supportsZoomRatio = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val zoomRange = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (zoomRange != null) {
                minZoom = zoomRange.lower
                maxZoom = zoomRange.upper.coerceAtLeast(1.0f)
                supportsZoomRatio = true
            }
        }

        val aeRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(-12, 12)
        val aeStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.333f
        val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        val maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
        val maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0

        val capabilities = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val supportsRaw = capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val rawSize = if (supportsRaw) {
            map.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width * it.height }
        } else null

        val standardYuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
        val highResYuvSizes = map.getHighResolutionOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
        val allYuvSizes = (standardYuvSizes + highResYuvSizes).distinctBy { "${it.width}x${it.height}" }

        // Foto penuh sensor (IMX586: pilih resolusi 4:3 tertinggi, namun untuk HDR cepat pilih ~12MP)
        val photoCandidates4x3 = allYuvSizes.filter { isAspectMatch(it, 4f / 3f) }
            .ifEmpty { allYuvSizes }
        val maxPhotoSize = photoCandidates4x3.maxByOrNull { it.width * it.height } ?: Size(4000, 3000)

        val fastHdrPhotoSize = photoCandidates4x3
            .filter { it.width <= 4200 && it.height <= 3200 }
            .maxByOrNull { it.width * it.height }
            ?: maxPhotoSize

        val glSizes = map.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        val yuvPreviewSize4x3 = pickBestPreviewSize(glSizes, 4f / 3f, maxW = 1920, maxH = 1440)
        val videoPreviewSize16x9 = pickBestPreviewSize(glSizes, 16f / 9f, maxW = 1920, maxH = 1080)

        val supports4K = glSizes.any { it.width >= 3840 && it.height >= 2160 } ||
            standardYuvSizes.any { it.width >= 3840 && it.height >= 2160 }

        val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        val supports60Fps = fpsRanges.any { it.upper >= 60 } &&
            supportsMinFrameRate(map, Size(1920, 1080), 60)

        val videoStabModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            ?: IntArray(0)
        val supportsVideoStab = videoStabModes.contains(
            CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON
        )
        val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?: IntArray(0)
        val supportsOis = oisModes.contains(
            CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON
        )

        val (slow120Size, slow120Range) = findBestHighSpeedConfig(map, 120)
        val (slow60Size, slow60Range) = findBestHighSpeedConfig(map, 60)

        return CameraProfile(
            cameraId = cameraId,
            isFront = isFront,
            sensorOrientation = sensorOrientation,
            activeArraySize = activeArray,
            minZoom = minZoom,
            maxZoom = maxZoom.coerceAtMost(10.0f),
            supportsControlZoomRatio = supportsZoomRatio,
            aeRangeSteps = aeRange,
            aeStep = aeStep,
            hasFlash = hasFlash,
            maxAfRegions = maxAfRegions,
            maxAeRegions = maxAeRegions,
            supportsRawDng = supportsRaw && rawSize != null,
            rawSize = rawSize,
            maxPhotoSize = maxPhotoSize,
            fastHdrPhotoSize = fastHdrPhotoSize,
            yuvPreviewSize4x3 = yuvPreviewSize4x3,
            videoPreviewSize16x9 = videoPreviewSize16x9,
            supports4K = supports4K,
            supports60Fps = supports60Fps,
            supportsVideoStabilization = supportsVideoStab,
            supportsOis = supportsOis,
            slowMo120Size = slow120Size,
            slowMo120Range = slow120Range,
            slowMo60Size = slow60Size,
            slowMo60Range = slow60Range
        )
    }

    fun resolveVideoSize(profile: CameraProfile, requested: VideoResolutionOption): Size {
        return when (requested) {
            VideoResolutionOption.UHD_4K -> {
                if (profile.supports4K) Size(3840, 2160) else Size(1920, 1080)
            }
            VideoResolutionOption.FHD_1080 -> Size(1920, 1080)
            VideoResolutionOption.HD_720 -> Size(1280, 720)
        }
    }

    private fun pickBestPreviewSize(sizes: List<Size>, targetAspect: Float, maxW: Int, maxH: Int): Size {
        val matching = sizes.filter {
            it.width <= maxW && it.height <= maxH && isAspectMatch(it, targetAspect)
        }
        return matching.maxByOrNull { it.width * it.height }
            ?: sizes.filter { it.width <= maxW && it.height <= maxH }
                .maxByOrNull { it.width * it.height }
            ?: Size(1440, 1080)
    }

    private fun isAspectMatch(size: Size, targetAspect: Float): Boolean {
        if (size.height == 0) return false
        val ratio = size.width.toFloat() / size.height.toFloat()
        return abs(ratio - targetAspect) < 0.08f
    }

    private fun supportsMinFrameRate(map: StreamConfigurationMap, size: Size, fps: Int): Boolean {
        return try {
            val minDurationNs = map.getOutputMinFrameDuration(SurfaceTexture::class.java, size)
            if (minDurationNs <= 0L) return true
            val maxPossibleFps = 1_000_000_000.0 / minDurationNs.toDouble()
            maxPossibleFps >= fps - 1.0
        } catch (_: Exception) {
            false
        }
    }

    private fun findBestHighSpeedConfig(
        map: StreamConfigurationMap,
        targetFps: Int
    ): Pair<Size?, Range<Int>?> {
        val sizes = map.highSpeedVideoSizes ?: return null to null
        val sorted = sizes.sortedByDescending { it.width * it.height }
        for (size in sorted) {
            if (size.width > 1920) continue
            val ranges = map.getHighSpeedVideoFpsRangesFor(size) ?: continue
            val exactFixed = ranges.firstOrNull { it.lower == targetFps && it.upper == targetFps }
            if (exactFixed != null) return size to exactFixed
            val variable = ranges.firstOrNull { it.upper >= targetFps }
            if (variable != null) return size to variable
        }
        return null to null
    }
}
