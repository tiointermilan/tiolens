package com.tiolens.pro.media

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.view.Surface
import com.tiolens.pro.gl.EglVideoSurface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

class HardwareVideoRecorder(
    private val context: Context
) {
    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var muxer: MediaMuxer? = null
    private var saveTarget: VideoSaveTarget? = null
    private var eglVideoSurface: EglVideoSurface? = null
    private var inputSurface: Surface? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var audioEnabled = true
    private var slowMoTimeScale = 1.0

    @Volatile private var muxerStarted = false
    @Volatile private var hasVideoFrames = false
    private val isRecording = AtomicBoolean(false)
    private val muxerLock = Any()

    private var firstVideoPtsUs = -1L
    private var firstAudioPtsUs = -1L

    private var videoDrainThread: Thread? = null
    private var audioRecordThread: Thread? = null
    private var audioDrainThread: Thread? = null

    /**
     * Memulai perekaman video hardware.
     * Jika [useGpuSurface] = true, mengembalikan [EglVideoSurface] untuk diikat ke CameraRenderer.
     * Jika false (Slow-Mo 120fps langsung Camera2), gunakan [getDirectInputSurface].
     */
    fun start(
        width: Int,
        height: Int,
        fps: Int,
        bitrateBps: Int,
        preferHevc: Boolean = true,
        recordAudio: Boolean = true,
        slowMoPlaybackFactor: Double = 1.0,
        orientationHint: Int = 0,
        useGpuSurface: Boolean = true
    ): EglVideoSurface? {
        if (!isRecording.compareAndSet(false, true)) return null

        val safeW = (width / 2) * 2
        val safeH = (height / 2) * 2
        audioEnabled = recordAudio && slowMoPlaybackFactor == 1.0
        slowMoTimeScale = slowMoPlaybackFactor.coerceAtLeast(1.0)
        videoTrackIndex = -1
        audioTrackIndex = -1
        muxerStarted = false
        hasVideoFrames = false
        firstVideoPtsUs = -1L
        firstAudioPtsUs = -1L

        val prefix = if (slowMoTimeScale > 1.0) "SLOMO" else "VID"
        val target = MediaStoreSaver.createPendingVideoTarget(context, prefix)
            ?: run {
                isRecording.set(false)
                return null
            }
        saveTarget = target

        muxer = if (target.fileDescriptor != null) {
            MediaMuxer(target.fileDescriptor.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } else {
            MediaMuxer(target.legacyFile!!.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }.apply {
            setOrientationHint(orientationHint)
        }

        val codec = createVideoEncoder(safeW, safeH, fps, bitrateBps, preferHevc)
        videoCodec = codec
        val surface = codec.createInputSurface()
        inputSurface = surface
        codec.start()

        if (audioEnabled) {
            setupAudioEncoder()
        }

        videoDrainThread = Thread({ drainVideoEncoder() }, "VideoDrainThread").apply { start() }

        if (audioEnabled) {
            audioRecordThread = Thread({ pumpAudioMicToCodec() }, "AudioMicThread").apply { start() }
            audioDrainThread = Thread({ drainAudioEncoder() }, "AudioDrainThread").apply { start() }
        }

        return if (useGpuSurface) {
            EglVideoSurface(surface, safeW, safeH).also { eglVideoSurface = it }
        } else {
            null
        }
    }

    fun getDirectInputSurface(): Surface? = inputSurface

    fun stopAndSave(): Uri? {
        if (!isRecording.compareAndSet(true, false)) return null

        try {
            videoCodec?.signalEndOfInputStream()
        } catch (_: Exception) {
        }

        try {
            audioRecordThread?.join(600)
            audioDrainThread?.join(600)
            videoDrainThread?.join(1500)
        } catch (_: InterruptedException) {
        }

        synchronized(muxerLock) {
            try {
                if (muxerStarted) {
                    muxer?.stop()
                }
            } catch (_: Exception) {
            }
            try {
                muxer?.release()
            } catch (_: Exception) {
            }
            muxer = null
        }

        releaseCodecs()

        val target = saveTarget
        saveTarget = null
        return if (target != null) {
            val valid = muxerStarted && hasVideoFrames
            MediaStoreSaver.finalizeVideoTarget(context, target, deleteIfFailed = !valid)
            if (valid) target.uri else null
        } else null
    }

    private fun createVideoEncoder(
        width: Int,
        height: Int,
        fps: Int,
        bitrateBps: Int,
        preferHevc: Boolean
    ): MediaCodec {
        val mimes = if (preferHevc) {
            listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)
        } else {
            listOf(MediaFormat.MIMETYPE_VIDEO_AVC)
        }

        for (mime in mimes) {
            try {
                val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                val codec = MediaCodec.createEncoderByType(mime)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return codec
            } catch (_: Exception) {
            }
        }
        throw IllegalStateException("Tidak ada hardware video encoder yang kompatibel")
    }

    @SuppressLint("MissingPermission")
    private fun setupAudioEncoder() {
        try {
            val sampleRate = 48000
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                channelConfig,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferSize = (minBuf * 2).coerceAtLeast(4096)

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.CAMCORDER,
                sampleRate,
                channelConfig,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                audioEnabled = false
                return
            }

            val audioFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                1
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufferSize)
            }

            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            audioRecord = recorder
            audioCodec = codec
        } catch (_: Exception) {
            audioEnabled = false
        }
    }

    private fun drainVideoEncoder() {
        val codec = videoCodec ?: return
        val bufferInfo = MediaCodec.BufferInfo()

        while (true) {
            val status = try {
                codec.dequeueOutputBuffer(bufferInfo, 10_000L)
            } catch (_: Exception) {
                break
            }

            if (status == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!isRecording.get()) break
            } else if (status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized(muxerLock) {
                    if (!muxerStarted) {
                        videoTrackIndex = muxer?.addTrack(codec.outputFormat) ?: -1
                        tryStartMuxerLocked()
                    }
                }
            } else if (status >= 0) {
                val encodedData = codec.getOutputBuffer(status)
                if (encodedData != null && bufferInfo.size > 0 &&
                    (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                ) {
                    synchronized(muxerLock) {
                        if (muxerStarted && videoTrackIndex >= 0) {
                            if (firstVideoPtsUs < 0L) firstVideoPtsUs = bufferInfo.presentationTimeUs
                            val relativePts = (bufferInfo.presentationTimeUs - firstVideoPtsUs).coerceAtLeast(0L)
                            bufferInfo.presentationTimeUs = (relativePts * slowMoTimeScale).toLong()
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer?.writeSampleData(videoTrackIndex, encodedData, bufferInfo)
                            hasVideoFrames = true
                        }
                    }
                }
                codec.releaseOutputBuffer(status, false)
                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
    }

    private fun pumpAudioMicToCodec() {
        val recorder = audioRecord ?: return
        val codec = audioCodec ?: return
        val tempBuf = ByteArray(2048)

        try {
            recorder.startRecording()
            while (isRecording.get()) {
                val read = recorder.read(tempBuf, 0, tempBuf.size)
                if (read > 0) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inputBuf = codec.getInputBuffer(inIdx) ?: continue
                        inputBuf.clear()
                        inputBuf.put(tempBuf, 0, read)
                        val ptsUs = System.nanoTime() / 1000L
                        codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                    }
                }
            }
            val eosIdx = codec.dequeueInputBuffer(10_000L)
            if (eosIdx >= 0) {
                codec.queueInputBuffer(
                    eosIdx,
                    0,
                    0,
                    System.nanoTime() / 1000L,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                )
            }
        } catch (_: Exception) {
        } finally {
            try {
                recorder.stop()
            } catch (_: Exception) {
            }
        }
    }

    private fun drainAudioEncoder() {
        val codec = audioCodec ?: return
        val bufferInfo = MediaCodec.BufferInfo()

        while (true) {
            val status = try {
                codec.dequeueOutputBuffer(bufferInfo, 10_000L)
            } catch (_: Exception) {
                break
            }

            if (status == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!isRecording.get()) break
            } else if (status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized(muxerLock) {
                    if (!muxerStarted) {
                        audioTrackIndex = muxer?.addTrack(codec.outputFormat) ?: -1
                        tryStartMuxerLocked()
                    }
                }
            } else if (status >= 0) {
                val encodedData = codec.getOutputBuffer(status)
                if (encodedData != null && bufferInfo.size > 0 &&
                    (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                ) {
                    synchronized(muxerLock) {
                        if (muxerStarted && audioTrackIndex >= 0) {
                            if (firstAudioPtsUs < 0L) firstAudioPtsUs = bufferInfo.presentationTimeUs
                            bufferInfo.presentationTimeUs =
                                (bufferInfo.presentationTimeUs - firstAudioPtsUs).coerceAtLeast(0L)
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer?.writeSampleData(audioTrackIndex, encodedData, bufferInfo)
                        }
                    }
                }
                codec.releaseOutputBuffer(status, false)
                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
    }

    private fun tryStartMuxerLocked() {
        val videoReady = videoTrackIndex >= 0
        val audioReady = !audioEnabled || audioTrackIndex >= 0
        if (videoReady && audioReady && !muxerStarted) {
            muxer?.start()
            muxerStarted = true
        }
    }

    private fun releaseCodecs() {
        try {
            videoCodec?.stop()
        } catch (_: Exception) {
        }
        try {
            videoCodec?.release()
        } catch (_: Exception) {
        }
        videoCodec = null

        try {
            audioCodec?.stop()
        } catch (_: Exception) {
        }
        try {
            audioCodec?.release()
        } catch (_: Exception) {
        }
        audioCodec = null

        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null

        try {
            inputSurface?.release()
        } catch (_: Exception) {
        }
        inputSurface = null
        eglVideoSurface = null
    }
}
