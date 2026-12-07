package com.tiolens.pro.camera

import android.graphics.Rect
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.os.Build

object ZoomHelper {

    fun applyZoom(
        builder: CaptureRequest.Builder,
        zoomRatio: Float,
        profile: CameraProfile
    ) {
        val clampedZoom = zoomRatio.coerceIn(profile.minZoom, profile.maxZoom)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && profile.supportsControlZoomRatio) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clampedZoom)
        } else {
            val cropRect = computeCropRegion(profile.activeArraySize, clampedZoom)
            builder.set(CaptureRequest.SCALER_CROP_REGION, cropRect)
        }
    }

    fun computeCropRegion(activeArray: Rect, zoomRatio: Float): Rect {
        val safeZoom = zoomRatio.coerceAtLeast(1.0f)
        val centerX = activeArray.centerX()
        val centerY = activeArray.centerY()
        val halfWidth = ((activeArray.width() / safeZoom) / 2f).toInt().coerceAtLeast(2)
        val halfHeight = ((activeArray.height() / safeZoom) / 2f).toInt().coerceAtLeast(2)

        return Rect(
            (centerX - halfWidth).coerceAtLeast(activeArray.left),
            (centerY - halfHeight).coerceAtLeast(activeArray.top),
            (centerX + halfWidth).coerceAtMost(activeArray.right),
            (centerY + halfHeight).coerceAtMost(activeArray.bottom)
        )
    }

    /**
     * Memetakan koordinat sentuhan layar (0..1, 0..1) menjadi MeteringRectangle sensor
     * yang presisi meski sedang zoom di Android 8–10 maupun Android 11+.
     */
    fun createMeteringRectangle(
        normalizedX: Float,
        normalizedY: Float,
        zoomRatio: Float,
        profile: CameraProfile,
        weight: Int = MeteringRectangle.METERING_WEIGHT_MAX
    ): MeteringRectangle {
        val regionBounds = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && profile.supportsControlZoomRatio
        ) {
            profile.activeArraySize
        } else {
            computeCropRegion(profile.activeArraySize, zoomRatio)
        }

        // Konversi koordinat portrait UI ke koordinat sensor (umumnya 90 / 270 derajat)
        val mapped = mapUiToSensorNormalized(
            nx = normalizedX.coerceIn(0f, 1f),
            ny = normalizedY.coerceIn(0f, 1f),
            sensorOrientation = profile.sensorOrientation,
            isFront = profile.isFront
        )

        val focusX = regionBounds.left + (mapped.first * regionBounds.width()).toInt()
        val focusY = regionBounds.top + (mapped.second * regionBounds.height()).toInt()

        val halfBoxW = (regionBounds.width() * 0.08f).toInt().coerceAtLeast(40)
        val halfBoxH = (regionBounds.height() * 0.08f).toInt().coerceAtLeast(40)

        val left = (focusX - halfBoxW).coerceIn(regionBounds.left, regionBounds.right - 2)
        val top = (focusY - halfBoxH).coerceIn(regionBounds.top, regionBounds.bottom - 2)
        val width = (halfBoxW * 2).coerceAtMost(regionBounds.right - left)
        val height = (halfBoxH * 2).coerceAtMost(regionBounds.bottom - top)

        return MeteringRectangle(left, top, width, height, weight)
    }

    private fun mapUiToSensorNormalized(
        nx: Float,
        ny: Float,
        sensorOrientation: Int,
        isFront: Boolean
    ): Pair<Float, Float> {
        val adjustedX = if (isFront) 1f - nx else nx
        return when (sensorOrientation) {
            90 -> ny to (1f - adjustedX)
            270 -> (1f - ny) to adjustedX
            180 -> (1f - adjustedX) to (1f - ny)
            else -> adjustedX to ny
        }
    }
}
