package io.github.rojistack.arclipons.windows

import android.graphics.Paint
import android.opengl.Matrix
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import io.github.rojistack.arclipons.apps.AppHost
import io.github.rojistack.arclipons.display.EyeView
import io.github.rojistack.arclipons.gl.QuadRenderer
import io.github.rojistack.arclipons.pose.HeadPose
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Owns the windows, the gaze/touch interaction and the render budget. Every method runs on the GL
 * thread (UI events are forwarded with GLSurfaceView.queueEvent).
 *
 * Interaction (phone touchscreen as touchpad; the gaze ray from the centre of view is the pointer):
 *  - Tap empty space: new info window. Tap an app window: click where the cursor ring is.
 *  - Drag on an app window: scroll / swipe inside the app.
 *  - Press and hold any window: it follows your head; drag up/down to push/pull.
 *  - Double tap an info window: close it. (Double tap on an app window is passed to the app.)
 *  - Two-finger tap, or the Back button: Android Back in the gazed app.
 *
 * Render budget ("only pay for what you look at"):
 *  - Windows outside the view cone are neither drawn nor updated.
 *  - App windows out of view for [OUT_OF_VIEW_PAUSE_MS], or not looked at for [IDLE_PAUSE_MS], are
 *    paused: their virtual display is switched off, so the app stops rendering. They show their last
 *    frame greyed out and resume as soon as you look at them again.
 */
class WindowManager(private val stats: FrameStats, private val host: AppHost) {
    val windows = mutableListOf<VirtualWindow>()
    var gazed: VirtualWindow? = null
        private set
    private var grabbed: VirtualWindow? = null
    private val headFromWindow = FloatArray(16)
    private var head: HeadPose? = null
    private var spawnCount = 0
    private var appsSuspended = false

    /** Where the gaze ray hits [gazed], in texture space (0..1, v down). */
    private var gazeU = 0.5f
    private var gazeV = 0.5f

    private val canvasPaint = Paint()
    private val tmpA = FloatArray(16)
    private val tmpB = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val vec = FloatArray(4)
    private val vec2 = FloatArray(4)
    private val fwd = FloatArray(3)
    private val cursor = FloatArray(3)

    private val borderIdle = floatArrayOf(0.35f, 0.4f, 0.5f, 1f)
    private val borderGaze = floatArrayOf(0.2f, 0.85f, 1f, 1f)
    private val borderGrab = floatArrayOf(1f, 0.6f, 0.1f, 1f)
    private val borderPaused = floatArrayOf(0.25f, 0.25f, 0.28f, 1f)

    fun onSurfaceCreated() {
        for (w in windows) w.onGlContextLost()
    }

    fun update(h: HeadPose, nowMs: Long) {
        head = h
        if (!h.everTracked) return
        if (windows.isEmpty() && spawnCount == 0) spawnInfo()  // first window appears once tracking starts

        checkLongPress()
        grabbed?.let { w ->
            Matrix.multiplyMM(w.pose, 0, h.headToWorld, 0, headFromWindow, 0)
            levelFacingHead(w.pose, h)
        }
        gazed = grabbed ?: pick(h)
        gazed?.lastFocusMs = nowMs
        touchTarget?.lastFocusMs = nowMs

        var live = 0
        var paused = 0
        for (w in windows) {
            w.inView = inView(w, h)
            if (w.inView) w.lastInViewMs = nowMs
            when (w) {
                is CanvasWindow -> w.update(nowMs, canvasPaint)
                is AppWindow -> {
                    w.ensureGl()
                    val wantLive = !appsSuspended &&
                        nowMs - w.lastInViewMs < OUT_OF_VIEW_PAUSE_MS &&
                        nowMs - w.lastFocusMs < IDLE_PAUSE_MS
                    w.setLive(wantLive)
                    if (w.live) w.latch()
                    val targetDim = if (w.live) 0f else 1f
                    w.dim += (targetDim - w.dim) * 0.15f
                    if (w.live) live++ else paused++
                }
            }
        }
        stats.windowCount = windows.size
        stats.appsLive = live
        stats.appsPaused = paused
    }

