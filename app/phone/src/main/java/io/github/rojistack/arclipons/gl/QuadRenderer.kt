package io.github.rojistack.arclipons.gl

import android.opengl.GLES30

/** Draws a textured unit quad (-0.5..0.5 in X/Y, facing +Z) with an optional border. */
class QuadRenderer {
    private var program = 0
    private var vbo = 0
    private var uMvp = 0
    private var uTex = 0
    private var uBorder = 0
    private var uSize = 0

    fun create() {
        program = GlUtil.program(VS, FS)
        uMvp = GLES30.glGetUniformLocation(program, "u_Mvp")
        uTex = GLES30.glGetUniformLocation(program, "u_Tex")
        uBorder = GLES30.glGetUniformLocation(program, "u_Border")
        uSize = GLES30.glGetUniformLocation(program, "u_Size")
        // x, y, z, u, v. Bitmap row 0 is the top, so v = 0 at +Y.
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

    /** Call once before a batch of [draw] calls. */
    fun begin() {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(program)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 20, 0)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 20, 12)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glUniform1i(uTex, 0)
    }

    /**
     * @param widthM, heightM physical size, used to keep the border a constant width in metres.
     * @param border RGBA; alpha 0 = no border.
     */
    fun draw(mvp: FloatArray, texture: Int, widthM: Float, heightM: Float, border: FloatArray) {
        GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES30.glUniform4fv(uBorder, 1, border, 0)
        GLES30.glUniform2f(uSize, widthM, heightM)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    fun end() {
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private companion object {
        const val VS = """#version 300 es
uniform mat4 u_Mvp;
layout(location = 0) in vec3 a_Pos;
layout(location = 1) in vec2 a_Uv;
out vec2 v_Uv;
void main() { v_Uv = a_Uv; gl_Position = u_Mvp * vec4(a_Pos, 1.0); }
"""
        const val FS = """#version 300 es
precision mediump float;
uniform sampler2D u_Tex;
uniform vec4 u_Border;
uniform vec2 u_Size;
in vec2 v_Uv;
out vec4 o_Color;
void main() {
    vec4 c = texture(u_Tex, v_Uv);
    vec2 d = min(v_Uv, 1.0 - v_Uv) * u_Size;          // distance to nearest edge, metres
    float edge = step(min(d.x, d.y), 0.012);           // 12 mm border
    o_Color = mix(c, vec4(u_Border.rgb, 1.0), edge * u_Border.a);
}
"""
    }
}
