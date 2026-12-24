package io.github.rojistack.arclipons.pose

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Head rotation from a gyro + accelerometer (3DoF). The gyro gives the motion and gravity holds the tilt.
 * Nothing holds the heading, so it drifts slowly: [recentre] fixes it. Plain JVM code, unit tested.
 *
 * Mounting: the sensor lies flat, chip up, with its printed Y arrow pointing where the head looks
 * (sensor +X = right, +Y = forward, +Z = up).
 */
class ImuFilter {
    /** World-from-sensor rotation, w x y z. World is +Y up. */
    private val q = doubleArrayOf(1.0, 0.0, 0.0, 0.0)
    private val bias = DoubleArray(3)      // rad/s
    private val rate = DoubleArray(3)      // latest bias-corrected rate, rad/s
    private var lastUs = -1L

    /** True once there is an orientation to use. */
    var ready = false
        private set

    /** True once the gyro's zero offset has been measured, which needs [STILL_S] without movement. */
    var calibrated = false
        private set

    // Stillness window
    private val gMin = DoubleArray(3); private val gMax = DoubleArray(3); private val gSum = DoubleArray(3)
    private val aMin = DoubleArray(3); private val aMax = DoubleArray(3)
    private var windowN = 0
    private var windowStartUs = 0L

    /** @param gyro rad/s, @param accel g, both in sensor axes. */
    fun add(tUs: Long, gyro: DoubleArray, accel: DoubleArray) {
        val dt = (tUs - lastUs) / 1e6
        val fresh = lastUs < 0 || dt <= 0 || dt > MAX_GAP_S
        lastUs = tUs
        if (fresh) {
            val yaw = if (ready) yaw() else 0.0
            if (!levelFrom(accel)) { lastUs = -1; return }
            turn(yaw - yaw())
            ready = true
            windowN = 0
            for (i in 0..2) rate[i] = gyro[i] - bias[i]
            return
        }
        measureBias(tUs, gyro, accel)

        val norm = sqrt(accel[0] * accel[0] + accel[1] * accel[1] + accel[2] * accel[2])
        val fix = DoubleArray(3)
        if (abs(norm - 1.0) < GRAVITY_TOLERANCE_G) {   // otherwise the head is accelerating: gyro only
            val up = worldUpInSensor()
            val ax = accel[0] / norm; val ay = accel[1] / norm; val az = accel[2] / norm
            fix[0] = ay * up[2] - az * up[1]
            fix[1] = az * up[0] - ax * up[2]
            fix[2] = ax * up[1] - ay * up[0]
        }
        for (i in 0..2) {
            bias[i] -= TILT_KI * fix[i] * dt
            rate[i] = gyro[i] - bias[i]
        }
        rotateBy(q, (rate[0] + TILT_KP * fix[0]) * dt, (rate[1] + TILT_KP * fix[1]) * dt, (rate[2] + TILT_KP * fix[2]) * dt)
    }

    /** Declares that the head is currently looking along [yaw] (radians, 0 = -Z, positive = left). */
    fun recentre(yaw: Double) {
        if (ready) turn(yaw - yaw())
    }

    /** Head-to-world rotation, column-major 4x4, extrapolated [aheadS] seconds. Leaves the translation alone. */
    fun rotation(out: FloatArray, aheadS: Double) {
        val p = q.copyOf()
        rotateBy(p, rate[0] * aheadS, rate[1] * aheadS, rate[2] * aheadS)
        column(p, 1.0, 0.0, 0.0, out, 0)    // head right = sensor +X
        column(p, 0.0, 0.0, 1.0, out, 4)    // head up    = sensor +Z
        column(p, 0.0, -1.0, 0.0, out, 8)   // head back  = sensor -Y
        out[3] = 0f; out[7] = 0f; out[11] = 0f; out[15] = 1f
    }

    /** Heading of the sensor's forward axis. */
    private fun yaw(): Double {
        val f = FloatArray(4)
        column(q, 0.0, 1.0, 0.0, f, 0)
        return yawOf(f[0], f[2])
    }

