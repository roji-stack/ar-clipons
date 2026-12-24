package io.github.rojistack.arclipons

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import io.github.rojistack.arclipons.apps.AppHost
import io.github.rojistack.arclipons.display.DisplayTarget
import io.github.rojistack.arclipons.display.GlassesOutput
import io.github.rojistack.arclipons.display.MonoGlassesTarget
import io.github.rojistack.arclipons.display.SbsStereoTarget
import io.github.rojistack.arclipons.gl.QuadRenderer
import io.github.rojistack.arclipons.gl.StereoTestPattern
import io.github.rojistack.arclipons.pose.HeadPose
import io.github.rojistack.arclipons.pose.PassthroughSource
import io.github.rojistack.arclipons.pose.PoseProvider
import io.github.rojistack.arclipons.windows.FrameStats
import io.github.rojistack.arclipons.windows.WindowManager
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Per-frame loop: pose -> window logic -> one draw pass per eye, on the glasses if connected, else the phone. */
class SceneRenderer(
    private val poseProvider: PoseProvider,
    initialTarget: DisplayTarget,
    private val displayRotation: () -> Int,
    appHost: AppHost,
) : GLSurfaceView.Renderer {

    /** What the phone screen shows while no glasses are connected. Only change on the GL thread (use queueEvent). */
    var target: DisplayTarget = initialTarget
    val stats = FrameStats()
    val windows = WindowManager(stats, appHost)
    private val quad = QuadRenderer()
    private var width = 1
    private var height = 1

    /** The glasses, when connected. Fed by GlassesController. */
    val glasses = GlassesOutput()
    /** Show the alignment picture on the glasses instead of the windows. GL thread. */
    var testPattern = false
        set(value) { field = value; if (!value) pattern.release() }
    private val glassesStereo = SbsStereoTarget()
    private val glassesMono = MonoGlassesTarget()
    private val pattern = StereoTestPattern()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        quad.create()
        glasses.onContextRecreated()
        pattern.onSurfaceCreated()
        poseProvider.onSurfaceCreated()
        windows.onSurfaceCreated()
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w; height = h
        poseProvider.onSurfaceChanged(displayRotation(), w, h)
    }

    /** GL thread: the display flipped 180 deg without a size change. */
    fun onDisplayRotated() = poseProvider.onSurfaceChanged(displayRotation(), width, height)

    override fun onDrawFrame(gl: GL10?) {
        val head = poseProvider.update()
        stats.tick(System.nanoTime())
        stats.poseStatus = poseProvider.status
        stats.x = head.x; stats.y = head.y; stats.z = head.z
        windows.update(head, System.currentTimeMillis())

        if (glasses.begin()) {
            // Glasses connected: they show the scene and the phone is a plain black touchpad.
            val t = if (glasses.isStereo) glassesStereo else glassesMono
            stats.mode = t.label
            drawScene(t, head, glasses.width, glasses.height, onGlasses = true)
            glasses.end()
            clear(width, height)
        } else {
            stats.mode = target.label
            drawScene(target, head, width, height, onGlasses = false)
        }
    }

    private fun clear(w: Int, h: Int) {
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
    }

    private fun drawScene(t: DisplayTarget, head: HeadPose, w: Int, h: Int, onGlasses: Boolean) {
        clear(w, h)
        val passthrough = poseProvider as? PassthroughSource
        val eyes = t.layout(head, w, h)
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        for ((i, eye) in eyes.withIndex()) {
            GLES30.glViewport(eye.x, eye.y, eye.width, eye.height)
            GLES30.glScissor(eye.x, eye.y, eye.width, eye.height)
            if (onGlasses && testPattern) {
                pattern.draw(eyes, i, glassesStereo.ipdM, glassesStereo.vFovDeg, quad)
                continue
            }
            if (t.showPassthrough) passthrough?.drawPassthrough()
            if (head.everTracked) windows.draw(eye, quad)
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }
}
