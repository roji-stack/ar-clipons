package io.github.rojistack.arclipons.display

import android.app.Activity
import android.app.Presentation
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.util.Log
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowInsets
import android.view.WindowManager
import io.github.rojistack.arclipons.apps.AppHost
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Finds the glasses on USB-C, puts a full-screen [Presentation] on them and hands its surface to
 * [GlassesOutput]. UI thread only.
 *
 * In 3D mode the glasses offer 3840x1080, but Android defaults to 640x480, which they show as black. So we
 * ask for the SBS mode through the window first, and through the shell (Shizuku) if that is ignored.
 * Switching the glasses between 2D and 3D reconnects them as a new display, which lands back here.
 */
class GlassesController(
    private val activity: Activity,
    private val output: GlassesOutput,
    private val ui: Handler,
    private val appHost: AppHost,
    private val runOnGl: (Runnable) -> Unit,
    private val onChanged: () -> Unit,
) {
    /** Short state for the phone screen, or null when no glasses are connected. */
    var status: String? = null
        private set
    val connected get() = presentation != null

    private val displays = activity.getSystemService(DisplayManager::class.java)
    private var presentation: GlassesPresentation? = null
    private var started = false

    private var displayId = Display.INVALID_DISPLAY
    private var showAttempts = 0
    private var modeStep = ModeStep.WINDOW

    private enum class ModeStep { WINDOW, SHELL, GAVE_UP }

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = reconcile()
        override fun onDisplayRemoved(id: Int) = reconcile()
        override fun onDisplayChanged(id: Int) { if (id == displayId) reconcile() }
    }
    private val reconcileLater = Runnable { reconcile() }
    private val modeTimeout = Runnable { escalateMode() }

    fun start() {
        started = true
        displays.registerDisplayListener(listener, ui)
        reconcile()
    }

    fun stop() {
        started = false
        displays.unregisterDisplayListener(listener)
        ui.removeCallbacks(reconcileLater)
        hide()
        setStatus(null)
    }

    private fun reconcile() {
        if (!started) return
        val target = findGlasses()
        if (target == null) {
            hide()
            setStatus(null)
            return
        }
        if (target.displayId != displayId) {
            hide()
            displayId = target.displayId
            showAttempts = 0
            modeStep = ModeStep.WINDOW
        }
        if (presentation == null && !show(target)) return
        checkMode(target)
    }

    /** First real external screen. Skips virtual displays, including the ones our app windows run on. */
    private fun findGlasses(): Display? =
        displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull {
            it.displayId != Display.DEFAULT_DISPLAY &&
                !it.name.startsWith(AppHost.DISPLAY_PREFIX) &&
                (Build.VERSION.SDK_INT < 31 || it.deviceProductInfo != null)
        }

    private fun show(d: Display): Boolean {
        if (showAttempts >= MAX_SHOW_ATTEMPTS) {
            setStatus("can't draw on ${d.name}: set the external display to Mirror, then reconnect")
            return false
        }
        showAttempts++
        val p = GlassesPresentation(d, sbsMode(d)?.modeId ?: 0)
        p.setOnDismissListener {
            // Dismissed by the system (display gone or reconfigured), not by hide().
            if (presentation === p) {
                presentation = null
                ui.removeCallbacks(reconcileLater)
                ui.postDelayed(reconcileLater, RETRY_MS)
                onChanged()
            }
        }
        try {
            p.show()
        } catch (e: WindowManager.InvalidDisplayException) {
            Log.w(TAG, "display ${d.displayId} refused the presentation", e)
            ui.removeCallbacks(reconcileLater)
            ui.postDelayed(reconcileLater, RETRY_MS)
            return false
        }
        presentation = p
        Log.i(TAG, "showing on ${d.displayId} ${d.name}, modes ${d.supportedModes.joinToString { describe(it) }}")
        return true
    }

    private fun hide() {
        ui.removeCallbacks(modeTimeout)
        val p = presentation
        presentation = null
        displayId = Display.INVALID_DISPLAY
        p?.dismiss()
    }

    // ---- 3840x1080 selection ----

    private fun sbsMode(d: Display): Display.Mode? = d.supportedModes
        .filter { it.physicalWidth == SBS_WIDTH && it.physicalHeight == SBS_HEIGHT }
        .minByOrNull { abs(it.refreshRate - PREFERRED_HZ) }

    private fun checkMode(d: Display) {
        val now = d.mode
        val want = sbsMode(d)
        if (want == null || (now.physicalWidth == SBS_WIDTH && now.physicalHeight == SBS_HEIGHT)) {
            ui.removeCallbacks(modeTimeout)
            setStatus((if (want == null) "2D " else "3D ") + describe(now))
            return
        }
        presentation?.requestMode(want.modeId)
        if (modeStep == ModeStep.GAVE_UP) {
            setStatus("3D refused, stuck at ${describe(now)}. Switch the glasses to 2D")
        } else {
            setStatus("requesting 3D ${describe(want)}")
            if (!ui.hasCallbacks(modeTimeout)) ui.postDelayed(modeTimeout, MODE_TIMEOUT_MS)
        }
    }

    /** The current request had no effect in time: try the next one. */
    private fun escalateMode() {
        val d = displays.getDisplay(displayId) ?: return
        val want = sbsMode(d) ?: return
        when (modeStep) {
            ModeStep.WINDOW -> {
                modeStep = ModeStep.SHELL
                Log.i(TAG, "window mode request ignored, using the shell")
                val id = displayId
                appHost.connect {
                    if (id != displayId) return@connect
                    appHost.setDisplayMode(id, want.physicalWidth, want.physicalHeight, want.refreshRate)
                    // Restart the clock: the user may have spent a while on the permission dialog.
                    modeStep = ModeStep.SHELL
                    ui.removeCallbacks(modeTimeout)
                    ui.postDelayed(modeTimeout, MODE_TIMEOUT_MS)
                }
            }
            else -> modeStep = ModeStep.GAVE_UP
        }
        checkMode(d)
    }

    private fun describe(m: Display.Mode) = "${m.physicalWidth}x${m.physicalHeight}@${Math.round(m.refreshRate)}"

    private fun setStatus(s: String?) {
        if (s != status) { status = s; Log.i(TAG, "status: $s") }
        onChanged()
    }

    private inner class GlassesPresentation(display: Display, private val initialModeId: Int) :
        Presentation(activity, display, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            setCancelable(false)
            val w = window!!
            // Not focusable: keys and the soft keyboard stay with the phone and the app windows.
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            w.attributes = w.attributes.apply {
                preferredDisplayModeId = initialModeId
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            val view = SurfaceView(context)
            view.holder.addCallback(surfaceCallback)
            setContentView(view)
            w.insetsController?.hide(WindowInsets.Type.systemBars())
        }

        fun requestMode(id: Int) {
            val w = window ?: return
            if (w.attributes.preferredDisplayModeId == id) return
            w.attributes = w.attributes.apply { preferredDisplayModeId = id }
        }
    }

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {}

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            val s = holder.surface
            runOnGl { output.setSurface(s, width, height) }
        }

        /** Must not return while the GL thread can still draw into the surface. */
        override fun surfaceDestroyed(holder: SurfaceHolder) {
            val done = CountDownLatch(1)
            runOnGl { output.setSurface(null, 0, 0); done.countDown() }
            if (!done.await(500, TimeUnit.MILLISECONDS)) Log.w(TAG, "GL thread slow to release the glasses")
        }
    }

    private companion object {
        const val TAG = "GlassesController"
        const val SBS_WIDTH = 3840
        const val SBS_HEIGHT = 1080
        const val PREFERRED_HZ = 60f
        const val MODE_TIMEOUT_MS = 3_000L
        const val RETRY_MS = 400L
        const val MAX_SHOW_ATTEMPTS = 5
    }
}
