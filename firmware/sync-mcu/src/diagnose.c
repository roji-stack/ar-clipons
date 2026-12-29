#include "diagnose.h"

#include "lsm6dsox.h"
#include "pico/stdlib.h"
#include "pins.h"

#define HALF_BIT_US 10

// WHO_AM_I over bit-banged SPI, so any pin can take any role.
static uint8_t slow_who_am_i(uint cs, uint sck, uint mosi, uint miso) {
    const uint all[4] = {cs, sck, mosi, miso};
    for (int i = 0; i < 4; i++) {
        gpio_init(all[i]);   // input
        gpio_pull_down(all[i]);
    }
    const uint out[3] = {cs, sck, mosi};
    for (int i = 0; i < 3; i++) {
        gpio_put(out[i], 1);
        gpio_set_dir(out[i], GPIO_OUT);
    }
    busy_wait_us_32(HALF_BIT_US);
    gpio_put(cs, 0);
    busy_wait_us_32(HALF_BIT_US);
    uint16_t tx = 0x8F00, rx = 0;   // read register 0x0F
    for (int i = 0; i < 16; i++) {
        gpio_put(sck, 0);
        gpio_put(mosi, (tx & 0x8000) != 0);
        tx <<= 1;
        busy_wait_us_32(HALF_BIT_US);
        gpio_put(sck, 1);
        rx = (uint16_t)(rx << 1 | gpio_get(miso));
        busy_wait_us_32(HALF_BIT_US);
    }
    gpio_put(cs, 1);
    busy_wait_us_32(HALF_BIT_US);
    return (uint8_t)rx;
}

static uint8_t find_fault(void) {
    // The breakout pulls all four lines up with 10 k, which beats our ~50 k pull-down. Low means not connected.
    static const uint pins[4] = {PIN_CS, PIN_SCK, PIN_MOSI, PIN_MISO};
    for (int i = 0; i < 4; i++) {
        gpio_init(pins[i]);
        gpio_pull_down(pins[i]);
    }
    sleep_ms(1);
    for (int i = 0; i < 4; i++) {
        if (!gpio_get(pins[i])) return (uint8_t)(FAULT_CS_OPEN + i);
    }

    if (slow_who_am_i(PIN_CS, PIN_SCK, PIN_MOSI, PIN_MISO) == LSM6DSOX_ID) return FAULT_NO_ANSWER;   // only fails at speed
    if (slow_who_am_i(PIN_CS, PIN_SCK, PIN_MISO, PIN_MOSI) == LSM6DSOX_ID) return FAULT_SDA_DO_SWAPPED;
    for (int cs = 0; cs < 4; cs++)
        for (int sck = 0; sck < 4; sck++)
            for (int mosi = 0; mosi < 4; mosi++) {
                if (cs == sck || cs == mosi || sck == mosi) continue;
                int miso = 6 - cs - sck - mosi;
                if (slow_who_am_i(pins[cs], pins[sck], pins[mosi], pins[miso]) == LSM6DSOX_ID) return FAULT_OTHER_SWAP;
            }
    return FAULT_NO_ANSWER;
}

uint8_t diagnose_wiring(void) {
    uint8_t fault = find_fault();
    lsm6dsox_bus_init();
    return fault;
}
