package io.github.rojistack.arclipons.gl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.GLES30
import android.opengl.GLUtils
import android.opengl.Matrix
import io.github.rojistack.arclipons.display.EyeView
import kotlin.math.tan

/**
 * Head-locked picture for checking the glasses. In 3D each eye must see only its own word (LEFT / RIGHT),
 * the cross and frame must fuse into one, and the discs must look nearer to farther from left to right.
 * GL thread only.
 */
class StereoTestPattern {
    private val textures = IntArray(3)   // left, right, 2D
    private val noBorder = FloatArray(4)
    private val mvp = FloatArray(16).also { Matrix.setIdentityM(it, 0); Matrix.scaleM(it, 0, 2f, 2f, 1f) }

    fun onSurfaceCreated() = textures.fill(0)

    fun draw(eyes: List<EyeView>, eyeIndex: Int, ipdM: Float, vFovDeg: Float, quad: QuadRenderer) {
        val slot = if (eyes.size == 2) eyeIndex else 2
        if (textures[slot] == 0) textures[slot] = upload(slot, ipdM, vFovDeg)
        quad.begin()
        quad.draw(mvp, textures[slot], 1f, 1f, noBorder)
        quad.end()
    }

    fun release() {
        GLES30.glDeleteTextures(textures.size, textures, 0)   // 0 entries are ignored
        textures.fill(0)
    }

    private fun upload(slot: Int, ipdM: Float, vFovDeg: Float): Int {
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        render(Canvas(bitmap), slot, ipdM, vFovDeg)
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        bitmap.recycle()
        return t[0]
    }

    private fun render(c: Canvas, slot: Int, ipdM: Float, vFovDeg: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(Color.BLACK)
        p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = Color.WHITE
        c.drawRect(20f, 20f, W - 20f, H - 20f, p)
        c.drawLine(W / 2f - 120f, H / 2f, W / 2f + 120f, H / 2f, p)
        c.drawLine(W / 2f, H / 2f - 120f, W / 2f, H / 2f + 120f, p)
        c.drawCircle(W / 2f, H / 2f, 70f, p)

        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.textSize = 130f
        when (slot) {
            0 -> { p.color = Color.rgb(255, 90, 80); c.drawText("LEFT", W * 0.25f, 260f, p) }
            1 -> { p.color = Color.rgb(80, 180, 255); c.drawText("RIGHT", W * 0.75f, 260f, p) }
            else -> c.drawText("2D: same picture in both eyes", W / 2f, 260f, p.apply { color = Color.WHITE; textSize = 90f })
        }

        // An object straight ahead at distance d sits ipd/2/d off-centre in each eye, towards the nose.
        val focalPx = H / 2f / tan(Math.toRadians(vFovDeg / 2.0)).toFloat()
        val towardsNose = when (slot) { 0 -> 1f; 1 -> -1f; else -> 0f }
        for ((i, metres) in floatArrayOf(1f, 2f, 5f).withIndex()) {
            val x = W * (0.25f + 0.25f * i) + towardsNose * ipdM / 2f / metres * focalPx
            val y = H * 0.78f
            p.color = Color.rgb(70, 200, 120)
            c.drawCircle(x, y, 85f, p)
            p.color = Color.BLACK; p.textSize = 64f
            c.drawText("${metres.toInt()} m", x, y + 22f, p)
        }
    }

    private companion object {
        const val W = 1920
        const val H = 1080
    }
}
