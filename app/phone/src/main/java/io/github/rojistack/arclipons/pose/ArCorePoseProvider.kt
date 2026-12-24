package io.github.rojistack.arclipons.pose

import android.app.Activity
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.SessionPausedException
import io.github.rojistack.arclipons.gl.CameraBackground

/**
 * Stage 0 pose source: ARCore 6DoF tracking of the phone itself.
 * Stands in for the clip-on's VIO until Stage 3.
 */
class ArCorePoseProvider(private val activity: Activity) : PoseProvider, PassthroughSource {

    @Volatile private var session: Session? = null
    private var installRequested = false
    private var suspended = false

    private val background = CameraBackground()
    private var textureBound = false
    private var geometryDirty = false
    private var rotation = 0
    private var width = 0
    private var height = 0

    private val pose = HeadPose()
    private val projection = FloatArray(16)
    private var hasProjection = false

    @Volatile override var status: String = "Starting ARCore"
        private set

    /**
     * UI thread. Creates the session on first call and resumes it.
     * Returns false while the ARCore install flow is running (onResume will be called again).
     * Throws [com.google.ar.core.exceptions.UnavailableException] if ARCore can't run.
     */
    fun resume(): Boolean {
        if (session == null) {
            if (ArCoreApk.getInstance().requestInstall(activity, !installRequested) ==
                ArCoreApk.InstallStatus.INSTALL_REQUESTED
            ) {
                installRequested = true
                return false
            }
            val s = Session(activity)
            s.configure(Config(s).apply {
                focusMode = Config.FocusMode.AUTO
                updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                planeFindingMode = Config.PlaneFindingMode.DISABLED
                lightEstimationMode = Config.LightEstimationMode.DISABLED
            })
            session = s
            textureBound = false
            geometryDirty = true
        }
        session!!.resume()
        suspended = false
        return true
    }

    /** UI thread, after GLSurfaceView.onPause() so the GL thread is idle. */
    fun pause() { session?.pause() }

    fun close() { session?.close(); session = null }

    /** GL thread: turn the camera and tracking off while another pose source is in use. */
    fun setSuspended(on: Boolean) {
        val s = session ?: return
        if (on == suspended) return
        if (on) {
            s.pause()
        } else {
            try { s.resume() } catch (e: CameraNotAvailableException) { return }   // retried next frame
        }
        suspended = on
    }

    override fun onSurfaceCreated() {
        background.create()
        textureBound = false
    }

    override fun onSurfaceChanged(displayRotation: Int, width: Int, height: Int) {
        rotation = displayRotation; this.width = width; this.height = height
        geometryDirty = true
    }

    override fun update(): HeadPose {
        val s = session ?: return pose.also { it.tracking = false }
        if (!textureBound) { s.setCameraTextureName(background.textureId); textureBound = true }
        if (geometryDirty && width > 0) { s.setDisplayGeometry(rotation, width, height); geometryDirty = false }

        val frame = try {
            s.update()
        } catch (e: SessionPausedException) {
            pose.tracking = false; status = "Session paused"; return pose
        } catch (e: CameraNotAvailableException) {
            pose.tracking = false; status = "Camera not available"; return pose
        }

        background.updateUv(frame)
        val cam = frame.camera
        pose.timestampNs = frame.timestamp
        pose.tracking = cam.trackingState == TrackingState.TRACKING
        if (pose.tracking) {
            cam.displayOrientedPose.toMatrix(pose.headToWorld, 0)
            cam.getProjectionMatrix(projection, 0, NEAR, FAR)
            hasProjection = true
            pose.everTracked = true
            status = "ARCore tracking"
        } else {
            status = when (cam.trackingFailureReason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> "Lost: too dark"
                TrackingFailureReason.EXCESSIVE_MOTION -> "Lost: moving too fast"
                TrackingFailureReason.INSUFFICIENT_FEATURES -> "Lost: point at something textured"
                TrackingFailureReason.CAMERA_UNAVAILABLE -> "Lost: camera busy"
                else -> if (cam.trackingState == TrackingState.PAUSED) "Initialising: move the phone slowly" else "Stopped"
            }
        }
        return pose
    }

    override fun drawPassthrough() = background.draw()

    override fun cameraProjection(): FloatArray? = if (hasProjection) projection else null

    companion object {
        const val NEAR = 0.05f
        const val FAR = 50f
    }
}
