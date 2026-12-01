package io.github.rojistack.arclipons

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.ar.core.exceptions.UnavailableException
import io.github.rojistack.arclipons.apps.AppHost
import io.github.rojistack.arclipons.apps.AppPicker
import io.github.rojistack.arclipons.display.MonoPhoneTarget
import io.github.rojistack.arclipons.display.SbsStereoTarget
import io.github.rojistack.arclipons.pose.ArCorePoseProvider

class MainActivity : Activity() {

    private lateinit var glView: GLSurfaceView
    private lateinit var arPose: ArCorePoseProvider
    private lateinit var appHost: AppHost
    private lateinit var renderer: SceneRenderer
    private lateinit var statusView: TextView
    private lateinit var modeButton: Button

    private lateinit var mono: MonoPhoneTarget
    private val sbs = SbsStereoTarget()
    private var stereo = false

    private val ui = Handler(Looper.getMainLooper())
    private var multiTouch = false
    private var multiTouchStart = 0L

    private val statusTick = object : Runnable {
        override fun run() {
            val s = renderer.stats
            statusView.text = "%.0f fps · %s · %d windows · apps %d live / %d paused"
                .format(s.fps, s.poseStatus, s.windowCount, s.appsLive, s.appsPaused)
            ui.postDelayed(this, 500)
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            glView.queueEvent { renderer.onDisplayRotated() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        arPose = ArCorePoseProvider(this)
        appHost = AppHost(packageName).apply { onError = ::showAppHostError }
        mono = MonoPhoneTarget { arPose.cameraProjection() }
        renderer = SceneRenderer(arPose, mono, { display?.rotation ?: 0 }, appHost)

        glView = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        setupTouch()

        modeButton = button("Mode: mono") { toggleMode() }
        val appButton = button("+ App") { openAppPicker() }
        val backButton = button("Back") { glView.queueEvent { renderer.windows.backInGazed() } }
        val closeButton = button("Close") { glView.queueEvent { renderer.windows.closeGazed() } }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(modeButton); addView(appButton); addView(backButton); addView(closeButton)
        }
        statusView = TextView(this).apply {
            setTextColor(Color.WHITE); setShadowLayer(4f, 0f, 0f, Color.BLACK); textSize = 13f
        }

        val root = FrameLayout(this)
        root.addView(glView)
        root.addView(toolbar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START).apply { setMargins(24, 24, 0, 0) })
        root.addView(statusView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START).apply { setMargins(32, 0, 0, 24) })
        setContentView(root)
        hideSystemBars()

        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, ui)
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            return
        }
        try {
            if (!arPose.resume()) return   // ARCore install flow in progress
        } catch (e: UnavailableException) {
            statusView.text = "ARCore unavailable: ${e.javaClass.simpleName}"
            return
        } catch (e: SecurityException) {
            return
        }
        glView.onResume()
        appHost.resumeAll()
        glView.queueEvent { renderer.windows.setAppsSuspended(false) }
        ui.post(statusTick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(statusTick)
        appHost.suspendAll()   // turn app displays off while we're in the background
        glView.queueEvent { renderer.windows.setAppsSuspended(true) }
        glView.onPause()
        arPose.pause()
    }

    override fun onDestroy() {
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        arPose.close()
        appHost.close()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code == REQ_CAMERA && results.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Camera permission is needed for tracking", Toast.LENGTH_LONG).show()
            finish()
        }
        // On grant, onResume runs again and starts the session.
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun toggleMode() {
        stereo = !stereo
        val t = if (stereo) sbs else mono
        glView.queueEvent { renderer.target = t }
        modeButton.text = if (stereo) "Mode: SBS" else "Mode: mono"
    }

    /** Raw touches go to the window manager on the GL thread; it decides tap/scroll/grab per window. */
    private fun setupTouch() {
        glView.setOnTouchListener { v, ev ->
            val x = ev.x
            val y = ev.y
            val t = ev.eventTime
            val wm = renderer.windows
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    multiTouch = false
                    glView.queueEvent { wm.onTouchDown(x, y, t) }
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (!multiTouch) {
                    // Second finger: abandon the one-finger gesture; a quick two-finger tap = Back.
                    multiTouch = true
                    multiTouchStart = t
                    glView.queueEvent { wm.onTouchUp(t, cancel = true) }
                }
                MotionEvent.ACTION_MOVE -> if (!multiTouch) glView.queueEvent { wm.onTouchMove(x, y, t) }
                MotionEvent.ACTION_UP -> {
                    if (multiTouch) {
                        if (t - multiTouchStart < TWO_FINGER_TAP_MS) glView.queueEvent { wm.backInGazed() }
                    } else {
                        glView.queueEvent { wm.onTouchUp(t, cancel = false) }
                    }
                    v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> glView.queueEvent { wm.onTouchUp(t, cancel = true) }
            }
            true
        }
    }

    private fun openAppPicker() {
        appHost.connect {
            AppPicker.show(this) { component, label ->
                glView.queueEvent { renderer.windows.spawnApp(component, label) }
            }
        }
    }

    private fun showAppHostError(message: String, needsSetup: Boolean) {
        if (!needsSetup) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(message)
            .setMessage(
                "App windows need Shizuku (free) for adb-level access:\n\n" +
                    "1. Install Shizuku from the Play Store.\n" +
                    "2. Settings > Developer options > turn on Wireless debugging (on Wi-Fi).\n" +
                    "3. Open Shizuku > Start (via Wireless debugging) and follow its pairing steps.\n" +
                    "4. Come back and press + App again, then allow AR Clip-ons.\n\n" +
                    "After a phone reboot, open Shizuku and press Start again."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        alpha = 0.85f
        setOnClickListener { onClick() }
    }

    private fun hideSystemBars() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private companion object {
        const val REQ_CAMERA = 1
        const val TWO_FINGER_TAP_MS = 350L
    }
}
