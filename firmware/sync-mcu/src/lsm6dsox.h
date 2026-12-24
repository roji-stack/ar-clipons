#pragma once
#include <stdbool.h>
#include <stdint.h>

// Fixed configuration: 416 Hz, +-1000 deg/s, +-4 g, data-ready on INT1.
#define LSM6DSOX_ID 0x6C
#define LSM6DSOX_ODR_HZ 416
#define LSM6DSOX_GYRO_UDPS_LSB 35000
#define LSM6DSOX_ACCEL_UG_LSB 122

void lsm6dsox_bus_init(void);
uint8_t lsm6dsox_who_am_i(void);
// Resets and configures the sensor. False if it isn't there or didn't take the settings.
bool lsm6dsox_start(void);
bool lsm6dsox_data_ready(void);
void lsm6dsox_read(int16_t gyro[3], int16_t accel[3]);
