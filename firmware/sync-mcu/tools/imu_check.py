#!/usr/bin/env python3
"""Live check of the head tracker over USB.   pip install pyserial;   python imu_check.py [port]"""
import math
import struct
import sys
import time

FRAME_IMU, FRAME_INFO = 1, 2
STATES = {
    0: "OK",
    1: "SENSOR NOT FOUND",
    2: "INT1 SILENT: check the INT1 -> D1 wire",
}


FAULTS = {
    1: "CS wire not connected (sensor CS -> XIAO D7)",
    2: "SCL wire not connected (sensor SCL -> XIAO D8)",
    3: "SDA wire not connected (sensor SDA -> XIAO D10)",
    4: "DO wire not connected (sensor DO -> XIAO D9)",
    5: "SDA and DO are swapped",
    6: "the data wires are in the wrong order",
    7: "wires connected but no valid answer",
}


def crc16(data):
    crc = 0xFFFF
    for b in data:
        crc ^= b << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x1021 if crc & 0x8000 else crc << 1) & 0xFFFF
    return crc


class Parser:
    """Feed it bytes in any chunking; yields (type, payload). Resynchronises after damage."""

    def __init__(self):
        self.buf = bytearray()
        self.bad = 0

    def feed(self, data):
        self.buf += data
        while True:
            i = self.buf.find(b"\xa5\x5a")
            if i < 0:
                del self.buf[:max(0, len(self.buf) - 1)]
                return
            del self.buf[:i]
            if len(self.buf) < 4 or len(self.buf) < self.buf[3] + 6:
                return
            n = self.buf[3]
            body, crc = self.buf[2:4 + n], struct.unpack_from("<H", self.buf, 4 + n)[0]
            if crc16(body) != crc:
                self.bad += 1
                del self.buf[:2]
                continue
            del self.buf[:n + 6]
            yield body[0], bytes(body[2:])


def decode_imu(p):
    v = struct.unpack("<HQ6h", p)
    return {"seq": v[0], "t_us": v[1], "gyro": v[2:5], "accel": v[5:8]}


def decode_info(p):
    keys = ("fw", "state", "who", "fault", "odr", "gyro_udps", "accel_ug", "samples", "polled")
    return dict(zip(keys, struct.unpack("<4BH4I", p)))


def find_port():
    from serial.tools import list_ports
    ports = [p.device for p in list_ports.comports() if p.vid == 0x2E8A]
    if not ports:
        sys.exit("No XIAO found. Is it plugged in with a data cable, and is the firmware on it?")
    return ports[0]


def main():
    try:
        import serial
    except ImportError:
        sys.exit("Run this first:  pip install pyserial")
    port = sys.argv[1] if len(sys.argv) > 1 else find_port()
    print(f"Reading {port}, Ctrl+C to stop")
    parser, info = Parser(), None
    samples, lost, prev, shown = [], 0, None, time.time()
    with serial.Serial(port, 115200, timeout=0.05) as s:
        s.dtr = True
        while True:
            for kind, payload in parser.feed(s.read(512)):
                if kind == FRAME_INFO:
                    info = decode_info(payload)
                elif kind == FRAME_IMU:
                    m = decode_imu(payload)
                    if prev is not None:
                        lost += (m["seq"] - prev["seq"] - 1) & 0xFFFF
                    prev = m
                    samples.append(m)
            now = time.time()
            if now - shown < 0.5:
                continue
            shown = now
            if info is None:
                print("no data yet...")
                continue
            line = f"{STATES.get(info['state'], info['state'])}  id=0x{info['who']:02X}"
            if info["state"] == 1 and info["fault"]:
                line += f"  fault {info['fault']}: {FAULTS.get(info['fault'], 'unknown')}"
            if len(samples) > 1:
                dt = [b["t_us"] - a["t_us"] for a, b in zip(samples, samples[1:])]
                hz = 1e6 * len(dt) / max(1, sum(dt))
                g = [sum(m["gyro"][i] for m in samples) / len(samples) * info["gyro_udps"] / 1e6 for i in range(3)]
                a = [sum(m["accel"][i] for m in samples) / len(samples) * info["accel_ug"] / 1e6 for i in range(3)]
                line += (f"  {hz:5.0f} Hz (gap {min(dt)}-{max(dt)} us)"
                         f"  turn {g[0]:+7.1f} {g[1]:+7.1f} {g[2]:+7.1f} deg/s"
                         f"  accel {a[0]:+5.2f} {a[1]:+5.2f} {a[2]:+5.2f} = {math.hypot(*a):4.2f} g"
                         f"  lost {lost} bad {parser.bad}")
            print(line)
            samples = samples[-1:]


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
