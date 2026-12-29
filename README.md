# AR Clip-ons

**Low-cost, open-source AR glasses that clip magnetically onto the glasses you already wear.**

A magnetic clip-on module carries binocular see-through displays, a global-shutter tracking camera and an IMU. One USB-C cable runs to an Android phone, which supplies all of the compute and power. There is no processor or battery on your head.

Phone-tethered display glasses on the market today only track head *rotation* (3DoF). This project adds full **6DoF "walk-around" tracking** cheaply: a microcontroller hardware-syncs the camera and IMU, and open-source visual-inertial odometry (VIO) runs on the phone. Virtual windows then stay pinned in place as you move around a room.

> Status: **v1 prototype, planning / early build.** Supported by an application to the John M. Thompson Innovation Fund (Western Engineering).

## Architecture

```
 regular glasses ── steel shims ──┐
                                  │ magnets
 ┌──────────────── clip-on module ┴─────────────────────┐
 │  donor optics (birdbath + 2x micro-OLED, 1080p/eye)  │
 │  OV9281 global-shutter camera  ◄── trigger ──┐       │
 │  LSM6DSOX IMU ── SPI + data-ready ──► XIAO RP2040    │
 │                                              │ USB   │
 │  FE1.1S USB 2.0 hub ◄── camera, MCU, glasses ┘       │
 │  USB-C pass-through: DP lanes straight to displays,  │
 │                      D+/D- into the hub              │
 └──────────────────────────┬───────────────────────────┘
                            │ one USB-C cable (DP Alt + USB 2.0 + VBUS)
                     Android phone (Pixel 9a)
                     VIO (OpenVINS port) + stereo renderer + touchpad input
```

See [`docs/architecture.md`](docs/architecture.md) for the signal and power budget.

## Bill of materials

Budget: **CA$700 including HST.** Currently forecast at CA$679.36. Full list with sources: [`hardware/bom/bom.csv`](hardware/bom/bom.csv).

| Item | Part | Budget or actual cost (CAD) |
|---|---|---|
| Donor display glasses | RayNeo Air 4 Pro bundle (new) | 339.99 |
| Tracking camera | Arducam B0332 (OV9281, global shutter, ext. trigger) | 67.99 |
| IMU | Adafruit LSM6DSOX breakout (#4438) | 17.99 |
| Sync MCU | Seeed XIAO RP2040 | 7.38 |
| USB hub | FE1.1S 4-port module | 12.00 |
| USB-C breakouts | 24-pin male + female test boards | 25.00 |
| Cable | USB-C cable that came with the glasses | 0.00 |
| Clip hardware | N52 magnets, steel shims, PETG | 40.00 |
| Wiring, fasteners, shipping | — | 35.00 |
| Bench supplies | Solder, breadboard, hookup wire | 55.85 |
| **Subtotal** | | **601.20** |

## Success criteria

1. **Display:** the phone drives the clip-on at 1080p per eye (side-by-side stereo) through a USB-C adapter that also carries the camera and tracker data (2-3 cables to the head; one cable is a later goal).
2. **Sync:** camera frames and IMU samples share one clock, timestamp error < 1 ms.
3. **Tracking:** VIO on the phone at ≥ 30 Hz, position drift < 5 % of distance over a 20 m indoor loop.
4. **Latency:** motion-to-photon < 50 ms (measured with 240 fps video).
5. **Comfort:** clip module ≤ 90 g, stays on during normal head motion, works over prescription lenses.
6. **Cost:** complete build < CA$650.
7. **Openness:** everything here is enough for someone else to rebuild it.

1–3 are the minimum bar; 4–7 are stretch goals. Build stages are in [`docs/roadmap.md`](docs/roadmap.md).

## Repository layout

| Path | Contents |
|---|---|
| `hardware/bom/` | Bill of materials (CSV) |
| `hardware/cad/` | Clip and bracket CAD (STEP + source) |
| `hardware/electronics/` | Wiring, pinouts, hub/pass-through board |
| `firmware/sync-mcu/` | RP2040 firmware: camera trigger + IMU timestamping over USB |
| `app/` | Android app (Kotlin + C++/NDK, OpenGL ES 3, VIO) |
| `docs/` | Architecture, roadmap, test results |

## Licences

| Part | Licence |
|---|---|
| Software and firmware (`app/`, `firmware/`) | [GPL-3.0-only](LICENSE) (required by OpenVINS, which is GPL-3.0) |
| Hardware design files (`hardware/`) | [CERN-OHL-S-2.0](hardware/LICENSE) |
| Documentation (`docs/`, this README) | [CC BY-SA 4.0](docs/LICENSE) |

## Author

Ryan Jin — Mechatronics Engineering & Biomedical, Western University (rjin66@uwo.ca)
