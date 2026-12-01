package io.github.rojistack.arclipons

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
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
import io.github.rojistack.arclipons.display.MonoPhoneTarget
import io.github.rojistack.arclipons.display.SbsStereoTarget
import io.github.rojistack.arclipons.pose.ArCorePoseProvider
import kotlin.math.exp

class MainActivity : Activity() {

    private lateinit var glView: GLSurfaceView
    private lateinit var arPose: ArCorePoseProvider
    private lateinit var renderer: SceneRenderer
    private lateinit var statusView: TextView
    private lateinit var modeButton: Button

    private lateinit var mono: MonoPhoneTarget
    private val sbs = SbsStereoTarget()
    private var stereo = false

    private val ui = Handler(Looper.getMainLooper())
    private var lastTouchY = 0f

    private val statusTick = object : Runnable {
        override fun run() {
            val s = renderer.stats
            statusView.text = "%.0f fps · %s · %d windows".format(s.fps, s.poseStatus, s.windowCount)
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
        mono = MonoPhoneTarget { arPose.cameraProjection() }
        renderer = SceneRenderer(arPose, mono) { display?.rotation ?: 0 }

        glView = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        setupTouch()

        modeButton = button("Mode: mono") { toggleMode() }
        val addButton = button("+ Window") { glView.queueEvent { renderer.windows.onTap() } }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(modeButton); addView(addButton)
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
        ui.post(statusTick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(statusTick)
        glView.onPause()
        arPose.pause()
    }

    override fun onDestroy() {
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        arPose.close()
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

    private fun setupTouch() {
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                glView.queueEvent { renderer.windows.onTap() }; return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                glView.queueEvent { renderer.windows.onDoubleTap() }; return true
            }
        })
        glView.setOnTouchListener { v, ev ->
            gestures.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchY = ev.y
                    glView.queueEvent { renderer.windows.onPress() }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = ev.y - lastTouchY
                    lastTouchY = ev.y
                    val factor = exp(-dy * PUSH_PULL_PER_PX)   // swipe up = push away
                    glView.queueEvent { renderer.windows.onPushPull(factor) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    glView.queueEvent { renderer.windows.onRelease() }
                    if (ev.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                }
            }
            true
        }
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
        const val PUSH_PULL_PER_PX = 0.003f
    }
}
