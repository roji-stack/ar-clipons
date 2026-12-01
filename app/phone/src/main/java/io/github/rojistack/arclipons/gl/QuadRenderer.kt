package io.github.rojistack.arclipons.gl

import android.opengl.GLES11Ext
import android.opengl.GLES30

/**
 * Draws a textured unit quad (-0.5..0.5 in X/Y, facing +Z) with an optional border, grey-out and
 * gaze cursor. Two shader variants: GL_TEXTURE_2D (Canvas windows) and GL_TEXTURE_EXTERNAL_OES
 * (app windows fed by a SurfaceTexture).
 */
class QuadRenderer {
    private class Prog(val id: Int) {
        val uMvp = GLES30.glGetUniformLocation(id, "u_Mvp")
        val uTex = GLES30.glGetUniformLocation(id, "u_Tex")
        val uBorder = GLES30.glGetUniformLocation(id, "u_Border")
        val uSize = GLES30.glGetUniformLocation(id, "u_Size")
        val uDim = GLES30.glGetUniformLocation(id, "u_Dim")
        val uCursor = GLES30.glGetUniformLocation(id, "u_Cursor")
        val uTexMatrix = GLES30.glGetUniformLocation(id, "u_TexMatrix")
    }

    private lateinit var prog2d: Prog
    private lateinit var progOes: Prog
    private var current: Prog? = null
    private var vbo = 0
    private val noCursor = floatArrayOf(0f, 0f, 0f)

    fun create() {
        prog2d = Prog(GlUtil.program(VS, FS_2D))
        progOes = Prog(GlUtil.program(VS, FS_OES))
        // x, y, z, u, v. Row 0 of the image is the top, so v = 0 at +Y.
        val data = floatArrayOf(
            -0.5f, -0.5f, 0f, 0f, 1f,
            0.5f, -0.5f, 0f, 1f, 1f,
            -0.5f, 0.5f, 0f, 0f, 0f,
            0.5f, 0.5f, 0f, 1f, 0f,
        )
        val b = IntArray(1)
        GLES30.glGenBuffers(1, b, 0)
        vbo = b[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, GlUtil.floatBuffer(data), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    /** Call once before a batch of draw calls. */
    fun begin() {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 20, 0)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 20, 12)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        current = null
    }

    /**
     * @param widthM, heightM physical size, so the border and cursor are a constant size in metres.
     * @param border RGBA; alpha 0 = no border.
     * @param dim 0 = normal, 1 = fully greyed out (paused window).
     * @param cursor (u, v, on) gaze cursor in texture space, or null.
     */
    fun draw(
        mvp: FloatArray, texture: Int, widthM: Float, heightM: Float, border: FloatArray,
        dim: Float = 0f, cursor: FloatArray? = null,
    ) {
        val p = use(prog2d)
        setCommon(p, mvp, widthM, heightM, border, dim, cursor)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** Same as [draw] for a SurfaceTexture-backed texture; [texMatrix] from SurfaceTexture.getTransformMatrix. */
    fun drawExternal(
        mvp: FloatArray, texture: Int, texMatrix: FloatArray, widthM: Float, heightM: Float,
        border: FloatArray, dim: Float = 0f, cursor: FloatArray? = null,
    ) {
        val p = use(progOes)
        setCommon(p, mvp, widthM, heightM, border, dim, cursor)
        GLES30.glUniformMatrix4fv(p.uTexMatrix, 1, false, texMatrix, 0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    fun end() {
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
        current = null
    }

    private fun use(p: Prog): Prog {
        if (current !== p) {
            GLES30.glUseProgram(p.id)
            GLES30.glUniform1i(p.uTex, 0)
            current = p
        }
        return p
    }

    private fun setCommon(
        p: Prog, mvp: FloatArray, widthM: Float, heightM: Float, border: FloatArray, dim: Float, cursor: FloatArray?,
    ) {
        GLES30.glUniformMatrix4fv(p.uMvp, 1, false, mvp, 0)
        GLES30.glUniform4fv(p.uBorder, 1, border, 0)
        GLES30.glUniform2f(p.uSize, widthM, heightM)
        GLES30.glUniform1f(p.uDim, dim)
        GLES30.glUniform3fv(p.uCursor, 1, cursor ?: noCursor, 0)
    }

    private companion object {
        const val VS = """#version 300 es
uniform mat4 u_Mvp;
layout(location = 0) in vec3 a_Pos;
layout(location = 1) in vec2 a_Uv;
out vec2 v_Uv;
void main() { v_Uv = a_Uv; gl_Position = u_Mvp * vec4(a_Pos, 1.0); }
"""

        /** Shared post-processing: grey-out, cursor ring, border. Expects `vec4 c` and v_Uv. */
        const val FINISH = """
    float g = dot(c.rgb, vec3(0.299, 0.587, 0.114));
    c.rgb = mix(c.rgb, vec3(g * 0.45), u_Dim);
    if (u_Cursor.z > 0.5) {
        float r = length((v_Uv - u_Cursor.xy) * u_Size);              // metres from cursor
        float ring = (1.0 - smoothstep(0.007, 0.009, r)) * smoothstep(0.003, 0.005, r);
        c = mix(c, vec4(0.2, 0.85, 1.0, 1.0), ring);
    }
    vec2 d = min(v_Uv, 1.0 - v_Uv) * u_Size;                           // distance to nearest edge, metres
    float edge = step(min(d.x, d.y), 0.012);                           // 12 mm border
    o_Color = mix(c, vec4(u_Border.rgb, 1.0), edge * u_Border.a);
"""

        const val COMMON_UNIFORMS = """
uniform vec4 u_Border;
uniform vec2 u_Size;
uniform float u_Dim;
uniform vec3 u_Cursor;
in vec2 v_Uv;
out vec4 o_Color;
"""

        const val FS_2D = """#version 300 es
precision mediump float;
uniform sampler2D u_Tex;
$COMMON_UNIFORMS
void main() {
    vec4 c = texture(u_Tex, v_Uv);
$FINISH
}
"""

        const val FS_OES = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES u_Tex;
uniform mat4 u_TexMatrix;
$COMMON_UNIFORMS
void main() {
    // SurfaceTexture coords have v = 0 at the bottom; our quad has v = 0 at the top.
    vec2 st = (u_TexMatrix * vec4(v_Uv.x, 1.0 - v_Uv.y, 0.0, 1.0)).xy;
    vec4 c = vec4(texture(u_Tex, st).rgb, 1.0);
$FINISH
}
"""
    }
}