    fun draw(eye: EyeView, quad: QuadRenderer) {
        val h = head ?: return
        // Back to front for blending. Out-of-view windows are skipped entirely.
        val sorted = windows.filter { it.inView && it.texture != 0 }.sortedByDescending { dist2(it.pose, h) }
        Matrix.multiplyMM(tmpB, 0, eye.projection, 0, eye.view, 0)
        quad.begin()
        for (w in sorted) {
            Matrix.scaleM(model, 0, w.pose, 0, w.widthM, w.heightM, 1f)
            Matrix.multiplyMM(mvp, 0, tmpB, 0, model, 0)
            when (w) {
                is CanvasWindow -> quad.draw(mvp, w.texture, w.widthM, w.heightM, border(w))
                is AppWindow -> {
                    val showCursor = w === gazed && w !== grabbed && w.live
                    cursor[0] = if (touchTarget === w) anchorX / AppWindow.PX_W else gazeU
                    cursor[1] = if (touchTarget === w) anchorY / AppWindow.PX_H else gazeV
                    cursor[2] = if (showCursor) 1f else 0f
                    quad.drawExternal(mvp, w.texture, w.texMatrix, w.widthM, w.heightM, border(w), w.dim, cursor)
                }
            }
        }
        quad.end()
    }

    private fun border(w: VirtualWindow) = when {
        w === grabbed -> borderGrab
        w === gazed -> borderGaze
        w is AppWindow && !w.live -> borderPaused
        else -> borderIdle
    }

    // ---- commands (queued from UI thread) ----

    fun spawnApp(component: String, label: String) {
        val h = head ?: return
        val w = AppWindow(component, label, host)
        placeAhead(w, h)
        w.lastFocusMs = System.currentTimeMillis()
        w.lastInViewMs = w.lastFocusMs
        windows.add(w)
        w.ensureGl()
    }

    fun closeGazed() { gazed?.let { close(it) } }

    fun backInGazed() {
        val w = gazed as? AppWindow ?: return
        if (w.displayId >= 0) host.key(w.displayId, KeyEvent.KEYCODE_BACK)
    }

    /** Activity paused/resumed. AppHost already switched the displays; this keeps our state in step. */
    fun setAppsSuspended(suspended: Boolean) { appsSuspended = suspended }

    // ---- touch (queued from UI thread; times are MotionEvent.eventTime, uptime ms) ----

    private var touchDown = false
    private var touchTarget: VirtualWindow? = null
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downMs = 0L
    private var moved = false
    private var scrolling = false
    private var anchorX = 0f   // app-display pixels where the touch landed
    private var anchorY = 0f
    private var lastTapMs = 0L
    private var lastTapTarget: VirtualWindow? = null

    fun onTouchDown(x: Float, y: Float, t: Long) {
        touchDown = true
        touchTarget = gazed
        downX = x; downY = y; lastX = x; lastY = y; downMs = t
        moved = false; scrolling = false
        anchorX = gazeU * AppWindow.PX_W
        anchorY = gazeV * AppWindow.PX_H
    }

    fun onTouchMove(x: Float, y: Float, t: Long) {
        if (!touchDown) return
        val dx = x - downX
        val dy = y - downY
        if (!moved && dx * dx + dy * dy > TOUCH_SLOP_PX * TOUCH_SLOP_PX) moved = true
        val app = touchTarget as? AppWindow
        when {
            grabbed != null -> pushPull(exp(-(y - lastY) * PUSH_PULL_PER_PX))   // swipe up = push away
            moved && app != null && app.displayId >= 0 -> {
                if (!scrolling) {
                    scrolling = true
                    host.motion(app.displayId, MotionEvent.ACTION_DOWN, anchorX, anchorY, downMs)
                }
                host.motion(app.displayId, MotionEvent.ACTION_MOVE, anchorX + dx * SCROLL_GAIN, anchorY + dy * SCROLL_GAIN, downMs)
            }
        }
        lastX = x; lastY = y
    }

    /** @param cancel true when a second finger landed or the gesture was cancelled: no tap. */
    fun onTouchUp(t: Long, cancel: Boolean) {
        if (!touchDown) return
        touchDown = false
        val target = touchTarget
        touchTarget = null
        val app = target as? AppWindow
        when {
            grabbed != null -> grabbed = null
            scrolling && app != null -> {
                val action = if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP
                host.motion(app.displayId, action,
                    anchorX + (lastX - downX) * SCROLL_GAIN, anchorY + (lastY - downY) * SCROLL_GAIN, downMs)
            }
            cancel || moved -> {}
            else -> tap(target, t)
        }
    }

    private fun tap(target: VirtualWindow?, t: Long) {
        when (target) {
            null -> spawnInfo()
            // A tap on a greyed-out window only wakes it; the app is still resuming and would drop the click.
            is AppWindow -> if (target.displayId >= 0 && target.live && target.dim < 0.3f) {
                host.motion(target.displayId, MotionEvent.ACTION_DOWN, anchorX, anchorY, t)
                host.motion(target.displayId, MotionEvent.ACTION_UP, anchorX, anchorY, t)
            }
            is CanvasWindow -> {
                if (lastTapTarget === target && t - lastTapMs < DOUBLE_TAP_MS) {
                    close(target); lastTapTarget = null
                } else {
                    lastTapTarget = target; lastTapMs = t
                }
            }
        }
    }

