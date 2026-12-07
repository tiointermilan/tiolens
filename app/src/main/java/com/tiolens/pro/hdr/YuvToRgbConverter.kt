package com.tiolens.pro.hdr

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.Image

data class RgbFrame(
    val width: Int,
    val height: Int,
    val argb: IntArray
)

/**
 * Konversi YUV_420_888 ke ARGB yang akurat (BT.601 Full-Range) dengan membaca
 * pixelStride & rowStride asli agar bebas bercak ungu/hijau pada Qualcomm/IMX586.
 */
object YuvToRgbConverter {

    fun yuvImageToRgbFrame(image: Image): RgbFrame {
        val width = image.width
        val height = image.height

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uvRowStride = uPlane.rowStride
        val uvPixelStride = uPlane.pixelStride

        val yBytes = ByteArray(yBuf.remaining()).also { yBuf.duplicate().get(it) }
        val uBytes = ByteArray(uBuf.remaining()).also { uBuf.duplicate().get(it) }
        val vBytes = ByteArray(vBuf.remaining()).also { vBuf.duplicate().get(it) }

        val argb = IntArray(width * height)

        for (y in 0 until height) {
            val yRowOffset = y * yRowStride
            val uvRowOffset = (y shr 1) * uvRowStride
            val outRowOffset = y * width

            for (x in 0 until width) {
                val yIdx = yRowOffset + x * yPixelStride
                val uvIdx = uvRowOffset + (x shr 1) * uvPixelStride

                val yVal = yBytes[yIdx].toInt() and 0xFF
                val uVal = (uBytes[uvIdx].toInt() and 0xFF) - 128
                val vVal = (vBytes[uvIdx].toInt() and 0xFF) - 128

                // Full-Range BT.601 JPEG YCbCr -> RGB
                val r = (yVal + 1.402f * vVal).toInt().coerceIn(0, 255)
                val g = (yVal - 0.344136f * uVal - 0.714136f * vVal).toInt().coerceIn(0, 255)
                val b = (yVal + 1.772f * uVal).toInt().coerceIn(0, 255)

                argb[outRowOffset + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        return RgbFrame(width = width, height = height, argb = argb)
    }

    fun toOrientedBitmap(
        frame: RgbFrame,
        rotationDegrees: Int,
        mirrorHorizontal: Boolean
    ): Bitmap {
        val raw = Bitmap.createBitmap(frame.argb, frame.width, frame.height, Bitmap.Config.ARGB_8888)
        if (rotationDegrees == 0 && !mirrorHorizontal) return raw

        val matrix = Matrix().apply {
            if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
            if (mirrorHorizontal) postScale(-1f, 1f)
        }
        val transformed = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (transformed !== raw) raw.recycle()
        return transformed
    }
}
