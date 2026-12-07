package com.tiolens.pro.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.view.Surface
import com.tiolens.pro.gl.EglVideoSurface
import java.io.File
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Buffer melingkar berbasis hardware MediaCodec H.264 (~2 MB RAM).
 * Menyimpan 3 detik klip Live Photo (1.5 detik sebelum + 1.5 detik sesudah jepretan)
 * dan langsung menulis ke MP4 via MediaMuxer tanpa FFmpeg.
 */
class LivePhotoRingBuffer(
    private val context: Context
) {
    private data class EncodedSample(
        val data: ByteArray,
        val ptsUs: Long,
        val flags: Int
    )

    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var eglSurface: EglVideoSurface? = null
    private var outputFormat: MediaFormat? = null

    private val running = AtomicBoolean(false)
    private var drainThread: Thread? = null

    private val ringLock = Any()
    private val ringSamples = ArrayDeque<EncodedSample>()
    private val maxBufferWindowUs = 3_600_000L
    private var lastKeyframeRequestMs = 0L

    fun start(width: Int = 720, height: Int = 960): EglVideoSurface? {
        if (!running.compareAndSet(false, true)) return eglSurface

        val safeW = (width / 2) * 2
        val safeH = (height / 2) * 2

        return try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, safeW, safeH).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = encoder.createInputSurface()
            encoder.start()

            codec = encoder
            inputSurface = surface
            val egl = EglVideoSurface(surface, safeW, safeH)
            eglSurface = egl

            drainThread = Thread({ drainLoop() }, "LivePhotoRingThread").apply { start() }
            egl
        } catch (_: Exception) {
            stop()
            null
        }
    }

    /**
     * Memicu penyimpanan Live Photo: menunggu 1.5 detik setelah shutter lalu
     * menulis 3 detik klip (1.5s sebelum -> 1.5s sesudah) secara instan ke MediaStore.
     */
    fun captureThreeSecondClipBlocking(): Uri? {
        val format = outputFormat ?: return null
        val triggerPtsUs = synchronized(ringLock) {
            ringSamples.lastOrNull()?.ptsUs ?: return null
        }

        // Tunggu 1.5 detik untuk menangkap momen sesudah shutter
        try {
            Thread.sleep(1550L)
        } catch (_: InterruptedException) {
            return null
        }

        val startTargetUs = triggerPtsUs - 1_500_000L
        val endTargetUs = triggerPtsUs + 1_500_000L

        val selected = synchronized(ringLock) {
            val all = ringSamples.toList()
            val startKeyframeIdx = all.indexOfLast {
                it.ptsUs <= startTargetUs && (it.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
            }.takeIf { it >= 0 }
                ?: all.indexOfFirst { (it.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 }

            if (startKeyframeIdx < 0) return@synchronized emptyList()

            all.drop(startKeyframeIdx).filter { it.ptsUs <= endTargetUs }
        }

        if (selected.size < 10) return null

        val tempFile = File(context.cacheDir, "live_tmp_${System.currentTimeMillis()}.mp4")
        var muxer: MediaMuxer? = null
        return try {
            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackIdx = muxer.addTrack(format)
            muxer.start()

            val basePtsUs = selected.first().ptsUs
            val info = MediaCodec.BufferInfo()
            for (sample in selected) {
                info.set(
                    0,
                    sample.data.size,
                    (sample.ptsUs - basePtsUs).coerceAtLeast(0L),
                    sample.flags
                )
                muxer.writeSampleData(trackIdx, ByteBuffer.wrap(sample.data), info)
            }
            muxer.stop()
            muxer.release()
            muxer = null

            MediaStoreSaver.saveVideoFileToGallery(context, tempFile, prefix = "LIVE")
        } catch (_: Exception) {
            null
        } finally {
            try {
                muxer?.release()
            } catch (_: Exception) {
            }
            tempFile.delete()
        }
    }

    private fun drainLoop() {
        val encoder = codec ?: return
        val info = MediaCodec.BufferInfo()

        while (running.get()) {
            // Minta Sync Frame tiap 500ms agar titik potong 1.5s selalu presisi
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastKeyframeRequestMs >= 500L) {
                lastKeyframeRequestMs = nowMs
                try {
                    encoder.setParameters(Bundle().apply {
                        putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                    })
                } catch (_: Exception) {
                }
            }

            val status = try {
                encoder.dequeueOutputBuffer(info, 15_000L)
            } catch (_: Exception) {
                break
            }

            if (status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                outputFormat = encoder.outputFormat
            } else if (status >= 0) {
                val buf = encoder.getOutputBuffer(status)
                if (buf != null && info.size > 0 &&
                    (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                ) {
                    val bytes = ByteArray(info.size)
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    buf.get(bytes)

                    synchronized(ringLock) {
                        ringSamples.addLast(
                            EncodedSample(
                                data = bytes,
                                ptsUs = info.presentationTimeUs,
                                flags = info.flags
                            )
                        )
                        val cutoff = info.presentationTimeUs - maxBufferWindowUs
                        while (ringSamples.isNotEmpty() && ringSamples.first().ptsUs < cutoff) {
                            ringSamples.removeFirst()
                        }
                    }
                }
                encoder.releaseOutputBuffer(status, false)
            }
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        try {
            drainThread?.join(500)
        } catch (_: InterruptedException) {
        }
        try {
            codec?.stop()
        } catch (_: Exception) {
        }
        try {
            codec?.release()
        } catch (_: Exception) {
        }
        codec = null
        try {
            inputSurface?.release()
        } catch (_: Exception) {
        }
        inputSurface = null
        eglSurface = null
        outputFormat = null
        synchronized(ringLock) { ringSamples.clear() }
    }
}
