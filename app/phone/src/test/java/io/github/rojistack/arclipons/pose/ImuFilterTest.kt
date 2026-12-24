package io.github.rojistack.arclipons.pose

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImuFilterTest {
    private val deg = PI / 180
    private val random = java.util.Random(1)
    private val filter = ImuFilter()
    private val m = FloatArray(16)
    private var t = 0L

    /** Feeds [s] seconds at 416 Hz. [f] gives rate (deg/s) and gravity (g) at time 0..s. */
    private fun run(s: Double, bias: DoubleArray = DoubleArray(3), noise: Double = 0.0, f: (Double) -> Pair<DoubleArray, DoubleArray>) {
        val n = (s * 416).toInt()
        for (i in 0 until n) {
            t += 2404
            val (g, a) = f((i + 0.5) / 416)
            filter.add(t,
                DoubleArray(3) { (g[it] + bias[it] + noise * 0.05 * random.nextGaussian()) * deg },
                DoubleArray(3) { a[it] + noise * 0.002 * random.nextGaussian() })
        }
    }

    private fun v(x: Double, y: Double, z: Double) = doubleArrayOf(x, y, z)
    private val flat = v(0.0, 0.0, 1.0)
    private fun rest(s: Double) = run(s) { v(0.0, 0.0, 0.0) to flat }
    private fun read() = m.also { filter.rotation(it, 0.0) }
    private fun forward() = read().let { v(-it[8].toDouble(), -it[9].toDouble(), -it[10].toDouble()) }
    private fun up() = read().let { v(it[4].toDouble(), it[5].toDouble(), it[6].toDouble()) }
    private fun near(x: Double, y: Double, z: Double, got: DoubleArray, tol: Double = 0.02) {
        val d = sqrt((x - got[0]).let { it * it } + (y - got[1]).let { it * it } + (z - got[2]).let { it * it })
        assertTrue("expected ($x, $y, $z) got ${got.toList()}", d < tol)
    }

    @Test fun flatAndStillLooksStraightAhead() {
        rest(1.0)
        near(0.0, 0.0, -1.0, forward())
        near(0.0, 1.0, 0.0, up())
    }

    @Test fun turningLeftLooksLeft() {
        rest(1.0)
        run(1.0) { v(0.0, 0.0, 90.0) to flat }
        near(-1.0, 0.0, 0.0, forward())
        near(0.0, 1.0, 0.0, up())
    }

    @Test fun tiltingBackLooksUp() {
        rest(1.0)
        run(1.0) { v(30.0, 0.0, 0.0) to v(0.0, sin(30 * deg * it), cos(30 * deg * it)) }
        near(0.0, 0.5, -cos(30 * deg), forward())
    }

    @Test fun rollingRightLeansRight() {
        rest(1.0)
        run(1.0) { v(0.0, 30.0, 0.0) to v(-sin(30 * deg * it), 0.0, cos(30 * deg * it)) }
        near(0.5, cos(30 * deg), 0.0, up())
        near(0.0, 0.0, -1.0, forward())
    }

    @Test fun startsLevelInAnyOrientation() {
        for (a in listOf(v(0.0, 0.0, -1.0), v(1.0, 0.0, 0.0), v(0.0, 1.0, 0.0), v(0.0, -1.0, 0.0), v(0.6, 0.0, 0.8))) {
            val f = ImuFilter()
            f.add(1000, v(0.0, 0.0, 0.0), a)
            f.rotation(m, 0.0)
            // Measured up, taken from sensor to head axes (x, z, -y), must land on world +Y.
            for (row in 0..2) {
                val w = m[row] * a[0] + m[4 + row] * a[2] + m[8 + row] * -a[1]
                assertEquals("row $row for ${a.toList()}", if (row == 1) 1.0 else 0.0, w, 1e-5)
            }
        }
    }

    @Test fun learnsGyroOffsetThenHoldsHeading() {
        val bias = v(1.0, -0.8, 1.2)
        run(2.0, bias, 1.0) { v(0.0, 0.0, 0.0) to flat }
        assertTrue(filter.calibrated)
        filter.recentre(0.0)
        // Never quite still again, like a head: no further help from the stillness check.
        run(60.0, bias, 1.0) { v(0.0, 0.0, 20 * cos(6 * it)) to flat }
        val f = forward()
        assertTrue("heading drift ${asin(-f[0]) / deg} deg/min", abs(asin(-f[0]) / deg) < 5)
        assertTrue("tilt ${asin(f[1]) / deg}", abs(asin(f[1]) / deg) < 1)
    }

    @Test fun slowTurnIsNotMistakenForOffset() {
        rest(2.0)
        run(10.0) { v(0.0, 0.0, 3.0) to flat }
        near(-sin(30 * deg), 0.0, -cos(30 * deg), forward())
    }

    @Test fun movementBlocksCalibration() {
        run(3.0) { v(20 * sin(9 * it), 0.0, 0.0) to flat }
        assertFalse(filter.calibrated)
    }

    @Test fun shakingDoesNotTiltTheView() {
        rest(1.0)
        run(5.0) { v(0.0, 0.0, 0.0) to v(0.5 * sin(12 * it), 0.0, 1.0) }
        near(0.0, 1.0, 0.0, up(), 0.03)
    }

    @Test fun recentreSetsHeadingOnly() {
        rest(1.0)
        run(1.0) { v(0.0, 0.0, 50.0) to flat }
        filter.recentre(0.0)
        near(0.0, 0.0, -1.0, forward())
        filter.recentre(PI / 2)
        near(-1.0, 0.0, 0.0, forward())
        assertEquals(PI / 2, ImuFilter.yawOf(-1f, 0f), 1e-6)
    }

    @Test fun gapKeepsHeadingAndRelevels() {
        rest(1.0)
        run(1.0) { v(0.0, 0.0, 90.0) to flat }
        t += 5_000_000
        rest(0.5)
        near(-1.0, 0.0, 0.0, forward())
    }

    @Test fun predictionLeadsTheMotion() {
        rest(1.0)
        run(1.0) { v(0.0, 0.0, 45.0) to flat }
        filter.rotation(m, 0.1)
        assertEquals(sin(49.5 * deg), m[8].toDouble(), 0.01)
    }
}
