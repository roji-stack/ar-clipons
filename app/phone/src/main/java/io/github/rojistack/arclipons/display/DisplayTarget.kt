package io.github.rojistack.arclipons.display

import android.opengl.Matrix
import io.github.rojistack.arclipons.pose.HeadPose
import kotlin.math.tan

/** One viewport to render: pixel rect plus view/projection matrices. */
class EyeView {
    val view = FloatArray(16)
    val projection = FloatArray(16)
    var x = 0; var y = 0; var width = 0; var height = 0
}

/**
 * How a frame is laid out on the output surface.
 * On the phone screen: [MonoPhoneTarget] or a [SbsStereoTarget] preview. On the glasses (see [GlassesOutput]):
 * [SbsStereoTarget] at 3840x1080 when they are in 3D mode, [MonoGlassesTarget] at 1920x1080 in 2D mode.
 */
interface DisplayTarget {
    val label: String

    /** Draw the camera image behind content. Only makes sense on the phone screen. */
    val showPassthrough: Boolean

    /** Called once per frame on the GL thread. */
    fun layout(head: HeadPose, width: Int, height: Int): List<EyeView>
}

private val NEAR = 0.05f
private val FAR = 50f
const val GLASSES_VFOV_DEG = 24f

/** Phone-screen AR: one viewport, ARCore's camera projection so content lines up with passthrough. */
class MonoPhoneTarget(private val cameraProjection: () -> FloatArray?) : DisplayTarget {
    override val label = "Mono (phone AR)"
    override val showPassthrough = true
    private val eye = EyeView()
    private val eyes = listOf(eye)

    override fun layout(head: HeadPose, width: Int, height: Int): List<EyeView> {
        eye.x = 0; eye.y = 0; eye.width = width; eye.height = height
        Matrix.invertM(eye.view, 0, head.headToWorld, 0)
        val p = cameraProjection()
        if (p != null) p.copyInto(eye.projection)
        else Matrix.perspectiveM(eye.projection, 0, 60f, width.toFloat() / height, NEAR, FAR)
        return eyes
    }
}

/**
 * Side-by-side stereo, as the donor glasses expect in SBS 3D mode.
 *
 * @param ipdM interpupillary distance in metres (adult median ~63 mm).
 * @param vFovDeg vertical FOV per eye. 24 deg matches a ~46 deg diagonal 16:9 birdbath, which is what
 *   RayNeo's "201 inch at 6 m" works out to. Replace with the measured value after calibration.
 */
class SbsStereoTarget(
    var ipdM: Float = 0.063f,
    var vFovDeg: Float = GLASSES_VFOV_DEG,
) : DisplayTarget {
    override val label = "SBS stereo"
    override val showPassthrough = false   // black = transparent on additive optics
    private val left = EyeView()
    private val right = EyeView()
    private val eyes = listOf(left, right)
    private val headView = FloatArray(16)
    private val shift = FloatArray(16)

    override fun layout(head: HeadPose, width: Int, height: Int): List<EyeView> {
        val half = width / 2
        Matrix.invertM(headView, 0, head.headToWorld, 0)
        val aspect = half.toFloat() / height
        // Symmetric frustum per eye; fine for birdbath optics with parallel axes.
        val top = NEAR * tan(Math.toRadians(vFovDeg / 2.0)).toFloat()
        for ((i, eye) in eyes.withIndex()) {
            eye.x = i * half; eye.y = 0; eye.width = half; eye.height = height
            // Left eye sits at -ipd/2 in head frame, so its view matrix shifts the world by +ipd/2.
            val sign = if (i == 0) 1f else -1f
            Matrix.setIdentityM(shift, 0)
            Matrix.translateM(shift, 0, sign * ipdM / 2f, 0f, 0f)
            Matrix.multiplyMM(eye.view, 0, shift, 0, headView, 0)
            Matrix.frustumM(eye.projection, 0, -top * aspect, top * aspect, -top, top, NEAR, FAR)
        }
        return eyes
    }
}

/** Glasses in 2D mode: both eyes get the same picture. Windows stay pinned but have no stereo depth. */
class MonoGlassesTarget(var vFovDeg: Float = GLASSES_VFOV_DEG) : DisplayTarget {
    override val label = "2D (glasses)"
    override val showPassthrough = false   // black = transparent on additive optics
    private val eye = EyeView()
    private val eyes = listOf(eye)

    override fun layout(head: HeadPose, width: Int, height: Int): List<EyeView> {
        eye.x = 0; eye.y = 0; eye.width = width; eye.height = height
        Matrix.invertM(eye.view, 0, head.headToWorld, 0)
        Matrix.perspectiveM(eye.projection, 0, vFovDeg, width.toFloat() / height, NEAR, FAR)
        return eyes
    }
}
