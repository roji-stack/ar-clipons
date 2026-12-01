package io.github.rojistack.arclipons.windows

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.opengl.GLES30
import android.opengl.GLUtils
import android.opengl.Matrix
import io.github.rojistack.arclipons.display.EyeView
import io.github.rojistack.arclipons.gl.QuadRenderer
import io.github.rojistack.arclipons.pose.HeadPose
import kotlin.math.sqrt

/** A flat panel pinned in world space. */
class VirtualWindow(val content: WindowContent, val widthM: Float, val heightM: Float) {
    /** Rigid transform window -> world. Window faces +Z (towards the viewer). */
    val pose = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    var texture = 0
    val bitmap: Bitmap = Bitmap.createBitmap(TEX_W, TEX_H, Bitmap.Config.ARGB_8888)
    var uploaded = false

    companion object {
        const val TEX_W = 1024
        const val TEX_H = 640
    }
}

/**
 * Owns the windows and the gaze/grab interaction. Every method runs on the GL thread
 * (UI events are forwarded with GLSurfaceView.queueEvent).
 *
 * Interaction (phone touchscreen as touchpad):
 *  - Gaze: the window under the centre of your view is highlighted.
 *  - Tap with nothing highlighted: spawn a new window 1.5 m ahead.
 *  - Press and hold on a highlighted window: it follows your head; drag up/down to push/pull.
 *  - Double tap a highlighted window: close it.
 */
class WindowManager(private val stats: FrameStats) {
    val windows = mutableListOf<VirtualWindow>()
    var gazed: VirtualWindow? = null
        private set
    private var grabbed: VirtualWindow? = null
    private val headFromWindow = FloatArray(16)
    private var head: HeadPose? = null
    private var spawnCount = 0

    private val canvasPaint = Paint()
    private val tmpA = FloatArray(16)
    private val tmpB = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val vec = FloatArray(4)
    private val vec2 = FloatArray(4)
    private val fwd = FloatArray(3)

    private val borderIdle = floatArrayOf(0.35f, 0.4f, 0.5f, 1f)
    private val borderGaze = floatArrayOf(0.2f, 0.85f, 1f, 1f)
    private val borderGrab = floatArrayOf(1f, 0.6f, 0.1f, 1f)

    /** GL context was (re)created: all textures are gone. */
    fun onSurfaceCreated() {
        for (w in windows) { w.texture = 0; w.uploaded = false }
    }

    fun update(h: HeadPose, nowMs: Long) {
        head = h
        if (!h.everTracked) return
        if (windows.isEmpty() && spawnCount == 0) spawn()  // first window appears once tracking starts

        grabbed?.let { w ->
            Matrix.multiplyMM(w.pose, 0, h.headToWorld, 0, headFromWindow, 0)
            levelFacingHead(w.pose, h)
        }
        gazed = grabbed ?: pick(h)

        for (w in windows) {
            val dirty = w.content.needsRedraw(nowMs)
            if (dirty || !w.uploaded) upload(w)
        }
        stats.windowCount = windows.size
    }

    fun draw(eye: EyeView, quad: QuadRenderer) {
        val h = head ?: return
        // Back to front for blending.
        val sorted = windows.sortedByDescending { dist2(it.pose, h) }
        Matrix.multiplyMM(tmpB, 0, eye.projection, 0, eye.view, 0)
        quad.begin()
        for (w in sorted) {
            if (w.texture == 0) continue
            Matrix.scaleM(model, 0, w.pose, 0, w.widthM, w.heightM, 1f)
            Matrix.multiplyMM(mvp, 0, tmpB, 0, model, 0)
            val border = when {
                w === grabbed -> borderGrab
                w === gazed -> borderGaze
                else -> borderIdle
            }
            quad.draw(mvp, w.texture, w.widthM, w.heightM, border)
        }
        quad.end()
    }

    // ---- input (queued from UI thread) ----

    fun onTap() { if (gazed == null) spawn() }

    fun onDoubleTap() {
        val w = gazed ?: return
        if (grabbed === w) grabbed = null
        windows.remove(w)
        if (w.texture != 0) GLES30.glDeleteTextures(1, intArrayOf(w.texture), 0)
        w.bitmap.recycle()
        gazed = null
    }

