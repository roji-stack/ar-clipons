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
| 2026-12-24 | 1 | RayNeo Air 4 Pro on Pixel 9a over USB-C, 2D mode | Works, 1920x1080 @ 60 Hz |
| 2026-12-24 | 1 | Same, 3D mode | Black by default: Android picks 640x480. Forcing 3840x1080 @ 60 Hz gives a picture (see below) |
| 2026-12-24 | 1 | Stage 1 app: app windows on the glasses, phone as touchpad | Works (first run, no numbers yet). Room not visible behind the windows; the front lens is too dark, even unplugged in a bright room. It is separate from the birdbath optics but attached to the frame (Ryan), so plan: remove it. See-through without it not yet measured |
| 2026-12-24 | 1 | Stereo test pattern on the glasses in 3D mode | Pass: LEFT/RIGHT each in the correct eye only, one fused cross, 1 m disc nearest and 5 m farthest |
| 2026-12-24 | 2 | Firmware in an RP2040 emulator with a simulated LSM6DSOX (not real hardware) | Pass: 1318/1318 samples at 416 Hz; missing sensor, silent INT1 and late connection all reported and handled |
| 2026-12-28 | 2 | Firmware on the real XIAO RP2040, no sensor connected | Boots and shows red (sensor not found), as expected |
| 2026-12-29 | 2 | Firmware v1 with the sensor wired | Fails: sensor has power, XIAO shows red. Firmware bug found: CS was high for only 56 ns between transfers, too short for the breakout's 10 k pull-up (reproduced in the emulator). Wiring not yet ruled out |
| 2026-12-29 | 2 | Firmware v2 (5 us CS gap, 500 kHz SPI) in the emulator with slow CS | Pass; not yet run on hardware |
| 2026-12-29 | 2 | Firmware v2 on hardware | Red flickers: D9 sees a signal but the sensor gives no valid answer. Suspect SDA/DO swapped |
| 2026-12-29 | 2 | Firmware v3 (red blink count names the bad wire) in the emulator | Pass: all 7 fault codes and the normal cases; not yet run on hardware |
| 2026-12-29 | 2 | Firmware v3 on hardware | 7 blinks (wires connected, no answer). The breakout has a second DO and CS on its 5-pin auxiliary row; checking whether those were used |
| 2026-12-29 | 2 | Same, wires moved to the 9-pin row | Pass: LED blinks green, so the XIAO reads the sensor and INT1 works. Sample rate and motion not yet checked |
| 2026-12-29 | 2 | Tracker on the Pixel 9a with app 0.4.0 | Works (Ryan): view follows the sensor, no overshoot. Heading drift is noticeable, as expected without a camera; not measured yet |
| 2026-12-29 | 4 | XIAO in the charging port of RayNeo's USB-C adapter, to avoid needing a hub | Does not work (Ryan) |

### Forcing 3840x1080 on the glasses
In 3D mode the glasses offer 3840x1080 @ 60 Hz, but Android defaults to 640x480. The display ID changes on every
reconnect (including a 2D/3D switch), so look it up each time in `dumpsys display`:

    adb shell cmd display set-user-preferred-display-mode 3840 1080 60.0 <displayId>
    adb shell cmd display clear-user-preferred-display-mode <displayId>

The Stage 1 app does this by itself: first through its window, then through this command via Shizuku. The Shizuku
request may stay saved for the glasses; the clear command above undoes it.

### Stage 5 fit checks (before taking the glasses apart)
- Eye relief: RayNeo over the prescription glasses, test pattern on. Are all four corners visible to each eye? Slide the RayNeo
  forward until a corner disappears and measure the gap between the two pairs.
- Weight: whole glasses on a kitchen scale; the camera board and tracker boards when available.
- Prescription frame: total width, lens width and height, bridge width, rim thickness, whether a magnet sticks to it.
- Teardown of the Air 4 Pro (Chinese, only read as search excerpts): https://www.52audio.com/archives/285782.html (video:
  https://www.52audio.com/archives/288644.html). The nose pads unscrew, then the front light-blocking plate comes off. A flex cable runs
  through the hinge from the main board in the frame to a circuit board in the temple, so the temples can't simply be cut off.

### Stage 2 checks (to measure)
The phone has one USB-C port, so until the Stage 4 hub exists the tracker and the glasses can't both be plugged in.
Test the tracker with windows on the phone screen.
- LED blinks green; `imu_check.py` shows ~416 Hz, 1.00 g at rest, 0 lost.
- App status line reads `IMU 3DoF 416 Hz`; turning, tilting and rolling the sensor move the view the right way.
- Heading drift after 10 min, sensor left still, then again worn on the head.
- Unplug: the app returns to ARCore. Replug: the tracker takes over and windows stay roughly in place.
- Lag: note whether windows trail or overshoot on quick turns (`PREDICT_S` in `UsbTrackerPoseProvider.kt`).

### Stage 1 checks (to measure)
- 3D: the status line reads `3D 3840x1080@60`. Note whether Shizuku was needed
  (`adb logcat -s GlassesController AppHostService`).
- Test pattern: left eye sees only LEFT, right eye only RIGHT; one cross, one frame; 1 m disc looks nearest.
- Pinned windows fuse into one image and stay put while the phone moves.
- 2D: switching the glasses to 2D gives a single normal picture without restarting the app.
- Unplug and replug: windows survive.
- fps with 3 live app windows, and phone temperature + battery after 10 min.

### Stage 0.5 checks (to measure)
- Chrome opens in a window, tap clicks at the cursor ring, drag scrolls, two-finger tap = Back.
- Typing: tapping a text field brings up the phone keyboard and text lands in the app.
- Pause: turn away > 1.5 s, the app window greys out; `adb shell dumpsys activity activities` shows its
  activity stopped; looking back resumes within ~0.5 s.
- Budget: fps and phone temperature after 10 min with 3 live app windows vs. the same 3 paused.
