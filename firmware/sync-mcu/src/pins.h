// XIAO RP2040 wiring. Keep in step with docs/architecture.md.
#pragma once
#include "hardware/spi.h"

#define IMU_SPI spi0
#define PIN_CS 1     // D7  -> CS
#define PIN_SCK 2    // D8  -> SCL
#define PIN_MOSI 3   // D10 -> SDA
#define PIN_MISO 4   // D9  -> DO
#define PIN_INT1 27  // D1  -> INT1

// On-board RGB LED, active low.
#define PIN_LED_RED 17
#define PIN_LED_GREEN 16
#define PIN_LED_BLUE 25
