package io.github.rojistack.arclipons.pose

/** Decodes the head tracker's USB stream. Format: firmware/sync-mcu/src/protocol.h. Plain JVM code, unit tested. */
class TrackerProtocol(
    private val onSample: (Sample) -> Unit,
    private val onInfo: (Info) -> Unit,
) {
    /** One IMU reading in raw sensor axes and units. The same object is reused for every callback. */
    class Sample {
        var seq = 0
        var tUs = 0L
        val gyro = IntArray(3)
        val accel = IntArray(3)
    }

    data class Info(
        val firmware: Int, val state: Int, val whoAmI: Int, val odrHz: Int,
        val gyroUdpsPerLsb: Long, val accelUgPerLsb: Long, val samples: Long, val polled: Long,
    )

    /** Frames dropped because their checksum was wrong. */
    var badFrames = 0
        private set

    private val buf = ByteArray(1024)
    private var len = 0
    private val sample = Sample()

    /** Accepts bytes in any chunking. After damaged data it picks up again at the next good frame. */
    fun feed(data: ByteArray, count: Int) {
        var from = 0
        while (from < count) {
            val n = minOf(count - from, buf.size - len)
            data.copyInto(buf, len, from, from + n)
            len += n; from += n
            parse()   // always leaves room: a frame is at most 261 bytes
        }
    }

    private fun parse() {
        var i = 0
        while (len - i >= OVERHEAD) {
            if (u8(i) != 0xA5 || u8(i + 1) != 0x5A) { i++; continue }
            val n = u8(i + 3)
            if (len - i < n + OVERHEAD) break
            if (crc16(i + 2, n + 2) != u16(i + 4 + n)) { badFrames++; i += 2; continue }
            dispatch(u8(i + 2), i + 4, n)
            i += n + OVERHEAD
        }
        buf.copyInto(buf, 0, i, len)
        len -= i
    }

    private fun dispatch(type: Int, p: Int, n: Int) {
        if (type == TYPE_IMU && n >= 22) {
            sample.seq = u16(p)
            sample.tUs = u32(p + 2) or (u32(p + 6) shl 32)
            for (k in 0..2) {
                sample.gyro[k] = u16(p + 10 + 2 * k).toShort().toInt()
                sample.accel[k] = u16(p + 16 + 2 * k).toShort().toInt()
            }
            onSample(sample)
        } else if (type == TYPE_INFO && n >= 22) {
            onInfo(Info(u8(p), u8(p + 1), u8(p + 2), u16(p + 4), u32(p + 6), u32(p + 10), u32(p + 14), u32(p + 18)))
        }
    }

    private fun u8(i: Int) = buf[i].toInt() and 0xFF
    private fun u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
    private fun u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16)

    private fun crc16(from: Int, n: Int): Int {
        var crc = 0xFFFF
        for (i in from until from + n) {
            crc = crc xor (u8(i) shl 8)
            repeat(8) { crc = (if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1) and 0xFFFF }
        }
        return crc
    }

    companion object {
        const val STATE_OK = 0
        const val STATE_NO_IMU = 1
        const val STATE_NO_INT1 = 2
        private const val TYPE_IMU = 1
        private const val TYPE_INFO = 2
        private const val OVERHEAD = 6
    }
}
