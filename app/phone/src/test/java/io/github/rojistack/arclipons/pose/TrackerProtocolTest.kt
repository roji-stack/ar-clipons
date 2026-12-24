package io.github.rojistack.arclipons.pose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** tracker-sim.bin is output of the real firmware running in an RP2040 emulator with a fake LSM6DSOX. */
class TrackerProtocolTest {
    private val stream = javaClass.getResourceAsStream("/tracker-sim.bin")!!.readBytes()
    private val seqs = mutableListOf<Int>()
    private val times = mutableListOf<Long>()
    private var values = listOf<Int>()
    private val infos = mutableListOf<TrackerProtocol.Info>()
    private val protocol = TrackerProtocol(
        { seqs += it.seq; times += it.tUs; values = it.gyro.toList() + it.accel.toList() }, { infos += it })

    private fun feed(data: ByteArray, chunk: Int) {
        for (from in data.indices step chunk) {
            val part = data.copyOfRange(from, minOf(from + chunk, data.size))
            protocol.feed(part, part.size)
        }
    }

    @Test fun decodesFirmwareOutputInAnyChunking() {
        for (chunk in listOf(1, 28, 64, 512, stream.size)) {
            seqs.clear(); times.clear(); infos.clear()
            TrackerProtocol({ seqs += it.seq; times += it.tUs; values = it.gyro.toList() + it.accel.toList() }, { infos += it })
                .let { p -> for (f in stream.indices step chunk) stream.copyOfRange(f, minOf(f + chunk, stream.size)).let { p.feed(it, it.size) } }
            assertEquals((0 until seqs.size).toList(), seqs)
            assertTrue(seqs.size > 130)
            assertTrue(times.zipWithNext { a, b -> b - a }.all { it in 2400..2407 })
            // The fake sensor counts samples down on gyro Y; the rest is constant.
            assertEquals(listOf(2570, -seqs.size, 1234, 0, -100, 8197), values)
            assertEquals(TrackerProtocol.Info(1, 0, 0x6C, 416, 35000, 122, 0, 0), infos.single())
        }
    }

    @Test fun recoversFromDamageAndMidStreamStart() {
        val damaged = stream.copyOfRange(17, stream.size)
        damaged[1000] = (damaged[1000].toInt() xor 0x40).toByte()
        feed(damaged, 64)
        val missing = seqs.zipWithNext { a, b -> b - a - 1 }.sum()
        assertEquals(1, missing)
        assertTrue(protocol.badFrames >= 1)
    }
}
