# Architecture

## Signal path

**Prototype (decided 2026-12-29):** a ready-made USB-C adapter near the phone splits video to the glasses from two USB data
ports (camera, XIAO), so 2-3 thin cables go to the head. The single-cable design below, with a hand-wired pass-through
board, is a later option.

| Link | Signals | Notes |
|---|---|---|
| Phone → clip (one cable) | USB-C: 2 DP lanes (DP Alt Mode), USB 2.0 D+/D−, VBUS, CC, SBU | Pixel 9a supports DP Alt Mode out |
| Pass-through board | DP lanes, CC, SBU, VBUS wired straight from the male to the female breakout | D+/D− are cut and sent to the hub upstream port instead |
| Hub (FE1.1S) downstream | Port 1: donor glasses USB 2.0 (its own IMU/HID, unused for tracking) · Port 2: Arducam B0332 UVC · Port 3: XIAO RP2040 | USB 2.0 high speed, 480 Mb/s shared |
| XIAO RP2040 → LSM6DSOX | SPI0 + INT1 data-ready | IMU at 416 Hz |
| XIAO RP2040 → camera | Trigger pulse on pad F (ground on G) | Camera captures on each pulse; MCU logs pulse time |

## Timing

The RP2040 is the single clock. It:

1. Fires the camera trigger at a fixed rate (e.g. 30 Hz) and records each trigger's timestamp (µs).
2. Timestamps every IMU sample on the INT1 data-ready edge.
3. Streams both streams to the phone over USB (CDC or vendor bulk).

The phone pairs each UVC frame with its trigger timestamp by sequence number, so VIO sees camera and IMU on one timebase.

## USB bandwidth (worst case)

| Device | Rate |
|---|---|
| OV9281 1280×800 MJPG @ 30–60 fps | ~40–120 Mb/s |
| IMU + trigger stream | < 1 Mb/s |
| Donor glasses HID | negligible |
| **Total** | well under 480 Mb/s |

## Power

| Load | Estimate |
|---|---|
| Donor displays + glasses electronics | ~1.5–2 W (from phone VBUS) |
| Camera | ≤ 1 W (5 V × 200 mA max) |
| Hub + MCU + IMU | < 0.3 W |

Total is about 3 W from the phone's USB-C port. Check battery drain early; add a PD pass-through power bank if needed.

## Wiring (XIAO RP2040)

| XIAO pin | RP2040 GPIO | Connects to |
|---|---|---|
| D8 | GPIO2 | LSM6DSOX SCL/SCK |
| D9 | GPIO4 | LSM6DSOX DO (MISO) |
| D10 | GPIO3 | LSM6DSOX SDA (MOSI) |
| D7 | GPIO1 | LSM6DSOX CS |
| D1 | GPIO27 | LSM6DSOX INT1 |
| D2 | GPIO28 | Camera trigger, pad F |
| 3V3 / GND | — | LSM6DSOX VIN / GND |

**Camera trigger:** Arducam's docs give 0–3.3 V, rising edge, at least 2 µs high for the B0332, so the GPIO drives it
directly with no divider. Trigger mode is switched on through a UVC control that Android's Camera2 may not expose; that
may need libuvc. Check that the board that arrives is a B0332 with F and G pads.

## Known risks

1. DP HBR2 video surviving the hand-wired USB-C pass-through.
2. Camera–IMU sync accuracy.
3. VIO CPU budget on the Tensor G4 alongside stereo rendering.
4. Weight on the nose (donor front + camera).
5. Eye relief through prescription lenses.
