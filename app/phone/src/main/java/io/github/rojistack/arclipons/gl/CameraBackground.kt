package io.github.rojistack.arclipons.gl

import android.opengl.GLES11Ext
import android.opengl.GLES30
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame

/** Draws ARCore's camera image as a full-viewport background (phone-screen passthrough). */
class CameraBackground {
    var textureId = 0
        private set
    private var program = 0
    private var hasUv = false

    private val ndc = GlUtil.floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val uv = GlUtil.floatBuffer(FloatArray(8))

    fun create() {
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        textureId = t[0]
        val target = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        GLES30.glBindTexture(target, textureId)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        program = GlUtil.program(VS, FS)
        hasUv = false
    }

    fun updateUv(frame: Frame) {
        if (frame.hasDisplayGeometryChanged() || !hasUv) {
            ndc.position(0); uv.position(0)
            frame.transformCoordinates2d(
                Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc,
                Coordinates2d.TEXTURE_NORMALIZED, uv
            )
            ndc.position(0); uv.position(0)
            hasUv = true
        }
    }

    fun draw() {
        if (!hasUv) return
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "u_Tex"), 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, ndc)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, uv)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDepthMask(true)
    }

    private companion object {
        const val VS = """#version 300 es
layout(location = 0) in vec2 a_Pos;
layout(location = 1) in vec2 a_Uv;
out vec2 v_Uv;
void main() { v_Uv = a_Uv; gl_Position = vec4(a_Pos, 0.0, 1.0); }
"""
        const val FS = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES u_Tex;
in vec2 v_Uv;
out vec4 o_Color;
void main() { o_Color = texture(u_Tex, v_Uv); }
"""
    }
}
