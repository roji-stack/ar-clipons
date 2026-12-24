package io.github.rojistack.arclipons.pose

/** Uses the USB head tracker whenever it is streaming, ARCore otherwise. The phone camera is off meanwhile. */
class SwitchingPoseProvider(
    private val arCore: ArCorePoseProvider,
    private val tracker: UsbTrackerPoseProvider,
) : PoseProvider, PassthroughSource {

    @Volatile var usingTracker = false
        private set
    private var last: HeadPose? = null

    override fun onSurfaceCreated() = arCore.onSurfaceCreated()
    override fun onSurfaceChanged(displayRotation: Int, width: Int, height: Int) =
        arCore.onSurfaceChanged(displayRotation, width, height)

    override fun update(): HeadPose {
        val use = tracker.streaming
        if (use && !usingTracker) last?.takeIf { it.everTracked }?.let(tracker::alignTo)
        usingTracker = use
        arCore.setSuspended(use)
        return (if (use) tracker.update() else arCore.update()).also { last = it }
    }

    override val status: String
        get() = if (usingTracker) tracker.status
        else arCore.status + (tracker.fault?.let { " · Tracker: $it" } ?: "")

    override fun drawPassthrough() { if (!usingTracker) arCore.drawPassthrough() }
    override fun cameraProjection(): FloatArray? = if (usingTracker) null else arCore.cameraProjection()
}
