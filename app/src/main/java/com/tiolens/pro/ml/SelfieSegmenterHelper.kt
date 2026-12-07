package com.tiolens.pro.ml

import android.media.Image
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

class SelfieSegmenterHelper(
    private val onMaskReady: (
        maskBytes: ByteBuffer,
        width: Int,
        height: Int,
        rotationDegrees: Int,
        isFrontCamera: Boolean
    ) -> Unit
) {
    private val segmenter: Segmenter
    private val isProcessing = AtomicBoolean(false)
    @Volatile private var isClosed = false

    init {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .enableRawSizeMask()
            .build()
        segmenter = Segmentation.getClient(options)
    }

    /**
     * Memproses frame ImageReader YUV_420_888 secara asinkron tanpa menahan preview 30fps.
     * Pemanggil wajib memastikan image selalu ditutup jika method ini mengembalikan false.
     */
    fun processImageIfReady(
        image: Image,
        rotationDegrees: Int,
        isFrontCamera: Boolean
    ): Boolean {
        if (isClosed || !isProcessing.compareAndSet(false, true)) {
            return false
        }

        val inputImage = try {
            InputImage.fromMediaImage(image, rotationDegrees)
        } catch (_: Exception) {
            isProcessing.set(false)
            return false
        }

        segmenter.process(inputImage)
            .addOnSuccessListener { mask ->
                if (!isClosed) {
                    val width = mask.width
                    val height = mask.height
                    val floatBuffer = mask.buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
                    val pixelCount = width * height
                    val byteMask = ByteBuffer.allocateDirect(pixelCount)

                    for (i in 0 until pixelCount) {
                        val confidence = floatBuffer.get(i).coerceIn(0f, 1f)
                        byteMask.put((confidence * 255f).toInt().toByte())
                    }
                    byteMask.flip()
                    onMaskReady(byteMask, width, height, rotationDegrees, isFrontCamera)
                }
            }
            .addOnCompleteListener {
                try {
                    image.close()
                } catch (_: Exception) {
                }
                isProcessing.set(false)
            }

        return true
    }

    fun close() {
        isClosed = true
        try {
            segmenter.close()
        } catch (_: Exception) {
        }
    }
}
