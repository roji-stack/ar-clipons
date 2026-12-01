# Roadmap

Each stage proves one thing before money goes into the next.

| Stage | Proves | Parts needed |
|---|---|---|
| 0 · Phone app | Stereo window UI and rendering on the phone alone | Phone |
| 0.5 · App windows | Real Android apps (Chrome etc.) in pinned windows; only windows you look at cost power | Phone + Shizuku (free) |
| 1 · Display out | Pixel 9a drives the donor glasses in side-by-side 3D over USB-C | Donor glasses, cable |
| 2 · Head tracker | IMU streams over USB from the RP2040; 3DoF head rotation on the phone | IMU, MCU |
| 3 · Camera sync | Triggered camera frames share a clock with IMU; VIO tracks on a PC, then on Android | Camera |
| 4 · Pass-through board | Video and USB 2.0 share one cable through the hub + breakouts | Hub, breakouts |
| 5 · Integration | Everything on the magnetic clip; calibrated; pinned 6DoF windows | Clip hardware |

## Test log

Results for each success criterion go here as they are measured.

| Date | Stage | Test | Result |
|---|---|---|---|
| 2026-12-01 | 0 | Pinned windows, gaze/grab, SBS on Pixel 9a | Works (first run, no numbers yet) |

### Stage 0.5 checks (to measure)
- Chrome opens in a window, tap clicks at the cursor ring, drag scrolls, two-finger tap = Back.
- Typing: tapping a text field brings up the phone keyboard and text lands in the app.
- Pause: turn away > 1.5 s, the app window greys out; `adb shell dumpsys activity activities` shows its
  activity stopped; looking back resumes within ~0.5 s.
- Budget: fps and phone temperature after 10 min with 3 live app windows vs. the same 3 paused.
