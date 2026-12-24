package io.github.rojistack.arclipons.display

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.util.Log
import android.view.Surface

/**
 * Second EGL window surface (the glasses) driven by the GLSurfaceView's own thread and context, so every
 * texture, including the live app windows, is usable on both screens without context sharing.
 *
 * GL thread only, except the @Volatile fields, which the UI may read.
 */
class GlassesOutput {
    private var surface: Surface? = null
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY

    private var phoneDraw: EGLSurface = EGL14.EGL_NO_SURFACE
    private var phoneRead: EGLSurface = EGL14.EGL_NO_SURFACE
    private var phoneUnthrottled = false

    @Volatile var width = 0
        private set
    @Volatile var height = 0
        private set

    /** Full SBS output is 32:9 (3840x1080). Anything near 16:9 is a normal 2D picture. */
    val isStereo get() = height > 0 && width.toFloat() / height > 3f

    /** New or resized output surface, or null when it is going away. */
    fun setSurface(s: Surface?, w: Int, h: Int) {
        destroyEglSurface()
        surface = s; width = w; height = h
    }

    /** The GL context was recreated, which may have terminated the EGL display: rebuild on the next frame. */
    fun onContextRecreated() {
        destroyEglSurface()
        phoneUnthrottled = false
    }

    /** Makes the glasses the current render target. Returns false (phone still current) if there are none. */
    fun begin(): Boolean {
        val s = surface
        if (s == null) { throttlePhone(); return false }
        if (eglSurface == EGL14.EGL_NO_SURFACE && !createEglSurface(s)) {
            surface = null   // wait for the next setSurface instead of failing every frame
            throttlePhone()
            return false
        }
        phoneDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        phoneRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, EGL14.eglGetCurrentContext())) {
            Log.w(TAG, "eglMakeCurrent(glasses) failed: ${error()}")
            destroyEglSurface()
            return false
        }
        return true
    }

    /** Shows the frame on the glasses and makes the phone current again. */
    fun end() {
        val context = EGL14.eglGetCurrentContext()
        val swapped = EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        if (!swapped) Log.w(TAG, "eglSwapBuffers(glasses) failed: ${error()}")
        EGL14.eglMakeCurrent(eglDisplay, phoneDraw, phoneRead, context)
        if (!swapped) destroyEglSurface()
        // The glasses' vsync paces the loop. Waiting for the phone's as well would cost frames.
        // Set every frame: the phone surface (and its interval) is recreated after a pause.
        EGL14.eglSwapInterval(eglDisplay, 0)
        phoneUnthrottled = true
    }

    private fun throttlePhone() {
        if (!phoneUnthrottled) return
        EGL14.eglSwapInterval(EGL14.eglGetCurrentDisplay(), 1)
        phoneUnthrottled = false
    }

    private fun createEglSurface(s: Surface): Boolean {
        if (!s.isValid) return false
        eglDisplay = EGL14.eglGetCurrentDisplay()
        // Same config as the current context, so the two are guaranteed to be compatible.
        val id = IntArray(1)
        EGL14.eglQueryContext(eglDisplay, EGL14.eglGetCurrentContext(), EGL14.EGL_CONFIG_ID, id, 0)
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        EGL14.eglChooseConfig(
            eglDisplay, intArrayOf(EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_NONE), 0, configs, 0, 1, count, 0)
        val config = configs[0]
        if (count[0] == 0 || config == null) { Log.e(TAG, "no EGL config ${id[0]}"); return false }
        val created = try {
            EGL14.eglCreateWindowSurface(eglDisplay, config, s, intArrayOf(EGL14.EGL_NONE), 0)
        } catch (e: IllegalArgumentException) {
            null
        }
        if (created == null || created == EGL14.EGL_NO_SURFACE) {
            Log.e(TAG, "eglCreateWindowSurface failed: ${error()}")
            return false
        }
        eglSurface = created
        Log.i(TAG, "glasses surface ${width}x$height")
        return true
    }

    private fun destroyEglSurface() {
        if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    private fun error() = "0x" + Integer.toHexString(EGL14.eglGetError())

    private companion object { const val TAG = "GlassesOutput" }
}
