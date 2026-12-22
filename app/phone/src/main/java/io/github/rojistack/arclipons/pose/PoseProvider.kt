package io.github.rojistack.arclipons.pose

import android.opengl.Matrix

/**
 * Where the viewer's head is, in a gravity-aligned world frame (+Y up, metres).
 *
 * Head frame convention (same as ARCore's display-oriented camera pose and OpenGL):
 * +X right, +Y up, -Z forward (the direction you are looking).
 */
class HeadPose {
    /** Column-major 4x4 rigid transform, head -> world. */
    val headToWorld = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    /** Timestamp of the sensor data this pose came from, in ns (provider's clock). */
    var timestampNs = 0L

    /** True when the provider is tracking right now. */
    var tracking = false

    /** True once the provider has produced at least one valid pose. */
    var everTracked = false

    val x get() = headToWorld[12]
    val y get() = headToWorld[13]
    val z get() = headToWorld[14]

    /** Unit vector the head is looking along, in world frame. */
    fun forward(out: FloatArray) {
        out[0] = -headToWorld[8]; out[1] = -headToWorld[9]; out[2] = -headToWorld[10]
    }
}

/**
 * Source of head pose. Stage 0: ARCore on the phone itself.
 * Stage 2: [HeadPose] from the RP2040 + LSM6DSOX (3DoF). Stage 3: our own VIO (6DoF).
 *
 * All methods are called on the GL thread.
 */
interface PoseProvider {
    fun onSurfaceCreated() {}
    fun onSurfaceChanged(displayRotation: Int, width: Int, height: Int) {}

    /** Called once per rendered frame. Returns the latest pose (the same object each call is fine). */
    fun update(): HeadPose

    /** One-line human-readable state, for the debug overlay. */
    val status: String
}

/** A provider that can also draw a camera passthrough background (phone-screen testing only). */
interface PassthroughSource {
    /** Draws the camera image into the current viewport. Depth test is left disabled. */
    fun drawPassthrough()

    /** Projection matching the phone camera, or null if not available yet. */
    fun cameraProjection(): FloatArray?
}
