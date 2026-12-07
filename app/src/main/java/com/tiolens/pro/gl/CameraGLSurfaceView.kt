package com.tiolens.pro.gl

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLSurfaceView
import com.tiolens.pro.model.PhotographicStyle
import java.nio.ByteBuffer

class CameraGLSurfaceView(
    context: Context,
    onSurfaceTextureReady: (SurfaceTexture) -> Unit
) : GLSurfaceView(context) {

    val renderer: CameraRenderer

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(RecordableEglConfigChooser())
        preserveEGLContextOnPause = true

        renderer = CameraRenderer(
            onSurfaceTextureReady = onSurfaceTextureReady,
            onRequestRender = { requestRender() }
        )
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setPhotographicStyle(style: PhotographicStyle) {
        renderer.currentStyle = style
        requestRender()
    }

    fun setBokehState(enabled: Boolean, apertureFStop: Float) {
        renderer.bokehEnabled = enabled
        renderer.bokehApertureFStop = apertureFStop
        requestRender()
    }

    fun setInputAspectRatio(aspectRatio: Float) {
        renderer.setInputAspectRatio(aspectRatio)
        requestRender()
    }

    fun attachVideoSurface(videoSurface: EglVideoSurface?) {
        queueEvent {
            renderer.attachVideoSurface(videoSurface)
        }
    }

    fun updateSegmentationMask(
        maskBuffer: ByteBuffer,
        width: Int,
        height: Int,
        sensorRotation: Int,
        isFrontCamera: Boolean
    ) {
        renderer.updateSegmentationMask(
            maskBuffer = maskBuffer,
            width = width,
            height = height,
            sensorRotation = sensorRotation,
            isFrontCamera = isFrontCamera
        )
    }

    fun releaseRenderer() {
        queueEvent {
            renderer.release()
        }
    }
}