    private fun measureBias(tUs: Long, gyro: DoubleArray, accel: DoubleArray) {
        if (windowN == 0) {
            windowStartUs = tUs
            for (i in 0..2) { gMin[i] = gyro[i]; gMax[i] = gyro[i]; gSum[i] = 0.0; aMin[i] = accel[i]; aMax[i] = accel[i] }
        }
        var still = true
        for (i in 0..2) {
            gMin[i] = minOf(gMin[i], gyro[i]); gMax[i] = maxOf(gMax[i], gyro[i]); gSum[i] += gyro[i]
            aMin[i] = minOf(aMin[i], accel[i]); aMax[i] = maxOf(aMax[i], accel[i])
            if (gMax[i] - gMin[i] > STILL_GYRO || aMax[i] - aMin[i] > STILL_ACCEL_G) still = false
        }
        windowN++
        if (!still) { windowN = 0; return }
        if (tUs - windowStartUs < STILL_S * 1e6) return
        // A slow, steady turn also looks still. Real offsets are small and barely change once known.
        val limit = if (calibrated) MAX_BIAS_STEP else MAX_BIAS
        if ((0..2).all { abs(gSum[it] / windowN - if (calibrated) bias[it] else 0.0) < limit }) {
            val k = if (calibrated) 0.3 else 1.0
            for (i in 0..2) bias[i] += k * (gSum[i] / windowN - bias[i])
            calibrated = true
        }
        windowN = 0
    }

    /** Sets the tilt from gravity alone. */
    private fun levelFrom(a: DoubleArray): Boolean {
        val n = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
        if (n < 0.5) return false
        val x = a[0] / n; val y = a[1] / n; val z = a[2] / n
        if (y < -0.9999) { q[0] = 0.0; q[1] = 1.0; q[2] = 0.0; q[3] = 0.0; return true }
        // Shortest rotation taking the measured up (x, y, z) to world +Y.
        q[0] = 1 + y; q[1] = -z; q[2] = 0.0; q[3] = x
        normalise(q)
        return true
    }

    private fun turn(angle: Double) {
        val c = cos(angle / 2); val s = sin(angle / 2)
        val w = q[0]; val x = q[1]; val y = q[2]; val z = q[3]
        q[0] = c * w - s * y; q[1] = c * x + s * z; q[2] = c * y + s * w; q[3] = c * z - s * x
    }

    private fun worldUpInSensor() = doubleArrayOf(
        2 * (q[1] * q[2] + q[0] * q[3]),
        1 - 2 * (q[1] * q[1] + q[3] * q[3]),
        2 * (q[2] * q[3] - q[0] * q[1]),
    )

    private fun rotateBy(p: DoubleArray, rx: Double, ry: Double, rz: Double) {
        val a = sqrt(rx * rx + ry * ry + rz * rz)
        val s = if (a < 1e-9) 0.5 else sin(a / 2) / a
        val c = cos(a / 2); val x = rx * s; val y = ry * s; val z = rz * s
        val w0 = p[0]; val x0 = p[1]; val y0 = p[2]; val z0 = p[3]
        p[0] = w0 * c - x0 * x - y0 * y - z0 * z
        p[1] = w0 * x + x0 * c + y0 * z - z0 * y
        p[2] = w0 * y - x0 * z + y0 * c + z0 * x
        p[3] = w0 * z + x0 * y - y0 * x + z0 * c
        normalise(p)
    }

    private fun normalise(p: DoubleArray) {
        val n = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2] + p[3] * p[3])
        for (i in 0..3) p[i] /= n
    }

    private fun column(p: DoubleArray, x: Double, y: Double, z: Double, out: FloatArray, at: Int) {
        val w = p[0]; val a = p[1]; val b = p[2]; val c = p[3]
        out[at] = ((1 - 2 * (b * b + c * c)) * x + 2 * (a * b - w * c) * y + 2 * (a * c + w * b) * z).toFloat()
        out[at + 1] = (2 * (a * b + w * c) * x + (1 - 2 * (a * a + c * c)) * y + 2 * (b * c - w * a) * z).toFloat()
        out[at + 2] = (2 * (a * c - w * b) * x + 2 * (b * c + w * a) * y + (1 - 2 * (a * a + b * b)) * z).toFloat()
    }

    companion object {
        private const val DEG = PI / 180
        private const val MAX_GAP_S = 0.5
        private const val TILT_KP = 0.5              // 2 s to pull the tilt back to gravity
        private const val TILT_KI = 0.02
        private const val GRAVITY_TOLERANCE_G = 0.1
        const val STILL_S = 0.5
        private const val STILL_GYRO = 1.0 * DEG     // peak-to-peak
        private const val STILL_ACCEL_G = 0.03
        private const val MAX_BIAS = 5 * DEG
        private const val MAX_BIAS_STEP = 1 * DEG

        /** Heading of a world-frame look direction: 0 = -Z, positive = left. */
        fun yawOf(forwardX: Float, forwardZ: Float): Double = atan2(-forwardX.toDouble(), -forwardZ.toDouble())
    }
}
