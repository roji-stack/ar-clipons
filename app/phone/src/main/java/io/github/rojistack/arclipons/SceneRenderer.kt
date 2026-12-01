package io.github.rojistack.arclipons

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import io.github.rojistack.arclipons.apps.AppHost
import io.github.rojistack.arclipons.display.DisplayTarget
import io.github.rojistack.arclipons.gl.QuadRenderer
import io.github.rojistack.arclipons.pose.PassthroughSource
import io.github.rojistack.arclipons.pose.PoseProvider
import io.github.rojistack.arclipons.windows.FrameStats
import io.github.rojistack.arclipons.windows.WindowManager
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Per-frame loop: pose -> window logic -> one draw pass per eye of the current [DisplayTarget]. */
class SceneRenderer(
    private val poseProvider: PoseProvider,
    initialTarget: DisplayTarget,
    private val displayRotation: () -> Int,
    appHost: AppHost,
) : GLSurfaceView.Renderer {

    /** Only change on the GL thread (use queueEvent). */
    var target: DisplayTarget = initialTarget
    val stats = FrameStats()
    val windows = WindowManager(stats, appHost)
    private val quad = QuadRenderer()
    private var width = 1
    private var height = 1

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        quad.create()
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
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val head = poseProvider.update()
        stats.tick(System.nanoTime())
        stats.poseStatus = poseProvider.status
        stats.mode = target.label
        stats.x = head.x; stats.y = head.y; stats.z = head.z
        windows.update(head, System.currentTimeMillis())

        val passthrough = poseProvider as? PassthroughSource
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        for (eye in target.layout(head, width, height)) {
            GLES30.glViewport(eye.x, eye.y, eye.width, eye.height)
            GLES30.glScissor(eye.x, eye.y, eye.width, eye.height)
            if (target.showPassthrough) passthrough?.drawPassthrough()
            if (head.everTracked) windows.draw(eye, quad)
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
    }
}
