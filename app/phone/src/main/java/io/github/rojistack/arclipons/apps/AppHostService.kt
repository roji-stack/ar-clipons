package io.github.rojistack.arclipons.apps

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import androidx.annotation.RequiresApi
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlin.system.exitProcess

/**
 * Shizuku user service: this class is loaded from our APK into a separate process that runs as the
 * shell user (uid 2000, same as `adb shell`). Shell may create *trusted* virtual displays, launch any
 * activity onto them and inject input, which a normal app cannot. Same technique as scrcpy --new-display.
 *
 * Nothing here touches GL; the phone app passes in a Surface backed by its SurfaceTexture.
 */
class AppHostService(base: Context) : IAppHost.Stub() {

    /** Fallback for Shizuku versions that don't pass a Context. */
    constructor() : this(systemContext())

    init { exemptHiddenApis() }

    private val shell = ShellContext(base)

    // DisplayManager(Context) is hidden; building it on a context that claims com.android.shell makes
    // the server-side package/uid check pass.
    private val displayManager: DisplayManager =
        DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
            .newInstance(shell)

    private val displays = ConcurrentHashMap<Int, VirtualDisplay>()

    // InputManager.getInstance() moved to InputManagerGlobal in Android 14.
    private val inputManager: Any
    private val injectInputEvent: Method
    private val setDisplayId: Method = MotionEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
    private val keySetDisplayId: Method = KeyEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)

    init {
        val cls = try {
            Class.forName("android.hardware.input.InputManagerGlobal")
        } catch (e: ClassNotFoundException) {
            Class.forName("android.hardware.input.InputManager")
        }
        inputManager = cls.getDeclaredMethod("getInstance").invoke(null)!!
        injectInputEvent = cls.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        Log.i(TAG, "started as uid ${Process.myUid()}")
    }

    override fun createDisplay(name: String, width: Int, height: Int, dpi: Int, surface: Surface?): Int {
        val vd = displayManager.createVirtualDisplay(name, width, height, dpi, surface, displayFlags())
        val id = vd.display.displayId
        displays[id] = vd
        Log.i(TAG, "display $id created ${width}x$height@$dpi")
        return id
    }

    override fun setSurface(displayId: Int, surface: Surface?) {
        displays[displayId]?.surface = surface
    }

    override fun releaseDisplay(displayId: Int) {
        displays.remove(displayId)?.release()
    }

    override fun launch(displayId: Int, component: String): String {
        // FLAG_ACTIVITY_NEW_TASK. If the app already has a task on the phone screen it is moved here.
        val p = ProcessBuilder("am", "start", "--display", displayId.toString(), "-f", "0x10000000", "-n", component)
            .redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        Log.i(TAG, "launch $component on $displayId: ${out.trim()}")
        return if (out.contains("Error") || out.contains("Exception")) out.trim() else ""
    }

    override fun setDisplayMode(displayId: Int, width: Int, height: Int, refreshHz: Float): String {
        val p = ProcessBuilder(
            "cmd", "display", "set-user-preferred-display-mode",
            width.toString(), height.toString(), refreshHz.toString(), displayId.toString(),
        ).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        val code = p.waitFor()
        Log.i(TAG, "display $displayId mode ${width}x$height@$refreshHz: exit $code $out")
        return if (code != 0 || out.contains("Error") || out.contains("Exception")) out.ifEmpty { "exit $code" } else ""
    }

    override fun injectMotion(displayId: Int, action: Int, x: Float, y: Float, downTime: Long) {
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f })
        val ev = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, 1, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        setDisplayId.invoke(ev, displayId)
        inject(ev)
        ev.recycle()
    }

    override fun injectKey(displayId: Int, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val ev = KeyEvent(now, now, action, keyCode, 0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD)
            keySetDisplayId.invoke(ev, displayId)
            inject(ev)
        }
    }

    override fun destroy() {
        for (vd in displays.values) vd.release()
        displays.clear()
        exitProcess(0)
    }

    private fun inject(ev: InputEvent) {
        try {
            injectInputEvent.invoke(inputManager, ev, INJECT_ASYNC)
        } catch (t: Throwable) {
            Log.w(TAG, "inject failed", t)
        }
    }

    private companion object {
        const val TAG = "AppHostService"
        const val INJECT_ASYNC = 0

        // DisplayManager.VIRTUAL_DISPLAY_FLAG_* (several are @hide).
        const val PUBLIC = 1
        const val PRESENTATION = 1 shl 1
        const val OWN_CONTENT_ONLY = 1 shl 3
        const val SUPPORTS_TOUCH = 1 shl 6
        const val ROTATES_WITH_CONTENT = 1 shl 7
        const val DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        const val TRUSTED = 1 shl 10
        const val OWN_DISPLAY_GROUP = 1 shl 11
        const val ALWAYS_UNLOCKED = 1 shl 12
        const val TOUCH_FEEDBACK_DISABLED = 1 shl 13
        const val OWN_FOCUS = 1 shl 14
        const val DEVICE_DISPLAY_GROUP = 1 shl 15

        // No SHOULD_SHOW_SYSTEM_DECORATIONS: no launcher/nav bar on the window, and the soft keyboard
        // falls back to the phone screen, which is where we want it.
        fun displayFlags(): Int {
            var f = PUBLIC or PRESENTATION or OWN_CONTENT_ONLY or SUPPORTS_TOUCH or
                ROTATES_WITH_CONTENT or DESTROY_CONTENT_ON_REMOVAL
            if (Build.VERSION.SDK_INT >= 33) f = f or TRUSTED or OWN_DISPLAY_GROUP or ALWAYS_UNLOCKED or TOUCH_FEEDBACK_DISABLED
            if (Build.VERSION.SDK_INT >= 34) f = f or OWN_FOCUS or DEVICE_DISPLAY_GROUP
            return f
        }

        @Volatile private var exempted = false
        fun exemptHiddenApis() {
            if (!exempted) { HiddenApiBypass.addHiddenApiExemptions(""); exempted = true }
        }

        fun systemContext(): Context {
            exemptHiddenApis()
            val at = Class.forName("android.app.ActivityThread")
            val thread = at.getMethod("currentActivityThread").invoke(null)
                ?: at.getMethod("systemMain").invoke(null)
            return at.getMethod("getSystemContext").invoke(thread) as Context
        }
    }
}

/** A context that claims to be com.android.shell, matching this process's uid. */
private class ShellContext(base: Context) : ContextWrapper(base) {
    override fun getPackageName() = SHELL
    override fun getOpPackageName() = SHELL
    override fun getApplicationContext(): Context = this

    @RequiresApi(31)
    override fun getAttributionSource(): AttributionSource =
        AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build()

    @RequiresApi(34)
    override fun getDeviceId() = 0  // Context.DEVICE_ID_DEFAULT: never route through a VirtualDevice

    private companion object { const val SHELL = "com.android.shell" }
}
