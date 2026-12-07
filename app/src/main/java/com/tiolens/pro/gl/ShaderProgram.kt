package com.tiolens.pro.gl

import android.opengl.GLES20

class ShaderProgram(
    vertexSource: String,
    fragmentSource: String
) {
    val programId: Int

    init {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)

        programId = GLES20.glCreateProgram()
        if (programId == 0) {
            throw IllegalStateException("Gagal membuat program OpenGL")
        }

        GLES20.glAttachShader(programId, vertexShader)
        GLES20.glAttachShader(programId, fragmentShader)
        GLES20.glLinkProgram(programId)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(programId, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(programId)
            GLES20.glDeleteProgram(programId)
            throw IllegalStateException("Gagal link shader: $log")
        }

        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)
    }

    fun use() {
        GLES20.glUseProgram(programId)
    }

    fun getAttrib(name: String): Int = GLES20.glGetAttribLocation(programId, name)

    fun getUniform(name: String): Int = GLES20.glGetUniformLocation(programId, name)

    fun release() {
        GLES20.glDeleteProgram(programId)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) throw IllegalStateException("Gagal membuat shader tipe $type")
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)

        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("Gagal kompilasi shader: $log")
        }
        return shader
    }

    companion object {
        const val QUAD_VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uMvpMatrix;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = uMvpMatrix * aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        // Konversi OES Camera2 -> 2D FBO + Photographic Styles Real-Time
        const val OES_STYLE_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uOesTexture;
            uniform float uContrast;
            uniform float uSaturation;
            uniform float uWarmth;
            uniform float uToneStrength;

            void main() {
                vec3 color = texture2D(uOesTexture, vTexCoord).rgb;

                // S-Curve kontras lembut ala iPhone Photographic Styles
                vec3 sCurve = color * color * (3.0 - 2.0 * color);
                color = mix(color, sCurve, uToneStrength);

                // Kontras
                color = (color - 0.5) * uContrast + 0.5;

                // Saturasi berbasis luminansi Rec.709
                float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
                color = mix(vec3(luma), color, uSaturation);

                // Kehangatan warna (Warmth)
                color.r += uWarmth * 0.08;
                color.b -= uWarmth * 0.07;

                gl_FragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
            }
        """

        // Separable 9-tap Gaussian Blur untuk Bokeh lembut resolusi tinggi
        const val BLUR_FRAGMENT_SHADER = """
            precision highp float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            uniform vec2 uTexelOffset;

            void main() {
                vec3 sum = texture2D(uTexture, vTexCoord).rgb * 0.227027;
                sum += texture2D(uTexture, vTexCoord + uTexelOffset * 1.384615).rgb * 0.316216;
                sum += texture2D(uTexture, vTexCoord - uTexelOffset * 1.384615).rgb * 0.316216;
                sum += texture2D(uTexture, vTexCoord + uTexelOffset * 3.230769).rgb * 0.070270;
                sum += texture2D(uTexture, vTexCoord - uTexelOffset * 3.230769).rgb * 0.070270;
                gl_FragColor = vec4(sum, 1.0);
            }
        """

        // Komposit Cinematic Bokeh Anti-Pecah dengan Feathering Halus
        const val BOKEH_COMPOSITE_FRAGMENT_SHADER = """
            precision highp float;
            varying vec2 vTexCoord;
            uniform sampler2D uSharpTexture;
            uniform sampler2D uBlurTexture;
            uniform sampler2D uMaskTexture;
            uniform mat4 uMaskMatrix;
            uniform float uBokehEnabled;

            void main() {
                vec3 sharp = texture2D(uSharpTexture, vTexCoord).rgb;
                if (uBokehEnabled < 0.5) {
                    gl_FragColor = vec4(sharp, 1.0);
                    return;
                }

                vec3 blurred = texture2D(uBlurTexture, vTexCoord).rgb;
                vec2 maskUv = (uMaskMatrix * vec4(vTexCoord, 0.0, 1.0)).xy;
                float rawMask = texture2D(uMaskTexture, clamp(maskUv, 0.0, 1.0)).r;

                // Edge feathering halus agar rambut & bahu tidak bergerigi
                float subjectAlpha = smoothstep(0.28, 0.78, rawMask);
                vec3 finalColor = mix(blurred, sharp, subjectAlpha);
                gl_FragColor = vec4(finalColor, 1.0);
            }
        """

        // Render langsung ke layar atau EGLSurface MediaCodec
        const val PASSTHROUGH_FRAGMENT_SHADER = """
            precision highp float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """
    }
}
