package io.github.rojistack.arclipons.windows

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.Surface
import io.github.rojistack.arclipons.apps.AppHost
import java.util.concurrent.atomic.AtomicBoolean

/** A flat panel pinned in world space. All methods run on the GL thread. */
sealed class VirtualWindow(val widthM: Float, val heightM: Float) {
    /** Rigid transform window -> world. Window faces +Z (towards the viewer). */
    val pose = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    var texture = 0

    /** Inside the view cone this frame. Out-of-view windows are not drawn or updated. */
    var inView = true
    var lastInViewMs = 0L
    /** Last time this window was gazed at, grabbed or touched. */
    var lastFocusMs = 0L

    abstract val title: String

    /** GL context was (re)created: every texture is gone. */
    open fun onGlContextLost() { texture = 0 }

    abstract fun release()
}

/** Window whose content is drawn with Android Canvas (clock, status, notes). */
class CanvasWindow(val content: WindowContent) : VirtualWindow(0.72f, 0.45f) {
    override val title get() = content.title
    private val bitmap: Bitmap = Bitmap.createBitmap(TEX_W, TEX_H, Bitmap.Config.ARGB_8888)
    private var uploaded = false

    override fun onGlContextLost() { super.onGlContextLost(); uploaded = false }

    /** Redraw the bitmap when the content asks for it. Skipped while out of view. */
    fun update(nowMs: Long, paint: Paint) {
        if (!inView) return
        if (!content.needsRedraw(nowMs) && uploaded) return
        content.render(Canvas(bitmap), paint)
        if (texture == 0) {
            val t = IntArray(1)
            GLES30.glGenTextures(1, t, 0)
            texture = t[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        } else {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        }
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        uploaded = true
    }

    override fun release() {
        if (texture != 0) GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        texture = 0
        bitmap.recycle()
    }

    companion object {
        const val TEX_W = 1024
        const val TEX_H = 640
    }
}

/**
 * A real Android app running on its own virtual display (owned by AppHostService). The display renders
 * into our SurfaceTexture, which is sampled as an external texture on the quad.
 *
 * Live vs paused: pausing detaches the display's surface. The display then reports OFF, Android puts the
 * app on it to sleep (onPause/onStop), and nothing is rendered or composited for it. The last frame stays
 * in the texture and is drawn greyed out.
 */
class AppWindow(val component: String, override val title: String, private val host: AppHost) :
    VirtualWindow(WIDTH_M, WIDTH_M * PX_H / PX_W) {

    val texMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private val frameReady = AtomicBoolean(false)

    /** Virtual display id, -1 until AppHostService has created it. Written by the AppHost worker. */
    @Volatile var displayId = -1
        private set
    @Volatile private var closed = false

    /** Whether the display currently has our surface attached. */
    var live = true
        private set
    /** At least one frame has arrived (until then we draw a placeholder). */
    var hasFrame = false
        private set
    /** Animated grey-out level, 0..1. */
    var dim = 0f

    /** Create the GL texture + SurfaceTexture if needed. First call also creates the display and launches the app. */
    fun ensureGl() {
        if (texture != 0) return
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        texture = t[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(texture).apply {
            setDefaultBufferSize(PX_W, PX_H)
            setOnFrameAvailableListener { frameReady.set(true) }
        }
        val oldSurface = surface
        val oldSt = surfaceTexture
        surfaceTexture = st
        val s = Surface(st)
        surface = s
        hasFrame = false

        if (oldSurface == null) {
            host.createApp(s, component, PX_W, PX_H, DPI) { id ->
                if (closed) host.release(id) else displayId = id
            }
        } else {
            // GL context was recreated: point the existing display at the new surface.
            if (displayId >= 0 && live) host.setSurface(displayId, s)
            oldSurface.release()
            oldSt?.release()
        }
    }

    /** Attach or detach the display's surface. */
    fun setLive(want: Boolean) {
        if (want == live || displayId < 0) return
        live = want
        host.setSurface(displayId, if (want) surface else null)
    }

    /** Latch the newest frame into the texture, if one arrived. */
    fun latch() {
        val st = surfaceTexture ?: return
        if (!frameReady.getAndSet(false)) return
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        hasFrame = true
    }

    override fun release() {
        closed = true
        if (displayId >= 0) host.release(displayId)
        surface?.release(); surface = null
        surfaceTexture?.release(); surfaceTexture = null
        if (texture != 0) GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
        texture = 0
    }

    companion object {
        // Virtual display: 1280x800 @ 200 dpi = 1024x640 dp, i.e. tablet layouts in most apps.
        // At 0.96 m wide and 1.5 m away this is ~35 deg wide, ~1700 px on a 1080p-per-eye birdbath,
        // so the panel is slightly oversampled on the glasses. Raise PX_W/PX_H if text looks soft.
        const val PX_W = 1280
        const val PX_H = 800
        const val DPI = 200
        const val WIDTH_M = 0.96f
    }
}
