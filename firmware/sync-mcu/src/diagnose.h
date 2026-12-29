#pragma once
#include <stdint.h>

// Why the sensor can't be read. The number is also how many times the red LED blinks.
enum {
    FAULT_NONE = 0,
    FAULT_CS_OPEN = 1,
    FAULT_SCL_OPEN = 2,
    FAULT_SDA_OPEN = 3,
    FAULT_DO_OPEN = 4,
    FAULT_SDA_DO_SWAPPED = 5,
    FAULT_OTHER_SWAP = 6,
    FAULT_NO_ANSWER = 7,   // all four wires connected, but no arrangement of them gets an answer
};

// Tests the four data wires. Takes about 20 ms and leaves the SPI bus ready for use.
uint8_t diagnose_wiring(void);