    fun onPress() {
        val h = head ?: return
        val w = gazed ?: return
        grabbed = w
        Matrix.invertM(tmpA, 0, h.headToWorld, 0)
        Matrix.multiplyMM(headFromWindow, 0, tmpA, 0, w.pose, 0)
    }

    /** Scale the grabbed window's distance from the head. factor > 1 pushes it away. */
    fun onPushPull(factor: Float) {
        if (grabbed == null) return
        val d = sqrt(headFromWindow[12].sq() + headFromWindow[13].sq() + headFromWindow[14].sq())
        val newD = (d * factor).coerceIn(MIN_DIST, MAX_DIST)
        if (d < 1e-4f) return
        val k = newD / d
        headFromWindow[12] *= k; headFromWindow[13] *= k; headFromWindow[14] *= k
    }

    fun onRelease() { grabbed = null }

    // ---- internals ----

    private fun spawn() {
        val h = head ?: return
        val content = when (spawnCount % 3) {
            0 -> StatusContent(stats)
            1 -> ClockContent()
            else -> NoteContent(
                "Stage 0",
                "Tap empty space: new window\nHold on a window: carry it\n" +
                    "  ...drag up/down: push / pull\nDouble tap a window: close\n" +
                    "Mode button: mono AR / SBS stereo"
            )
        }
        spawnCount++
        val w = VirtualWindow(content, 0.72f, 0.45f)
        h.forward(fwd)
        Matrix.setIdentityM(w.pose, 0)
        w.pose[12] = h.x + fwd[0] * SPAWN_DIST
        w.pose[13] = h.y + fwd[1] * SPAWN_DIST
        w.pose[14] = h.z + fwd[2] * SPAWN_DIST
        levelFacingHead(w.pose, h)
        windows.add(w)
    }

    /** Keep the window upright (yaw only) and turned towards the head. */
    private fun levelFacingHead(m: FloatArray, h: HeadPose) {
        var zx = h.x - m[12]
        var zz = h.z - m[14]
        val len = sqrt(zx * zx + zz * zz)
        if (len < 1e-3f) return
        zx /= len; zz /= len
        // x = up × z
        m[0] = zz; m[1] = 0f; m[2] = -zx; m[3] = 0f
        m[4] = 0f; m[5] = 1f; m[6] = 0f; m[7] = 0f
        m[8] = zx; m[9] = 0f; m[10] = zz; m[11] = 0f
        m[15] = 1f
    }

    /** Nearest window hit by the ray straight out of the head. */
    private fun pick(h: HeadPose): VirtualWindow? {
        h.forward(fwd)
        var best: VirtualWindow? = null
        var bestT = Float.MAX_VALUE
        for (w in windows) {
            Matrix.invertM(tmpA, 0, w.pose, 0)
            vec[0] = h.x; vec[1] = h.y; vec[2] = h.z; vec[3] = 1f
            Matrix.multiplyMV(vec2, 0, tmpA, 0, vec, 0)
            val ox = vec2[0]; val oy = vec2[1]; val oz = vec2[2]
            vec[0] = fwd[0]; vec[1] = fwd[1]; vec[2] = fwd[2]; vec[3] = 0f
            Matrix.multiplyMV(vec2, 0, tmpA, 0, vec, 0)
            val dz = vec2[2]
            if (kotlin.math.abs(dz) < 1e-5f) continue
            val t = -oz / dz
            if (t <= 0f || t >= bestT) continue
            val px = ox + t * vec2[0]
            val py = oy + t * vec2[1]
            if (kotlin.math.abs(px) <= w.widthM / 2 && kotlin.math.abs(py) <= w.heightM / 2) {
                best = w; bestT = t
            }
        }
        return best
    }

    private fun upload(w: VirtualWindow) {
        w.content.render(Canvas(w.bitmap), canvasPaint)
        if (w.texture == 0) {
            val t = IntArray(1)
            GLES30.glGenTextures(1, t, 0)
            w.texture = t[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, w.texture)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        } else {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, w.texture)
        }
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, w.bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        w.uploaded = true
    }

    private fun dist2(m: FloatArray, h: HeadPose) =
        (m[12] - h.x).sq() + (m[13] - h.y).sq() + (m[14] - h.z).sq()

    private fun Float.sq() = this * this

    private companion object {
        const val SPAWN_DIST = 1.5f
        const val MIN_DIST = 0.4f
        const val MAX_DIST = 6f
    }
}
