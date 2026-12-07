package com.tiolens.pro.gl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLSurfaceView
import android.view.Surface
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig as KhronosConfig
import javax.microedition.khronos.egl.EGLDisplay as KhronosDisplay

/**
 * Mengikat input Surface milik MediaCodec ke EGLContext GLSurfaceView
 * agar encoding video & Live Photo berjalan langsung di GPU tanpa copy CPU.
 */
class EglVideoSurface(
    val inputSurface: Surface,
    val width: Int,
    val height: Int
) {
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var isInitialized = false

    fun initializeOnGlThread() {
        if (isInitialized) return
        eglDisplay = EGL14.eglGetCurrentDisplay()
        val config = chooseRecordableConfig(eglDisplay)
            ?: throw IllegalStateException("EGLConfig untuk perekaman video tidak ditemukan")

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(
            eglDisplay,
            config,
            inputSurface,
            surfaceAttribs,
            0
        )
        if (eglSurface == EGL14.EGL_NO_SURFACE) {
            throw IllegalStateException("Gagal membuat EGLSurface untuk MediaCodec")
        }
        isInitialized = true
    }

    fun makeCurrent(context: EGLContext): Boolean {
        if (!isInitialized) initializeOnGlThread()
        return EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, context)
    }

    fun setPresentationTime(timestampNs: Long) {
        if (isInitialized) {
            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, timestampNs)
        }
    }

    fun swapBuffers(): Boolean {
        return if (isInitialized) EGL14.eglSwapBuffers(eglDisplay, eglSurface) else false
    }

    fun release() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        isInitialized = false
    }

    private fun chooseRecordableConfig(display: EGLDisplay): EGLConfig? {
        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(display, attribList, 0, configs, 0, 1, numConfigs, 0)
        return if (numConfigs[0] > 0) configs[0] else null
    }

    companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}

/**
 * Config chooser untuk GLSurfaceView agar mendukung sharing dengan MediaCodec Surface.
 */
class RecordableEglConfigChooser : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: KhronosDisplay): KhronosConfig {
        val attribs = intArrayOf(
            EGL10.EGL_RED_SIZE, 8,
            EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_DEPTH_SIZE, 0,
            EGL10.EGL_STENCIL_SIZE, 0,
            EGL10.EGL_RENDERABLE_TYPE, 4, // EGL_OPENGL_ES2_BIT
            EglVideoSurface.EGL_RECORDABLE_ANDROID, 1,
            EGL10.EGL_NONE
        )
        val numConfig = IntArray(1)
        egl.eglChooseConfig(display, attribs, null, 0, numConfig)
        val count = numConfig[0]
        if (count <= 0) {
            throw IllegalArgumentException("Tidak ada EGLConfig yang mendukung perekaman")
        }
        val configs = arrayOfNulls<KhronosConfig>(count)
        egl.eglChooseConfig(display, attribs, configs, count, numConfig)
        return configs.firstOrNull { it != null }
            ?: throw IllegalStateException("Gagal memilih EGLConfig")
    }
}
