// USB stream format, shared by the firmware and the host test. Little-endian.
//
//   A5 5A | type u8 | len u8 | payload[len] | crc16 u16
//
// crc16 is CRC-16/CCITT-FALSE over type, len and payload. Hosts must skip types they don't know.
#pragma once
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#define FW_VERSION 3

#define FRAME_SYNC0 0xA5
#define FRAME_SYNC1 0x5A
#define FRAME_OVERHEAD 6

#define FRAME_IMU 1    // every sample
#define FRAME_INFO 2   // once a second
// 3 is reserved for camera trigger timestamps (Stage 3).

enum { STATE_OK = 0, STATE_NO_IMU = 1, STATE_NO_INT1 = 2 };

typedef struct __attribute__((packed)) {
    uint16_t seq;        // +1 per sample: a gap means data was lost on USB
    uint64_t t_us;       // RP2040 time of the data-ready edge
    int16_t gyro[3];     // raw, sensor axes
    int16_t accel[3];
} imu_payload_t;

typedef struct __attribute__((packed)) {
    uint8_t fw_version;
    uint8_t state;           // STATE_*
    uint8_t who_am_i;        // as read; 0x6C is an LSM6DSOX
    uint8_t fault;           // FAULT_* from diagnose.h while state is STATE_NO_IMU
    uint16_t odr_hz;         // nominal
    uint32_t gyro_udps_lsb;  // micro-degrees/s per LSB
    uint32_t accel_ug_lsb;   // micro-g per LSB
    uint32_t samples;        // since boot
    uint32_t polled;         // samples read without an INT1 edge: should stay near 0
} info_payload_t;

static inline uint16_t crc16(const uint8_t *p, size_t n) {
    uint16_t crc = 0xFFFF;
    while (n--) {
        crc ^= (uint16_t)(*p++ << 8);
        for (int i = 0; i < 8; i++) crc = (crc & 0x8000) ? (uint16_t)((crc << 1) ^ 0x1021) : (uint16_t)(crc << 1);
    }
    return crc;
}

// Writes a complete frame to out (len + FRAME_OVERHEAD bytes) and returns its size.
static inline size_t frame_build(uint8_t *out, uint8_t type, const void *payload, uint8_t len) {
    out[0] = FRAME_SYNC0;
    out[1] = FRAME_SYNC1;
    out[2] = type;
    out[3] = len;
    memcpy(out + 4, payload, len);
    uint16_t crc = crc16(out + 2, (size_t)len + 2);
    out[4 + len] = (uint8_t)crc;
    out[5 + len] = (uint8_t)(crc >> 8);
    return (size_t)len + FRAME_OVERHEAD;
}
