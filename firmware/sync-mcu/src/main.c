// Head tracker firmware: timestamps LSM6DSOX samples on the data-ready edge and streams them over USB serial.
// LED: red blinks = sensor not readable, count them (see diagnose.h), blue = sensor found but INT1 is silent, green blink = working.
#include "diagnose.h"
#include "hardware/sync.h"
#include "lsm6dsox.h"
#include "pico/stdio/driver.h"
#include "pico/stdio_usb.h"
#include "pico/stdlib.h"
#include "pins.h"
#include "protocol.h"

#define INT1_SILENT_US 100000   // about 40 missed samples
#define POLL_AFTER_US 20000

static volatile uint64_t edge_us;
static volatile bool edge_pending;

static void on_int1(uint gpio, uint32_t events) {
    (void)gpio; (void)events;
    edge_us = time_us_64();
    edge_pending = true;
}

static bool take_edge(uint64_t *t) {
    uint32_t irq = save_and_disable_interrupts();
    bool pending = edge_pending;
    *t = edge_us;
    edge_pending = false;
    restore_interrupts(irq);
    return pending;
}

static void send(uint8_t type, const void *payload, uint8_t len) {
    if (!stdio_usb_connected()) return;
    uint8_t frame[64];
    size_t n = frame_build(frame, type, payload, len);
    stdio_usb.out_chars((const char *)frame, (int)n);   // raw: printf would rewrite 0x0A bytes
}

static void led_init(uint pin) {
    gpio_init(pin);
    gpio_put(pin, 1);
    gpio_set_dir(pin, GPIO_OUT);
}

// Blinks red `fault` times, then pauses.
static bool red_on(uint8_t fault, uint64_t now) {
    static uint8_t shown;
    static uint64_t since;
    if (fault != shown) {
        shown = fault;
        since = now;
    }
    uint32_t step = (uint32_t)((now - since) / 300000) % (2u * fault + 6);
    return step < 2u * fault && step % 2 == 0;
}

static void show_state(uint8_t state, uint8_t fault, uint64_t now) {
    bool blink = (now / 500000) & 1;
    gpio_put(PIN_LED_RED, !(state == STATE_NO_IMU && red_on(fault, now)));
    gpio_put(PIN_LED_BLUE, state != STATE_NO_INT1);
    gpio_put(PIN_LED_GREEN, !(state == STATE_OK && blink));
}

int main(void) {
    stdio_init_all();
    led_init(PIN_LED_RED);
    led_init(PIN_LED_GREEN);
    led_init(PIN_LED_BLUE);

    // INT1 must be low while the sensor powers up, or it selects its I3C mode.
    gpio_init(PIN_INT1);
    gpio_pull_down(PIN_INT1);
    lsm6dsox_bus_init();
    sleep_ms(20);
    gpio_set_irq_enabled_with_callback(PIN_INT1, GPIO_IRQ_EDGE_RISE, true, on_int1);

    bool running = false;
    uint8_t who = 0, fault = FAULT_NONE;
    uint16_t seq = 0;
    uint32_t samples = 0, polled = 0;
    uint64_t last_edge = 0, last_sample = 0, next_info = 0;

    while (true) {
        uint64_t now = time_us_64();

        if (now >= next_info) {
            next_info = now + 1000000;
            who = lsm6dsox_who_am_i();
            if (who != LSM6DSOX_ID) running = false;
            if (!running && lsm6dsox_start()) {   // also recovers from a loose wire
                running = true;
                last_edge = last_sample = time_us_64();
            }
            fault = running ? FAULT_NONE : diagnose_wiring();
            info_payload_t info = {
                .fw_version = FW_VERSION,
                .state = !running ? STATE_NO_IMU
                    : time_us_64() - last_edge > INT1_SILENT_US ? STATE_NO_INT1 : STATE_OK,
                .who_am_i = who,
                .fault = fault,
                .odr_hz = LSM6DSOX_ODR_HZ,
                .gyro_udps_lsb = LSM6DSOX_GYRO_UDPS_LSB,
                .accel_ug_lsb = LSM6DSOX_ACCEL_UG_LSB,
                .samples = samples,
                .polled = polled,
            };
            send(FRAME_INFO, &info, sizeof info);
        }

        if (running) {
            uint64_t t;
            bool ready = take_edge(&t);
            if (ready) {
                last_edge = t;
            } else {
                now = time_us_64();
                // No edge for a while: INT1 is unwired, or its line was already high when we armed it.
                if (now - last_sample > POLL_AFTER_US && lsm6dsox_data_ready()) {
                    ready = true;
                    t = now;
                    polled++;
                }
            }
            if (ready) {
                imu_payload_t s = {.seq = seq++, .t_us = t};
                int16_t gyro[3], accel[3];
                lsm6dsox_read(gyro, accel);
                memcpy(s.gyro, gyro, sizeof gyro);
                memcpy(s.accel, accel, sizeof accel);
                last_sample = t;
                samples++;
                send(FRAME_IMU, &s, sizeof s);
            }
        }

        now = time_us_64();
        show_state(!running ? STATE_NO_IMU : now - last_edge > INT1_SILENT_US && now > last_edge ? STATE_NO_INT1 : STATE_OK, fault, now);
    }
}
