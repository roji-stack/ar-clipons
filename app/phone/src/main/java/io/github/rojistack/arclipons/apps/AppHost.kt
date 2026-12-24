package io.github.rojistack.arclipons.apps

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Surface
import io.github.rojistack.arclipons.BuildConfig
import rikka.shizuku.Shizuku
import java.util.concurrent.ConcurrentHashMap

/**
 * Phone-app side of [AppHostService]: Shizuku permission + binding, and a worker thread so that
 * binder calls (some take ~100 ms, e.g. `am start`) never block the GL or UI thread.
 *
 * Window code calls the async methods below from the GL thread; they are executed in order.
 */
class AppHost(packageName: String) {

    /** Shown to the user on the UI thread. [needsSetup] = Shizuku missing / not running. */
    var onError: (message: String, needsSetup: Boolean) -> Unit = { _, _ -> }

    @Volatile private var service: IAppHost? = null
    val connected get() = service != null

    private val thread = HandlerThread("AppHost").apply { start() }
    private val worker = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val pendingReady = mutableListOf<() -> Unit>()

    /** Displays that currently have their surface attached (i.e. are live). Used for suspend/resume. */
    private val liveSurfaces = ConcurrentHashMap<Int, Surface>()
    @Volatile private var suspended = false

    private val args = Shizuku.UserServiceArgs(ComponentName(packageName, AppHostService::class.java.name))
        .daemon(false)
        .processNameSuffix("apphost")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) {
                fail("App host service failed to start", false); return
            }
            service = IAppHost.Stub.asInterface(binder)
            Log.i(TAG, "app host connected")
            val ready = pendingReady.toList()
            pendingReady.clear()
            ready.forEach { it() }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            liveSurfaces.clear()
            fail("App host disconnected (Shizuku stopped?). App windows are frozen.", false)
        }
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code != REQ_PERMISSION) return@OnRequestPermissionResultListener
        if (result == PackageManager.PERMISSION_GRANTED) bind()
        else { pendingReady.clear(); fail("Shizuku permission denied", false) }
    }

    init { Shizuku.addRequestPermissionResultListener(permissionListener) }

    /** UI thread. Runs [ready] once the shell-side service is up, asking for Shizuku permission if needed. */
    fun connect(ready: () -> Unit) {
        if (service != null) { ready(); return }
        if (!Shizuku.pingBinder()) { fail(NOT_RUNNING, true); return }
        if (Shizuku.isPreV11()) { fail("Shizuku is too old; update it", true); return }
        pendingReady += ready
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) bind()
        else Shizuku.requestPermission(REQ_PERMISSION)
    }

    private fun bind() {
        try {
            Shizuku.bindUserService(args, connection)
        } catch (t: Throwable) {
            pendingReady.clear()
            fail("Could not start app host: ${t.message}", false)
        }
    }

    // ---- async operations (called from the GL thread) ----

    /** Creates a display rendering into [surface], launches [component] on it, then calls [done] with the id. */
    fun createApp(surface: Surface, component: String, width: Int, height: Int, dpi: Int, done: (Int) -> Unit) =
        call("open $component") { s ->
            val id = s.createDisplay("$DISPLAY_PREFIX$component", width, height, dpi, surface)
            liveSurfaces[id] = surface
            if (suspended) s.setSurface(id, null)
            val err = s.launch(id, component)
            if (err.isNotEmpty()) fail("Launch failed: $err", false)
            done(id)
        }

    /** Attach [surface] (live) or detach it (null = paused: the display turns off and its app stops). */
    fun setSurface(displayId: Int, surface: Surface?) = call("setSurface") { s ->
        if (surface != null) liveSurfaces[displayId] = surface else liveSurfaces.remove(displayId)
        if (!suspended) s.setSurface(displayId, surface)
    }

    fun release(displayId: Int) = call("release") { s ->
        liveSurfaces.remove(displayId)
        s.releaseDisplay(displayId)
    }

    fun motion(displayId: Int, action: Int, x: Float, y: Float, downTime: Long) =
        call("motion") { it.injectMotion(displayId, action, x, y, downTime) }

    fun key(displayId: Int, keyCode: Int) = call("key") { it.injectKey(displayId, keyCode) }

    /** Force an external display's mode through the shell, for when Android ignores the window's request. */
    fun setDisplayMode(displayId: Int, width: Int, height: Int, refreshHz: Float) = call("setDisplayMode") { s ->
        val err = s.setDisplayMode(displayId, width, height, refreshHz)
        if (err.isNotEmpty()) fail("Display mode request failed: $err", false)
    }

    /** Activity paused: turn every app display off, remembering which were live. */
    fun suspendAll() = call("suspend") { s ->
        suspended = true
        for (id in liveSurfaces.keys) s.setSurface(id, null)
    }

    fun resumeAll() = call("resume") { s ->
        suspended = false
        for ((id, surface) in liveSurfaces) s.setSurface(id, surface)
    }

    /** Activity destroyed: tear down the service process (and with it every app display). */
    fun close() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        if (service != null) {
            try { Shizuku.unbindUserService(args, connection, true) } catch (_: Throwable) {}
        }
        service = null
        thread.quitSafely()
    }

    private inline fun call(what: String, crossinline block: (IAppHost) -> Unit) {
        worker.post {
            val s = service ?: return@post
            try { block(s) } catch (t: Throwable) {
                Log.w(TAG, "$what failed", t)
                fail("$what failed: ${t.message}", false)
            }
        }
    }

    private fun fail(message: String, needsSetup: Boolean) {
        Log.w(TAG, message)
        main.post { onError(message, needsSetup) }
    }

    companion object {
        private const val TAG = "AppHost"
        private const val REQ_PERMISSION = 42
        /** Names of the virtual displays we create, so they are never mistaken for the glasses. */
        const val DISPLAY_PREFIX = "ar-clipons:"
        const val NOT_RUNNING = "Shizuku isn't running"
    }
}
