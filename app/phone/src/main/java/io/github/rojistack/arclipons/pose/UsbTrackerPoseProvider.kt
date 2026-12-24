package io.github.rojistack.arclipons.pose

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlin.math.PI

/**
 * Stage 2 pose source: head rotation (3DoF) from the XIAO RP2040 + LSM6DSOX over USB serial.
 * [start]/[stop] on the UI thread, a reader thread runs the filter, the rest is on the GL thread.
 */
class UsbTrackerPoseProvider(private val context: Context) : PoseProvider {

    private val usb = context.getSystemService(UsbManager::class.java)
    private var reader: Reader? = null

    private val lock = Any()
    private val filter = ImuFilter()          // guarded by lock
    private var sampleUs = 0L                 // guarded by lock
    @Volatile private var lastSampleMs = 0L
    @Volatile private var problem: String? = null
    @Volatile private var rateHz = 0
    @Volatile private var lost = 0

    private val pose = HeadPose()
    private var homeYaw = 0.0

    /** True while samples are arriving. */
    val streaming get() = lastSampleMs != 0L && SystemClock.elapsedRealtime() - lastSampleMs < STREAM_TIMEOUT_MS

    /** What is wrong with a plugged-in tracker, or null. */
    val fault: String? get() = problem

    override val status: String
        get() {
            val calibrated = synchronized(lock) { filter.calibrated }
            return "IMU 3DoF $rateHz Hz" +
                (if (lost > 0) ", $lost lost" else "") +
                (if (!calibrated) ", hold it still to calibrate" else "") +
                (problem?.let { " ($it)" } ?: "")
        }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> connect(askPermission = true)
                ACTION_PERMISSION -> {
                    connect(askPermission = false)
                    if (reader?.isAlive != true && findDevice() != null) problem = "USB permission denied, replug to retry"
                }
            }
        }
    }

    fun start() {
        val f = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply { addAction(ACTION_PERMISSION) }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") context.registerReceiver(receiver, f)
        connect(askPermission = true)
    }

    fun stop() {
        context.unregisterReceiver(receiver)
        reader?.running = false
    }

    private fun findDevice(): UsbDevice? =
        usb.deviceList.values.firstOrNull { it.vendorId == VENDOR_ID && it.productId == PRODUCT_ID }

    private fun connect(askPermission: Boolean) {
        val device = findDevice() ?: return
        val old = reader
        if (old != null && old.running && old.isAlive) return
        if (usb.hasPermission(device)) {
            problem = null
            reader = Reader(device, old).also { it.start() }
        } else if (askPermission) {
            val intent = Intent(ACTION_PERMISSION).setPackage(context.packageName)
            // Mutable because the system adds the answer to it.
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            usb.requestPermission(device, PendingIntent.getBroadcast(context, 0, intent, flags))
        }
    }

    /** GL thread: continue from where the previous pose source left off, so windows don't jump. */
    fun alignTo(from: HeadPose) {
        val f = FloatArray(3)
        from.forward(f)
        homeYaw = ImuFilter.yawOf(f[0], f[2])
        for (i in 12..14) pose.headToWorld[i] = from.headToWorld[i]
        recentre()
    }

    /** GL thread: call the current look direction "straight ahead" again. Undoes heading drift. */
    fun recentre() = synchronized(lock) { filter.recentre(homeYaw) }

    override fun update(): HeadPose {
        synchronized(lock) {
            pose.tracking = streaming && filter.ready
            if (pose.tracking) {
                filter.rotation(pose.headToWorld, PREDICT_S)
                pose.timestampNs = sampleUs * 1000
                pose.everTracked = true
            }
        }
        return pose
    }

    private inner class Reader(private val device: UsbDevice, private val previous: Reader?) : Thread("usb-tracker") {
        @Volatile var running = true

        // Defaults match the firmware; its info message, sent first, is authoritative.
        private var gyroScale = 35_000 * 1e-6 * PI / 180
        private var accelScale = 122 * 1e-6
        private val gyro = DoubleArray(3)
        private val accel = DoubleArray(3)
        private var prevSeq = -1
        private var rateStartUs = 0L
        private var rateCount = 0

        private val protocol = TrackerProtocol(::onSample, ::onInfo)

        override fun run() {
            previous?.join()
            lost = 0
            while (running && usb.deviceList.containsKey(device.deviceName)) {
                try {
                    session()
                } catch (e: Exception) {   // the USB stack throws assorted types when unplugged mid-call
                    Log.w(TAG, "USB session ended", e)
                }
                if (running) sleep(RETRY_MS)
            }
            running = false
            problem = null
        }

        private fun session() {
            val connection = usb.openDevice(device) ?: run { problem = "can't open USB device"; return }
            try {
                val interfaces = (0 until device.interfaceCount).map(device::getInterface)
                val control = interfaces.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_COMM }
                val data = interfaces.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA }
                val input: UsbEndpoint? = data?.let { d ->
                    (0 until d.endpointCount).map(d::getEndpoint).firstOrNull { it.direction == UsbConstants.USB_DIR_IN }
                }
                if (control == null || input == null ||
                    !connection.claimInterface(control, true) || !connection.claimInterface(data, true)
                ) { problem = "USB serial not available"; return }

                fun setDtr(on: Boolean) =
                    connection.controlTransfer(0x21, SET_CONTROL_LINE_STATE, if (on) 1 else 0, control.id, null, 0, 500)
                setDtr(true)   // the firmware only sends while this is set
                val buf = ByteArray(512)
                var lastDataMs = SystemClock.elapsedRealtime()
                while (running) {
                    val n = connection.bulkTransfer(input, buf, buf.size, 500)
                    val now = SystemClock.elapsedRealtime()
                    if (n > 0) {
                        lastDataMs = now
                        protocol.feed(buf, n)
                    } else if (now - lastDataMs > SILENT_MS) {
                        problem = "tracker not responding"
                        return
                    } else if (n < 0) {
                        sleep(10)   // fails instantly once unplugged; don't spin
                    }
                }
                setDtr(false)
            } finally {
                connection.close()
            }
        }

        private fun onInfo(i: TrackerProtocol.Info) {
            gyroScale = i.gyroUdpsPerLsb * 1e-6 * PI / 180
            accelScale = i.accelUgPerLsb * 1e-6
            problem = when (i.state) {
                TrackerProtocol.STATE_OK -> null
                TrackerProtocol.STATE_NO_IMU -> "sensor not found, check its wires"
                TrackerProtocol.STATE_NO_INT1 -> "INT1 wire silent, slow mode"
                else -> "tracker state ${i.state}"
            }
        }

        private fun onSample(s: TrackerProtocol.Sample) {
            if (prevSeq >= 0) lost += (s.seq - prevSeq - 1) and 0xFFFF
            prevSeq = s.seq
            for (k in 0..2) { gyro[k] = s.gyro[k] * gyroScale; accel[k] = s.accel[k] * accelScale }
            synchronized(lock) {
                filter.add(s.tUs, gyro, accel)
                sampleUs = s.tUs
            }
            lastSampleMs = SystemClock.elapsedRealtime()
            if (rateCount++ == 0) rateStartUs = s.tUs
            else if (s.tUs - rateStartUs >= 1_000_000) {
                rateHz = ((rateCount - 1) * 1e6 / (s.tUs - rateStartUs) + 0.5).toInt()
                rateCount = 0
            }
        }
    }

    private companion object {
        const val TAG = "UsbTracker"
        const val ACTION_PERMISSION = "io.github.rojistack.arclipons.USB_PERMISSION"
        // Raspberry Pi's ID for the pico-sdk USB serial port, which the firmware uses.
        const val VENDOR_ID = 0x2E8A
        const val PRODUCT_ID = 0x000A
        const val SET_CONTROL_LINE_STATE = 0x22
        const val STREAM_TIMEOUT_MS = 1000L
        const val SILENT_MS = 3000L
        const val RETRY_MS = 1000L
        /** Rough USB + render + scan-out delay to look ahead. Tune on the glasses: too high overshoots. */
        const val PREDICT_S = 0.020
    }
}
