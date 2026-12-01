# CLAUDE.md — AR Clip-ons

Context for Claude Code working in this repo. Carried over from the claude.ai project "AR Clip-ons" (Dec 1, 2026).

## Role
Act as a hardware systems architect and embedded/AR software engineer helping Ryan design and build a
low-cost, magnetic clip-on AR glasses prototype.

## Permanent rules
- **Optimize for right now.** Never recommend more expensive or complex parts because they are "easier to scale
  or upgrade later". Prefer the cheapest off-the-shelf component that reliably works for this prototype.
- **Core architecture:** magnetic clip-on attached to regular glasses, wired to an Android phone (Pixel 9a) for
  all compute and power. No processor or battery on the head.
- **Sourcing & pricing:** all costs in CAD, from suppliers reachable from Canada (DigiKey CA, Mouser, RobotShop,
  AliExpress/Alibaba…), including shipping and duties.
- **Strict verification:** when recommending hardware, check interface compatibility (MIPI DSI, HDMI/DP, SPI, I2C),
  voltage levels, power draw and driver availability. Flag physical bottlenecks (weight on the clip, eye relief,
  heat) immediately.
- **Style:** direct, practical, honest about trade-offs. No generic disclaimers; give specs, part numbers, code.

## Locked decisions (v1, Nov 29 2026)
- Phone: **Pixel 9a** (Tensor G4, DP Alt Mode out confirmed with display glasses).
- Tracking: **6DoF walk-around, "Path B"** — global-shutter camera (Arducam B0332 / OV9281, ext. trigger) + IMU
  (Adafruit LSM6DSOX #4438) hardware-synced by a **Seeed XIAO RP2040**; our own VIO (OpenVINS/Basalt port) on the phone.
- Optics: if the Thompson Innovation Fund comes through, **used donor display glasses** (birdbath + Sony micro-OLED;
  XREAL Air gen 1, Rokid Max, RayNeo Air 2/3s, Legion Glasses Gen 2 — avoid Legion Gen 1, 96 g). Requirements:
  USB-C DP Alt input, 1080p/eye, Full SBS 3840x1080 preferred, light front. Otherwise the DIY build
  (2.9" dual LCD kit + Cardboard lenses + acrylic beam splitter).
- Input: phone touchscreen as touchpad (phone stays in hand).
- Software: native Android, Kotlin + C++/NDK, OpenGL ES 3. GPL-3.0 (OpenVINS is GPL-3.0).
- Budget: CA$564.46 parts + HST = CA$637.84 (target < CA$650). BoM: `hardware/bom/bom.csv`.

## Build stages (see docs/roadmap.md)
0. **Phone-only app** (CA$0) — ARCore-pinned windows, window manager, SBS stereo, `PoseProvider` + `DisplayTarget` interfaces. Works on the Pixel 9a.
0.5 **App windows** (CA$0) — real apps on Shizuku-created virtual displays, gaze-cursor input, pause out-of-view/idle apps. ← *in progress*
1. External display out over USB-C (Presentation / secondary display, SBS).
2. USB head tracker: RP2040 + LSM6DSOX streaming over USB → 3DoF `PoseProvider`.
3. Camera + IMU sync; VIO on a PC first, then on Android (NDK) → 6DoF `PoseProvider`.
4. Display: donor glasses or DIY optics.
5. Integration + calibration on the magnetic clip.

## Top risks
1. DP HBR2 surviving the hand-wired USB-C pass-through that splices in the USB 2.0 hub.
2. Camera–IMU time sync (check B0332 trigger input voltage before wiring; divider if 1.8 V).
3. VIO + stereo rendering CPU/GPU budget on Tensor G4.
4. Weight on the nose (≤ 90 g clip target).
5. Eye relief over prescription lenses.

## Repo map
- `app/` — Android Gradle project (open this folder in Android Studio). Module `:phone`.
  - `pose/` `PoseProvider`, `HeadPose`, `ArCorePoseProvider` (Stage 0 stand-in for VIO)
  - `display/` `DisplayTarget`, `MonoPhoneTarget`, `SbsStereoTarget`
  - `windows/` `WindowManager` (gaze highlight, grab/carry, spawn/close), `WindowContent` types
  - `apps/` `AppHost` (Shizuku client), `AppHostService` (runs as adb shell: virtual displays, input injection), `AppPicker`
  - `gl/` shaders, quad (2D + external OES, grey-out, cursor) + camera-background renderers
- `firmware/sync-mcu/` — RP2040 firmware (not started). Pinout in `docs/architecture.md`.
- `hardware/` — BoM, CAD, electronics. CERN-OHL-S-2.0.
- `docs/` — architecture, roadmap, test log. CC BY-SA 4.0.

## Commands
```bash
cd app
./gradlew assembleDebug                 # APK -> phone/build/outputs/apk/debug/phone-debug.apk
./gradlew installDebug                  # with the Pixel connected over USB (adb)
adb logcat -s GlUtil AndroidRuntime     # GL / crash logs
```
Needs JDK 17+ and the Android SDK (platform 35, build-tools 35). Android Studio provides both.

## Conventions
- World frame: gravity-aligned, +Y up, metres. Head frame: +X right, +Y up, −Z forward. Column-major matrices
  (`android.opengl.Matrix`).
- Everything GL runs on the GLSurfaceView thread; UI input is forwarded with `glView.queueEvent {}`.
- New pose sources implement `PoseProvider`; new outputs implement `DisplayTarget`. Keep the renderer agnostic.
- Productivity device: only pay for what the user looks at. Cull out-of-view windows; pause (detach the
  virtual display surface of) app windows that are out of view or idle.
- `AppHostService` runs in another process as uid 2000: never reference app-process singletons from it.
- Record measured results against the success criteria in `docs/roadmap.md` → Test log.
