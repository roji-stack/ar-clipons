#include "lsm6dsox.h"

#include "hardware/spi.h"
#include "pins.h"
#include "pico/stdlib.h"

#define REG_INT1_CTRL 0x0D
#define REG_WHO_AM_I 0x0F
#define REG_CTRL1_XL 0x10
#define REG_CTRL2_G 0x11
#define REG_CTRL3_C 0x12
#define REG_CTRL4_C 0x13
#define REG_STATUS 0x1E
#define REG_OUTX_L_G 0x22   // gyro x,y,z then accel x,y,z: 12 bytes

#define READ 0x80

// The breakout pulls CS up through 10 k behind a diode, so it rises slowly. Without this wait the sensor
// misses the gap between two transfers and runs them together.
static void deselect(void) {
    gpio_put(PIN_CS, 1);
    busy_wait_us_32(5);
}

static void read_regs(uint8_t reg, uint8_t *buf, size_t n) {
    uint8_t cmd = reg | READ;
    gpio_put(PIN_CS, 0);
    spi_write_blocking(IMU_SPI, &cmd, 1);
    spi_read_blocking(IMU_SPI, 0, buf, n);
    deselect();
}

static uint8_t read_reg(uint8_t reg) {
    uint8_t v;
    read_regs(reg, &v, 1);
    return v;
}

static void write_reg(uint8_t reg, uint8_t value) {
    uint8_t out[2] = {reg, value};
    gpio_put(PIN_CS, 0);
    spi_write_blocking(IMU_SPI, out, 2);
    deselect();
}

void lsm6dsox_bus_init(void) {
    gpio_init(PIN_CS);
    gpio_put(PIN_CS, 1);
    gpio_set_dir(PIN_CS, GPIO_OUT);
    spi_init(IMU_SPI, 500 * 1000);         // the breakout's level shifters (10 k pull-ups) are slow
    spi_set_format(IMU_SPI, 8, SPI_CPOL_1, SPI_CPHA_1, SPI_MSB_FIRST);
    gpio_set_function(PIN_SCK, GPIO_FUNC_SPI);
    gpio_set_function(PIN_MOSI, GPIO_FUNC_SPI);
    gpio_set_function(PIN_MISO, GPIO_FUNC_SPI);
    gpio_pull_down(PIN_MISO);             // DO unconnected reads 0x00; connected but idle reads 0xFF
}

uint8_t lsm6dsox_who_am_i(void) { return read_reg(REG_WHO_AM_I); }

bool lsm6dsox_start(void) {
    if (lsm6dsox_who_am_i() != LSM6DSOX_ID) return false;
    write_reg(REG_CTRL3_C, 0x01);         // software reset
    sleep_ms(10);
    write_reg(REG_CTRL3_C, 0x44);         // BDU (no torn samples) + register auto-increment
    write_reg(REG_CTRL4_C, 0x0C);         // I2C off; hold data-ready until the filters settle
    write_reg(REG_INT1_CTRL, 0x02);       // gyro data-ready on INT1, high until the sample is read
    write_reg(REG_CTRL1_XL, 0x68);        // accel 416 Hz, +-4 g
    write_reg(REG_CTRL2_G, 0x68);         // gyro 416 Hz, +-1000 deg/s
    return read_reg(REG_CTRL1_XL) == 0x68 && read_reg(REG_CTRL2_G) == 0x68;
}

bool lsm6dsox_data_ready(void) { return read_reg(REG_STATUS) & 0x02; }

void lsm6dsox_read(int16_t gyro[3], int16_t accel[3]) {
    uint8_t b[12];
    read_regs(REG_OUTX_L_G, b, sizeof b);
    for (int i = 0; i < 3; i++) {
        gyro[i] = (int16_t)(b[2 * i] | b[2 * i + 1] << 8);
        accel[i] = (int16_t)(b[6 + 2 * i] | b[7 + 2 * i] << 8);
    }
}
