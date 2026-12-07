package com.tiolens.pro.gl

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.tiolens.pro.model.PhotographicStyle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class CameraRenderer(
    private val onSurfaceTextureReady: (SurfaceTexture) -> Unit,
    private val onRequestRender: () -> Unit
) : GLSurfaceView.Renderer, SurfaceTexture.OnFrameAvailableListener {

    private var oesTextureId = 0
    private var surfaceTexture: SurfaceTexture? = null
    @Volatile private var frameAvailable = false

    private var oesStyleProgram: ShaderProgram? = null
    private var blurProgram: ShaderProgram? = null
    private var bokehCompositeProgram: ShaderProgram? = null
    private var passthroughProgram: ShaderProgram? = null

    private var fboWidth = 0
    private var fboHeight = 0
    private var viewportWidth = 0
    private var viewportHeight = 0

    // Framebuffers: 0=Scene tajam, 1=Blur H, 2=Blur V, 3=Final komposit
    private val fbos = IntArray(4)
    private val fboTextures = IntArray(4)

    // Masker ML Kit Selfie Segmentation
    private var maskTextureId = 0
    private var pendingMaskBuffer: ByteBuffer? = null
    private var pendingMaskW = 0
    private var pendingMaskH = 0
    private var maskSensorRotation = 0
    private var maskMirrorFront = false
    private val maskLock = Any()

    // Parameter efek aktif
    @Volatile var currentStyle: PhotographicStyle = PhotographicStyle.STANDARD
    @Volatile var bokehEnabled: Boolean = false
    @Volatile var bokehApertureFStop: Float = 2.0f
    @Volatile private var inputAspectRatio: Float = 4f / 3f

    // Target surface video (MediaCodec / Live Photo)
    private val encoderLock = Any()
    private var activeVideoSurface: EglVideoSurface? = null
    private var pendingReleaseVideoSurface: EglVideoSurface? = null

    private val identityMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val stMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val displayMvpMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val videoMvpMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val maskMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    private val vertexBuffer: FloatBuffer = createFloatBuffer(
        floatArrayOf(
            -1f, -1f, 0f,
            1f, -1f, 0f,
            -1f, 1f, 0f,
            1f, 1f, 0f
        )
    )
    private val texCoordBuffer: FloatBuffer = createFloatBuffer(
        floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
    )

    fun setInputAspectRatio(aspectRatio: Float) {
        inputAspectRatio = aspectRatio
    }

    fun attachVideoSurface(videoSurface: EglVideoSurface?) {
        synchronized(encoderLock) {
            if (activeVideoSurface != null && activeVideoSurface !== videoSurface) {
                pendingReleaseVideoSurface = activeVideoSurface
            }
            activeVideoSurface = videoSurface
        }
    }

    fun updateSegmentationMask(
        maskBuffer: ByteBuffer,
        width: Int,
        height: Int,
        sensorRotation: Int,
        isFrontCamera: Boolean
    ) {
        synchronized(maskLock) {
            val copy = ByteBuffer.allocateDirect(maskBuffer.remaining())
            maskBuffer.rewind()
            copy.put(maskBuffer)
            copy.flip()
            pendingMaskBuffer = copy
            pendingMaskW = width
            pendingMaskH = height
            maskSensorRotation = sensorRotation
            maskMirrorFront = isFrontCamera
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)

        oesStyleProgram = ShaderProgram(
            ShaderProgram.QUAD_VERTEX_SHADER,
            ShaderProgram.OES_STYLE_FRAGMENT_SHADER
        )
        blurProgram = ShaderProgram(
            ShaderProgram.QUAD_VERTEX_SHADER,
            ShaderProgram.BLUR_FRAGMENT_SHADER
        )
        bokehCompositeProgram = ShaderProgram(
            ShaderProgram.QUAD_VERTEX_SHADER,
            ShaderProgram.BOKEH_COMPOSITE_FRAGMENT_SHADER
        )
        passthroughProgram = ShaderProgram(
            ShaderProgram.QUAD_VERTEX_SHADER,
            ShaderProgram.PASSTHROUGH_FRAGMENT_SHADER
        )

        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        oesTextureId = textures[0]
        maskTextureId = textures[1]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTextureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(oesTextureId)
        st.setOnFrameAvailableListener(this)
        surfaceTexture = st
        onSurfaceTextureReady(st)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width
        viewportHeight = height
        GLES20.glViewport(0, 0, width, height)
        recreateFbos(width.coerceAtMost(1440), height.coerceAtMost(1920))
    }

    override fun onFrameAvailable(st: SurfaceTexture?) {
        frameAvailable = true
        onRequestRender()
    }

    override fun onDrawFrame(gl: GL10?) {
        val st = surfaceTexture ?: return
        if (frameAvailable) {
            st.updateTexImage()
            st.getTransformMatrix(stMatrix)
            frameAvailable = false
        }

        if (fboWidth <= 0 || fboHeight <= 0) return

        // 1. Render OES Camera2 -> FBO 0 (Scene tajam + Photographic Style)
        renderOesToFbo0()

        // 2. Upload mask ML Kit terbaru bila ada & jalankan 2-pass blur jika mode Cinematic aktif
        if (bokehEnabled) {
            uploadPendingMaskIfAny()
            renderSeparableBlur()
        }

        // 3. Komposit akhir ke FBO 3
        renderCompositeToFbo3()

        // 4. Tampilkan FBO 3 ke layar utama
        val displaySurface = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val display = EGL14.eglGetCurrentDisplay()
        val context = EGL14.eglGetCurrentContext()

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        computeCenterFitMvp(
            targetW = viewportWidth,
            targetH = viewportHeight,
            sourceAspect = inputAspectRatio,
            outMatrix = displayMvpMatrix
        )
        drawTexture2D(fboTextures[3], displayMvpMatrix)

        // 5. Kirim FBO 3 langsung ke MediaCodec EGLSurface (0 copy CPU) bila sedang merekam
        synchronized(encoderLock) {
            pendingReleaseVideoSurface?.release()
            pendingReleaseVideoSurface = null

            val videoSurface = activeVideoSurface
            if (videoSurface != null) {
                if (videoSurface.makeCurrent(context)) {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    GLES20.glViewport(0, 0, videoSurface.width, videoSurface.height)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    computeCenterCropMvp(
                        targetW = videoSurface.width,
                        targetH = videoSurface.height,
                        sourceAspect = inputAspectRatio,
                        outMatrix = videoMvpMatrix
                    )
                    drawTexture2D(fboTextures[3], videoMvpMatrix)
                    videoSurface.setPresentationTime(st.timestamp)
                    videoSurface.swapBuffers()
                    EGL14.eglMakeCurrent(display, displaySurface, displaySurface, context)
                }
            }
        }
    }

    private fun renderOesToFbo0() {
        val prog = oesStyleProgram ?: return
        val style = currentStyle

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[0])
        GLES20.glViewport(0, 0, fboWidth, fboHeight)
        prog.use()

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glUniform1i(prog.getUniform("uOesTexture"), 0)

        GLES20.glUniformMatrix4fv(prog.getUniform("uMvpMatrix"), 1, false, identityMatrix, 0)
        GLES20.glUniformMatrix4fv(prog.getUniform("uTexMatrix"), 1, false, stMatrix, 0)
        GLES20.glUniform1f(prog.getUniform("uContrast"), style.contrast)
        GLES20.glUniform1f(prog.getUniform("uSaturation"), style.saturation)
        GLES20.glUniform1f(prog.getUniform("uWarmth"), style.warmth)
        GLES20.glUniform1f(prog.getUniform("uToneStrength"), style.toneStrength)

        drawQuad(prog)
    }

    private fun renderSeparableBlur() {
        val prog = blurProgram ?: return
        val halfW = (fboWidth / 2).coerceAtLeast(1)
        val halfH = (fboHeight / 2).coerceAtLeast(1)

        // Konversi bukaan f/1.4 (blur kuat) .. f/5.6 (blur halus)
        val apertureNormalized = ((5.6f - bokehApertureFStop) / (5.6f - 1.4f)).coerceIn(0.15f, 1.0f)
        val blurSpread = 1.0f + apertureNormalized * 3.8f

        // Pass Horizontal: FBO 0 -> FBO 1
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[1])
        GLES20.glViewport(0, 0, halfW, halfH)
        prog.use()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTextures[0])
        GLES20.glUniform1i(prog.getUniform("uTexture"), 0)
        GLES20.glUniformMatrix4fv(prog.getUniform("uMvpMatrix"), 1, false, identityMatrix, 0)
        GLES20.glUniformMatrix4fv(prog.getUniform("uTexMatrix"), 1, false, identityMatrix, 0)
        GLES20.glUniform2f(prog.getUniform("uTexelOffset"), blurSpread / halfW, 0f)
        drawQuad(prog)

        // Pass Vertical: FBO 1 -> FBO 2
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[2])
        GLES20.glViewport(0, 0, halfW, halfH)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTextures[1])
        GLES20.glUniform2f(prog.getUniform("uTexelOffset"), 0f, blurSpread / halfH)
        drawQuad(prog)
    }

    private fun renderCompositeToFbo3() {
        val prog = bokehCompositeProgram ?: return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[3])
        GLES20.glViewport(0, 0, fboWidth, fboHeight)
        prog.use()

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTextures[0])
        GLES20.glUniform1i(prog.getUniform("uSharpTexture"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTextures[2])
        GLES20.glUniform1i(prog.getUniform("uBlurTexture"), 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTextureId)
        GLES20.glUniform1i(prog.getUniform("uMaskTexture"), 2)

        updateMaskTransformMatrix()
        GLES20.glUniformMatrix4fv(prog.getUniform("uMvpMatrix"), 1, false, identityMatrix, 0)
        GLES20.glUniformMatrix4fv(prog.getUniform("uTexMatrix"), 1, false, identityMatrix, 0)
        GLES20.glUniformMatrix4fv(prog.getUniform("uMaskMatrix"), 1, false, maskMatrix, 0)
        GLES20.glUniform1f(prog.getUniform("uBokehEnabled"), if (bokehEnabled) 1.0f else 0.0f)

        drawQuad(prog)
    }

    private fun drawTexture2D(textureId: Int, mvpMatrix: FloatArray) {
        val prog = passthroughProgram ?: return
        prog.use()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(prog.getUniform("uTexture"), 0)
        GLES20.glUniformMatrix4fv(prog.getUniform("uMvpMatrix"), 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(prog.getUniform("uTexMatrix"), 1, false, identityMatrix, 0)
        drawQuad(prog)
    }

    private fun drawQuad(program: ShaderProgram) {
        val posHandle = program.getAttrib("aPosition")
        val texHandle = program.getAttrib("aTexCoord")
        GLES20.glEnableVertexAttribArray(posHandle)
        GLES20.glVertexAttribPointer(posHandle, 3, GLES20.GL_FLOAT, false, 0, vertexBuffer)
        GLES20.glEnableVertexAttribArray(texHandle)
        GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posHandle)
        GLES20.glDisableVertexAttribArray(texHandle)
    }

    private fun uploadPendingMaskIfAny() {
        synchronized(maskLock) {
            val buf = pendingMaskBuffer ?: return
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTextureId)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_LUMINANCE,
                pendingMaskW,
                pendingMaskH,
                0,
                GLES20.GL_LUMINANCE,
                GLES20.GL_UNSIGNED_BYTE,
                buf
            )
            pendingMaskBuffer = null
        }
    }

    private fun updateMaskTransformMatrix() {
        Matrix.setIdentityM(maskMatrix, 0)
        // Flip vertikal karena koordinat ML Kit dimulai dari kiri-atas sedangkan OpenGL dari kiri-bawah
        Matrix.translateM(maskMatrix, 0, 0.5f, 0.5f, 0f)
        if (maskMirrorFront) {
            Matrix.scaleM(maskMatrix, 0, -1f, -1f, 1f)
        } else {
            Matrix.scaleM(maskMatrix, 0, 1f, -1f, 1f)
        }
        Matrix.translateM(maskMatrix, 0, -0.5f, -0.5f, 0f)
    }

    private fun recreateFbos(width: Int, height: Int) {
        deleteFbos()
        fboWidth = width
        fboHeight = height

        GLES20.glGenFramebuffers(4, fbos, 0)
        GLES20.glGenTextures(4, fboTextures, 0)

        for (i in 0 until 4) {
            val texW = if (i == 1 || i == 2) (width / 2).coerceAtLeast(1) else width
            val texH = if (i == 1 || i == 2) (height / 2).coerceAtLeast(1) else height

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTextures[i])
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                texW,
                texH,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                null
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[i])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                fboTextures[i],
                0
            )
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun computeCenterFitMvp(
        targetW: Int,
        targetH: Int,
        sourceAspect: Float,
        outMatrix: FloatArray
    ) {
        Matrix.setIdentityM(outMatrix, 0)
        if (targetW <= 0 || targetH <= 0) return
        // Di mode portrait, rasio tampilan adalah lebar/tinggi (mis. 3/4 atau 9/16)
        val portraitSourceAspect = 1f / sourceAspect.coerceAtLeast(0.5f)
        val viewAspect = targetW.toFloat() / targetH.toFloat()
        if (viewAspect > portraitSourceAspect) {
            val scaleX = portraitSourceAspect / viewAspect
            Matrix.scaleM(outMatrix, 0, scaleX, 1f, 1f)
        } else {
            val scaleY = viewAspect / portraitSourceAspect
            Matrix.scaleM(outMatrix, 0, 1f, scaleY, 1f)
        }
    }

    private fun computeCenterCropMvp(
        targetW: Int,
        targetH: Int,
        sourceAspect: Float,
        outMatrix: FloatArray
    ) {
        Matrix.setIdentityM(outMatrix, 0)
        if (targetW <= 0 || targetH <= 0) return
        val portraitSourceAspect = 1f / sourceAspect.coerceAtLeast(0.5f)
        val viewAspect = targetW.toFloat() / targetH.toFloat()
        if (viewAspect > portraitSourceAspect) {
            val scaleY = viewAspect / portraitSourceAspect
            Matrix.scaleM(outMatrix, 0, 1f, scaleY, 1f)
        } else {
            val scaleX = portraitSourceAspect / viewAspect
            Matrix.scaleM(outMatrix, 0, scaleX, 1f, 1f)
        }
    }

    private fun deleteFbos() {
        if (fbos[0] != 0) {
            GLES20.glDeleteFramebuffers(4, fbos, 0)
            GLES20.glDeleteTextures(4, fboTextures, 0)
            fbos.fill(0)
            fboTextures.fill(0)
        }
    }

    fun release() {
        synchronized(encoderLock) {
            activeVideoSurface?.release()
            activeVideoSurface = null
            pendingReleaseVideoSurface?.release()
            pendingReleaseVideoSurface = null
        }
        surfaceTexture?.release()
        surfaceTexture = null
        deleteFbos()
        oesStyleProgram?.release()
        blurProgram?.release()
        bokehCompositeProgram?.release()
        passthroughProgram?.release()
    }

    private fun createFloatBuffer(data: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }
    }
}
