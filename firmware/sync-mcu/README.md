# Head tracker firmware (XIAO RP2040)

Timestamps every LSM6DSOX sample on its data-ready edge and streams it over USB serial at 416 Hz.
The camera trigger (Stage 3) isn't in yet.

## Wiring

Both boards need their header pins soldered. Wire with USB unplugged.

| XIAO | LSM6DSOX (Adafruit #4438) |
|---|---|
| 3V3 | VIN |
| GND | GND |
| D7 | CS |
| D8 | SCL |
| D9 | DO |
| D10 | SDA |
| D1 | INT1 |

Lay the sensor flat, chip side up, with its printed Y arrow pointing the way you look.

## Flash

1. Hold the XIAO's **B** (boot) button while plugging it into the computer. A drive called `RPI-RP2` appears.
2. Copy `sync_mcu.uf2` onto it. It restarts by itself.

| LED | Meaning |
|---|---|
| Green, blinking | Working |
| Red | Sensor not found: check power and the four data wires. It retries every second |
| Blue | Sensor works but INT1 is silent: check D1. Runs at about 50 Hz meanwhile |

`python3 tools/imu_check.py` (needs `pip install pyserial`) prints live readings on a computer.
At rest expect about 416 Hz, `turn` within a few deg/s of zero, and 1.00 g total.

## Build

Needs `arm-none-eabi-gcc`, CMake, and pico-sdk 1.5.1 with its tinyusb submodule.

```bash
cmake -B build -DPICO_SDK_PATH=/path/to/pico-sdk && cmake --build build
```

The stream format is in `src/protocol.h`. Decoders: `tools/imu_check.py` and the app's `TrackerProtocol.kt`.
