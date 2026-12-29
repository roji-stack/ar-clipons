# Head tracker firmware (XIAO RP2040)

Timestamps every LSM6DSOX sample on its data-ready edge and streams it over USB serial at 416 Hz.
The camera trigger (Stage 3) isn't in yet.

## Wiring

Both boards need their header pins soldered. Wire with USB unplugged.

Use only the sensor's **9-pin row** (`VIN 3Vo GND SCL SDA DO CS I1 I2`), listed here in order. The 5-pin row
(`SCX SDX CS DO GND`) also has a DO and a CS, but those belong to a separate auxiliary bus and don't work here.

| LSM6DSOX (Adafruit #4438) | XIAO |
|---|---|
| VIN | 3V3 |
| 3Vo | not used |
| GND | GND |
| SCL | D8 |
| SDA | D10 |
| DO | D9 |
| CS | D7 |
| I1 (INT1) | D1 |
| I2 (INT2) | not used |

Lay the sensor flat, chip side up, with its printed Y arrow pointing the way you look.

## Flash

1. Hold the XIAO's **B** (boot) button while plugging it into the computer. A drive called `RPI-RP2` appears.
2. Copy `sync_mcu.uf2` onto it. It restarts by itself.

The XIAO also has a separate red power light that is always on, and the sensor has a green one.

| Status LED | Meaning |
|---|---|
| Green, blinking | Working |
| Red blinks, then a pause | The sensor can't be read: count the blinks. It rechecks every second |
| 1 blink | CS → D7 not connected |
| 2 blinks | SCL → D8 not connected |
| 3 blinks | SDA → D10 not connected |
| 4 blinks | DO → D9 not connected |
| 5 blinks | SDA and DO are swapped |
| 6 blinks | The data wires are in some other wrong order |
| 7 blinks | All four are connected but the sensor doesn't answer: check that DO and CS are on the 9-pin row |
| Blue | Sensor works but INT1 is silent: check D1. Runs at about 50 Hz meanwhile |

`python3 tools/imu_check.py` (needs `pip install pyserial`) prints live readings on a computer.
At rest expect about 416 Hz, `turn` within a few deg/s of zero, and 1.00 g total.

## Build

Needs `arm-none-eabi-gcc`, CMake, and pico-sdk 1.5.1 with its tinyusb submodule.

```bash
cmake -B build -DPICO_SDK_PATH=/path/to/pico-sdk && cmake --build build
```

The stream format is in `src/protocol.h`. Decoders: `tools/imu_check.py` and the app's `TrackerProtocol.kt`.