    private fun checkLongPress() {
        val target = touchTarget ?: return
        if (!touchDown || moved || grabbed != null) return
        if (SystemClock.uptimeMillis() - downMs < LONG_PRESS_MS) return
        val h = head ?: return
        grabbed = target
        Matrix.invertM(tmpA, 0, h.headToWorld, 0)
        Matrix.multiplyMM(headFromWindow, 0, tmpA, 0, target.pose, 0)
    }

    /** Scale the grabbed window's distance from the head. factor > 1 pushes it away. */
    private fun pushPull(factor: Float) {
        val d = sqrt(headFromWindow[12].sq() + headFromWindow[13].sq() + headFromWindow[14].sq())
        if (d < 1e-4f) return
        val k = (d * factor).coerceIn(MIN_DIST, MAX_DIST) / d
        headFromWindow[12] *= k; headFromWindow[13] *= k; headFromWindow[14] *= k
    }

    // ---- internals ----

    private fun close(w: VirtualWindow) {
        if (grabbed === w) grabbed = null
        if (touchTarget === w) { touchTarget = null; touchDown = false }
        windows.remove(w)
        w.release()
        if (gazed === w) gazed = null
    }

    private fun spawnInfo() {
        val h = head ?: return
        val content = when (spawnCount % 3) {
            0 -> StatusContent(stats)
            1 -> ClockContent()
            else -> NoteContent(
                "Controls",
                "+ App: open a real app (needs Shizuku)\nTap: click at the cursor ring\n" +
                    "Drag: scroll    Two-finger tap: Back\nHold: carry window, drag = push/pull\n" +
                    "Tap empty space: new info window"
            )
        }
        spawnCount++
        val w = CanvasWindow(content)
        placeAhead(w, h)
        w.lastInViewMs = System.currentTimeMillis()
        windows.add(w)
    }

    private fun placeAhead(w: VirtualWindow, h: HeadPose) {
        h.forward(fwd)
        Matrix.setIdentityM(w.pose, 0)
        w.pose[12] = h.x + fwd[0] * SPAWN_DIST
        w.pose[13] = h.y + fwd[1] * SPAWN_DIST
        w.pose[14] = h.z + fwd[2] * SPAWN_DIST
        levelFacingHead(w.pose, h)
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

    /** Conservative cone test: is any part of the window within [VIEW_HALF_ANGLE] of the gaze direction? */
    private fun inView(w: VirtualWindow, h: HeadPose): Boolean {
        h.forward(fwd)
        val dx = w.pose[12] - h.x
        val dy = w.pose[13] - h.y
        val dz = w.pose[14] - h.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        if (dist < 1e-3f) return true
        val angle = acos(((dx * fwd[0] + dy * fwd[1] + dz * fwd[2]) / dist).coerceIn(-1f, 1f))
        val radius = atan(0.5f * hypot(w.widthM, w.heightM) / dist)
        return angle < VIEW_HALF_ANGLE + radius
    }

    /** Nearest window hit by the ray straight out of the head; also sets [gazeU]/[gazeV]. */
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
            if (abs(dz) < 1e-5f) continue
            val t = -oz / dz
            if (t <= 0f || t >= bestT) continue
            val px = ox + t * vec2[0]
            val py = oy + t * vec2[1]
            if (abs(px) <= w.widthM / 2 && abs(py) <= w.heightM / 2) {
                best = w; bestT = t
                gazeU = px / w.widthM + 0.5f
                gazeV = 0.5f - py / w.heightM
            }
        }
        return best
    }

    private fun dist2(m: FloatArray, h: HeadPose) =
        (m[12] - h.x).sq() + (m[13] - h.y).sq() + (m[14] - h.z).sq()

    private fun Float.sq() = this * this

    private companion object {
        const val SPAWN_DIST = 1.5f
        const val MIN_DIST = 0.4f
        const val MAX_DIST = 6f

        /** Half-angle of the visibility cone. Wider than any target's FOV (phone ~35 deg, birdbath ~23 deg). */
        const val VIEW_HALF_ANGLE = 0.785f // 45 deg
        /** Pause an app this long after it leaves view (hysteresis against head jitter at the edge). */
        const val OUT_OF_VIEW_PAUSE_MS = 1_500L
        /** Pause an app that is in view but hasn't been looked at for this long. */
        const val IDLE_PAUSE_MS = 30_000L

        const val TOUCH_SLOP_PX = 24f
        const val LONG_PRESS_MS = 450L
        const val DOUBLE_TAP_MS = 300L
        const val PUSH_PULL_PER_PX = 0.003f
        /** Phone-screen px -> app-display px while dragging. */
        const val SCROLL_GAIN = 1.0f
    }
}
