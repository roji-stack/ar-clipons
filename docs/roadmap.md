# Roadmap

Each stage proves one thing before money goes into the next.

| Stage | Proves | Parts needed |
|---|---|---|
| 0 · Phone app | Stereo window UI and rendering on the phone alone | Phone |
| 1 · Display out | Pixel 9a drives the donor glasses in side-by-side 3D over USB-C | Donor glasses, cable |
| 2 · Head tracker | IMU streams over USB from the RP2040; 3DoF head rotation on the phone | IMU, MCU |
| 3 · Camera sync | Triggered camera frames share a clock with IMU; VIO tracks on a PC, then on Android | Camera |
| 4 · Pass-through board | Video and USB 2.0 share one cable through the hub + breakouts | Hub, breakouts |
| 5 · Integration | Everything on the magnetic clip; calibrated; pinned 6DoF windows | Clip hardware |

## Test log

Results for each success criterion go here as they are measured.
